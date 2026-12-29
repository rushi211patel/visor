/*
 * Moves the tracks of one or more files into one new file, as they are. Nothing is decoded or encoded. Built with build.sh into
 * app/src/main/jniLibs, and called by app/src/main/java/app/visor/Remux.kt.
 *
 * A film comes as one or more sections after each other (an HLS discontinuity or a DASH period starts its clock anew), and each
 * section as one or more files side by side (picture, and each sound language).
 */
#include <errno.h>
#include <fcntl.h>
#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>
#include <libavformat/avformat.h>

#define MAX_INPUTS 16
#define MAX_STREAMS 16
#define TELL_EVERY (4 << 20)

typedef struct {
    const char *path;
    const char *takes; /* "v", "a" or "va" */
    const char *language;
} Input;

typedef struct {
    JNIEnv *env;
    jobject told;
    jmethodID moved;
    int64_t bytes, next;
} Progress;

/*
 * A file that Android hands over comes as "/proc/self/fd/N". Opening that path again is refused for files of the phone's folders, so the
 * descriptor itself is read and written. Each user keeps its own place in it, and the descriptor stays with whoever opened it.
 */
typedef struct {
    int fd;
    int64_t at;
} Handed;

static int handed_read(void *opaque, uint8_t *buffer, int size) {
    Handed *file = opaque;
    ssize_t count = pread64(file->fd, buffer, size, file->at);
    if (count < 0) return AVERROR(errno);
    if (!count) return AVERROR_EOF;
    file->at += count;
    return (int) count;
}

static int handed_write(void *opaque, const uint8_t *buffer, int size) {
    Handed *file = opaque;
    for (int done = 0; done < size;) {
        ssize_t count = pwrite64(file->fd, buffer + done, size - done, file->at);
        if (count < 0) return AVERROR(errno);
        done += count;
        file->at += count;
    }
    return size;
}

static int64_t handed_seek(void *opaque, int64_t offset, int whence) {
    Handed *file = opaque;
    struct stat64 about;
    if (whence == AVSEEK_SIZE || (whence & ~AVSEEK_FORCE) == SEEK_END) {
        if (fstat64(file->fd, &about) < 0) return AVERROR(errno);
        if (whence == AVSEEK_SIZE) return about.st_size;
        offset += about.st_size;
    } else if ((whence & ~AVSEEK_FORCE) == SEEK_CUR) offset += file->at;
    return offset < 0 ? AVERROR(EINVAL) : (file->at = offset);
}

static int descriptor(const char *path) {
    return strncmp(path, "/proc/self/fd/", 14) ? -1 : atoi(path + 14);
}

/* Reads or writes [path], whichever way it was handed over. */
static int open_io(AVIOContext **io, const char *path, int writes) {
    int fd = descriptor(path);
    if (fd < 0) return avio_open(io, path, writes ? AVIO_FLAG_WRITE : AVIO_FLAG_READ);
    if (writes && ftruncate64(fd, 0) < 0) return AVERROR(errno);
    Handed *file = av_mallocz(sizeof *file);
    uint8_t *buffer = av_malloc(1 << 16);
    if (file) file->fd = fd;
    *io = file && buffer ? avio_alloc_context(buffer, 1 << 16, writes, file, handed_read, writes ? handed_write : NULL, handed_seek) : NULL;
    if (*io) return 0;
    av_free(buffer);
    av_free(file);
    return AVERROR(ENOMEM);
}

/* Writes what is still held, and says whether all of it went in. */
static int close_io(AVIOContext **io, const char *path) {
    if (!*io) return 0;
    if (descriptor(path) < 0) return avio_closep(io);
    if ((*io)->write_flag) avio_flush(*io);
    int err = (*io)->error;
    av_free((*io)->opaque);
    av_freep(&(*io)->buffer);
    avio_context_free(io);
    return err;
}

static int open_input(AVFormatContext **file, const char *path, const AVInputFormat *format) {
    if (descriptor(path) < 0) return avformat_open_input(file, path, format, NULL);
    AVIOContext *io = NULL;
    int err = open_io(&io, path, 0);
    if (err < 0) return err;
    if (!(*file = avformat_alloc_context())) { close_io(&io, path); return AVERROR(ENOMEM); }
    (*file)->pb = io;
    (*file)->flags |= AVFMT_FLAG_CUSTOM_IO;
    if ((err = avformat_open_input(file, "", format, NULL)) < 0) close_io(&io, path);
    return err;
}

static void close_input(AVFormatContext **file, const char *path) {
    AVIOContext *io = *file && (*file)->flags & AVFMT_FLAG_CUSTOM_IO ? (*file)->pb : NULL;
    avformat_close_input(file);
    if (io) close_io(&io, path);
}

/* What a section that follows must match, as one track of a file has one description. */
static int fits(const AVCodecParameters *a, const AVCodecParameters *b) {
    return a->codec_id == b->codec_id && a->width == b->width && a->height == b->height &&
        a->sample_rate == b->sample_rate && a->ch_layout.nb_channels == b->ch_layout.nb_channels;
}

static int takes(const Input *input, enum AVMediaType type) {
    return (type == AVMEDIA_TYPE_VIDEO && strchr(input->takes, 'v')) || (type == AVMEDIA_TYPE_AUDIO && strchr(input->takes, 'a'));
}

/* Says how much is done. Nonzero where it should stop. */
static int tell(Progress *progress, int size) {
    progress->bytes += size;
    if (progress->bytes < progress->next) return 0;
    progress->next = progress->bytes + TELL_EVERY;
    jboolean goes_on = (*progress->env)->CallBooleanMethod(progress->env, progress->told, progress->moved, (jlong) progress->bytes);
    return (*progress->env)->ExceptionCheck(progress->env) || !goes_on;
}

/* Reads the new file once more: every track must hold as many packets as went into it. */
static int check(const char *path, const char *format, const int64_t *written, unsigned tracks) {
    AVFormatContext *file = NULL;
    int64_t found[MAX_INPUTS * MAX_STREAMS] = {0};
    int err = open_input(&file, path, av_find_input_format(format));
    if (err < 0) return err;
    AVPacket *packet = av_packet_alloc();
    if (!packet) { close_input(&file, path); return AVERROR(ENOMEM); }
    while ((err = av_read_frame(file, packet)) >= 0) {
        if (packet->stream_index < (int) tracks) found[packet->stream_index]++;
        av_packet_unref(packet);
    }
    if (err == AVERROR_EOF) err = file->nb_streams == tracks ? 0 : AVERROR_INVALIDDATA;
    for (unsigned s = 0; !err && s < tracks; s++) if (found[s] != written[s]) err = AVERROR_INVALIDDATA;
    av_packet_free(&packet);
    close_input(&file, path);
    return err;
}

/*
 * [in] holds [sections] times [count] files, section by section. [times] gets two numbers for each section, in milliseconds: what its
 * clock said at its start, and where it starts in the new file. Returns 0 or FFmpeg's negative error, AVERROR_INPUT_CHANGED where a later
 * section has another kind of picture or sound, and AVERROR_EXIT where it was told to stop.
 */
static int remux(const Input *in, int sections, int count, const char *out_path, const char *format, Progress *progress, int64_t *times) {
    AVFormatContext *input[MAX_INPUTS] = {0}, *out = NULL;
    AVPacket *next[MAX_INPUTS] = {0};
    int map[MAX_INPUTS][MAX_STREAMS];
    int64_t latest[MAX_INPUTS * MAX_STREAMS], written[MAX_INPUTS * MAX_STREAMS] = {0};
    int64_t before = 0; /* how long the sections so far are, in microseconds */
    unsigned tracks = 0;
    int err = avformat_alloc_output_context2(&out, NULL, format, out_path);
    if (err < 0) return err;
    for (int i = 0; i < count; i++) if (!(next[i] = av_packet_alloc())) { err = AVERROR(ENOMEM); goto done; }

    for (int section = 0; section < sections; section++) {
        const Input *here = in + section * count;
        int64_t origin = INT64_MAX, end = 0;
        unsigned made_so_far = 0;
        for (int i = 0; i < count; i++) {
            if (section) close_input(&input[i], here[i - count].path);
            if ((err = open_input(&input[i], here[i].path, NULL)) < 0) goto done;
            if ((err = avformat_find_stream_info(input[i], NULL)) < 0) goto done;
            /* The earliest moment of all files, so that each keeps its distance to the others. */
            if (input[i]->start_time != AV_NOPTS_VALUE && input[i]->start_time < origin) origin = input[i]->start_time;
            for (unsigned s = 0; s < MAX_STREAMS; s++) map[i][s] = -1;
            for (unsigned s = 0; s < input[i]->nb_streams && s < MAX_STREAMS; s++) {
                AVStream *stream = input[i]->streams[s];
                if (!takes(&here[i], stream->codecpar->codec_type)) continue;
                if (section == 0) {
                    AVStream *made = avformat_new_stream(out, NULL);
                    if (!made) { err = AVERROR(ENOMEM); goto done; }
                    if ((err = avcodec_parameters_copy(made->codecpar, stream->codecpar)) < 0) goto done;
                    made->codecpar->codec_tag = 0;
                    made->disposition = stream->disposition;
                    av_dict_copy(&made->metadata, stream->metadata, 0);
                    if (here[i].language[0] && stream->codecpar->codec_type == AVMEDIA_TYPE_AUDIO) av_dict_set(&made->metadata, "language", here[i].language, 0);
                    latest[made->index] = AV_NOPTS_VALUE;
                    tracks++;
                } else if (made_so_far >= tracks || !fits(out->streams[made_so_far]->codecpar, stream->codecpar)) {
                    err = AVERROR_INPUT_CHANGED;
                    goto done;
                }
                map[i][s] = made_so_far++;
            }
        }
        if (origin == INT64_MAX) origin = 0;
        times[section * 2] = origin / 1000;
        times[section * 2 + 1] = before / 1000;
        if (section == 0) {
            if (!tracks) { err = AVERROR_INVALIDDATA; goto done; }
            /* Kinds that MP4 takes only with this said, such as FLAC and DTS. */
            out->strict_std_compliance = FF_COMPLIANCE_EXPERIMENTAL;
            if ((err = open_io(&out->pb, out_path, 1)) < 0) goto done;
            if (descriptor(out_path) >= 0) out->flags |= AVFMT_FLAG_CUSTOM_IO;
            if ((err = avformat_write_header(out, NULL)) < 0) goto done;
        } else if (made_so_far != tracks) { err = AVERROR_INPUT_CHANGED; goto done; }

        int open[MAX_INPUTS], have[MAX_INPUTS] = {0};
        for (int i = 0; i < count; i++) open[i] = 1;
        for (;;) {
            int pick = -1;
            for (int i = 0; i < count; i++) {
                while (open[i] && !have[i]) {
                    int read = av_read_frame(input[i], next[i]);
                    if (read == AVERROR_EOF) { open[i] = 0; break; }
                    if (read < 0) { err = read; goto done; }
                    int s = next[i]->stream_index;
                    if (s < MAX_STREAMS && map[i][s] >= 0) have[i] = 1; else av_packet_unref(next[i]);
                }
                /* Always the one that is furthest behind, so that picture and sound lie side by side. */
                if (have[i] && (pick < 0 || av_compare_ts(next[i]->dts, input[i]->streams[next[i]->stream_index]->time_base,
                        next[pick]->dts, input[pick]->streams[next[pick]->stream_index]->time_base) < 0)) pick = i;
            }
            if (pick < 0) break;
            AVPacket *packet = next[pick];
            AVStream *from = input[pick]->streams[packet->stream_index];
            AVStream *to = out->streams[map[pick][packet->stream_index]];
            int64_t shift = av_rescale_q(before - origin, AV_TIME_BASE_Q, from->time_base);
            if (packet->pts != AV_NOPTS_VALUE) packet->pts += shift;
            if (packet->dts != AV_NOPTS_VALUE) packet->dts += shift;
            if (packet->pts != AV_NOPTS_VALUE) {
                int64_t until = av_rescale_q(packet->pts + packet->duration, from->time_base, AV_TIME_BASE_Q);
                if (until > end) end = until;
            }
            av_packet_rescale_ts(packet, from->time_base, to->time_base);
            /* Where two sections meet, the clock of a track must still only go forward. */
            if (latest[to->index] != AV_NOPTS_VALUE && packet->dts != AV_NOPTS_VALUE && packet->dts <= latest[to->index]) {
                packet->dts = latest[to->index] + 1;
                if (packet->pts < packet->dts) packet->pts = packet->dts;
            }
            if (packet->dts != AV_NOPTS_VALUE) latest[to->index] = packet->dts;
            packet->stream_index = to->index;
            packet->pos = -1;
            have[pick] = 0;
            written[to->index]++;
            if (tell(progress, packet->size)) { err = AVERROR_EXIT; goto done; }
            if ((err = av_interleaved_write_frame(out, packet)) < 0) goto done;
        }
        before = end;
    }
    if ((err = av_write_trailer(out)) < 0) goto done;
    if ((err = close_io(&out->pb, out_path)) < 0) goto done;
    err = check(out_path, format, written, tracks);

done:
        for (int i = 0; i < count; i++) { av_packet_free(&next[i]); close_input(&input[i], in[i].path); }
    if (out) {
        close_io(&out->pb, out_path);
        avformat_free_context(out);
    }
    return err < 0 ? err : 0;
}

/* The words of a Java array, held until release. */
static const char **words(JNIEnv *env, jobjectArray array, int count, jstring *held) {
    const char **text = calloc(count, sizeof *text);
    if (!text) return NULL;
    for (int i = 0; i < count; i++) {
        held[i] = (*env)->GetObjectArrayElement(env, array, i);
        text[i] = (*env)->GetStringUTFChars(env, held[i], NULL);
    }
    return text;
}

JNIEXPORT jint JNICALL Java_app_visor_Remux_join(JNIEnv *env, jobject self, jobjectArray files, jobjectArray kinds, jobjectArray languages,
        jint count, jstring into, jstring format, jobject told, jlongArray times) {
    int total = (*env)->GetArrayLength(env, files);
    if (count < 1 || count > MAX_INPUTS || total < count || total % count) return AVERROR(EINVAL);
    int sections = total / count;
    Input *in = calloc(total, sizeof *in);
    jstring *held = calloc((size_t) total * 3, sizeof *held);
    int64_t *at = calloc((size_t) sections * 2, sizeof *at);
    int result = AVERROR(ENOMEM);
    if (in && held && at) {
        /* Room for the names that Java hands out here, beyond what it promises by itself. */
        (*env)->EnsureLocalCapacity(env, total * 3 + 16);
        const char **paths = words(env, files, total, held), **parts = words(env, kinds, total, held + total), **tongues = words(env, languages, total, held + total * 2);
        const char *out = (*env)->GetStringUTFChars(env, into, NULL), *kind = (*env)->GetStringUTFChars(env, format, NULL);
        if (paths && parts && tongues) {
            for (int i = 0; i < total; i++) in[i] = (Input) {paths[i], parts[i], tongues[i]};
            jclass listener = (*env)->GetObjectClass(env, told);
            Progress progress = {env, told, (*env)->GetMethodID(env, listener, "moved", "(J)Z"), 0, 0};
            result = progress.moved ? remux(in, sections, count, out, kind, &progress, at) : AVERROR(EINVAL);
        }
        if (result == 0) (*env)->SetLongArrayRegion(env, times, 0, sections * 2, (const jlong *) at);
        const char **lists[] = {paths, parts, tongues};
        for (int list = 0; list < 3; list++) {
            if (lists[list]) for (int i = 0; i < total; i++) (*env)->ReleaseStringUTFChars(env, held[list * total + i], lists[list][i]);
            free(lists[list]);
        }
        (*env)->ReleaseStringUTFChars(env, into, out);
        (*env)->ReleaseStringUTFChars(env, format, kind);
    }
    free(in);
    free(held);
    free(at);
    return result;
}
