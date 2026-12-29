"""Makes the test films that the others in tests/media do not cover, from those. It needs PyAV (pip install av).

    python -I tests/make-media.py

- two-picture.webm and two-sound.webm: picture and sound in files of their own, as YouTube has them.
- one.mpd with one-picture.mp4, one-sound.mp4 and one-words.mp4: DASH with one file for each track, which has its own
  list of pieces (SegmentBase), and subtitles inside MP4 (wvtt).
"""
import struct
from pathlib import Path

import av

MEDIA = Path(__file__).resolve().parent / "media"


def copy(source, kind, name, **options):
    """One track of [source], as it is, into a file of its own."""
    with av.open(str(MEDIA / source)) as film, av.open(str(MEDIA / name), "w", options=options) as made:
        track = next(s for s in film.streams if s.type == kind)
        out = made.add_stream_from_template(track)
        for packet in film.demux(track):
            if packet.dts is not None:
                packet.stream = out
                made.mux(packet)


def box(name, *parts):
    body = b"".join(parts)
    return struct.pack(">I4s", len(body) + 8, name.encode()) + body


def full(name, version_and_flags, *parts):
    return box(name, struct.pack(">I", version_and_flags), *parts)


def numbers(*values):
    return struct.pack(">%dI" % len(values), *values)


def words_file(name, fragments):
    """Subtitles inside MP4. Each fragment is a list of (milliseconds, words or None for silence, settings)."""
    matrix = numbers(0x10000, 0, 0, 0, 0x10000, 0, 0, 0, 0x40000000)
    length = sum(sample[0] for fragment in fragments for sample in fragment)
    table = box(
        "stbl",
        full("stsd", 0, numbers(1), box("wvtt", bytes(6), struct.pack(">H", 1), box("vttC", b"WEBVTT"))),
        full("stts", 0, numbers(0)), full("stsc", 0, numbers(0)), full("stsz", 0, numbers(0, 0)), full("stco", 0, numbers(0)),
    )
    track = box(
        "trak",
        full("tkhd", 7, numbers(0, 0, 1, 0, length, 0, 0, 0, 0), matrix, numbers(0, 0)),
        box(
            "mdia",
            full("mdhd", 0, numbers(0, 0, 1000, length), struct.pack(">HH", 0x55C4, 0)),
            full("hdlr", 0, numbers(0), b"text", numbers(0, 0, 0), b"words\0"),
            box("minf", full("nmhd", 0), box("dinf", full("dref", 0, numbers(1), full("url ", 1))), table),
        ),
    )
    moov = box(
        "moov",
        full("mvhd", 0, numbers(0, 0, 1000, length, 0x10000), struct.pack(">H", 0x100), bytes(10), matrix, bytes(24), numbers(2)),
        track,
        box("mvex", full("trex", 0, numbers(1, 1, 0, 0, 0))),
    )
    start = box("ftyp", b"iso6", numbers(0), b"iso6dash") + moov

    pieces, moment = [], 0
    for number, fragment in enumerate(fragments, 1):
        samples = []
        for milliseconds, words, settings in fragment:
            if words is None:
                samples.append((milliseconds, box("vtte")))
            else:
                cue = [box("sttg", settings.encode())] if settings else []
                samples.append((milliseconds, box("vttc", *cue, box("payl", words.encode()))))

        def moof(offset):
            run = full("trun", 0x000301, numbers(len(samples), offset), *[numbers(duration, len(data)) for duration, data in samples])
            traf = box("traf", full("tfhd", 0x020000, numbers(1)), full("tfdt", 0x01000000, struct.pack(">Q", moment)), run)
            return box("moof", full("mfhd", 0, numbers(number)), traf)

        head = moof(len(moof(0)) + 8)
        piece = head + box("mdat", *[data for _, data in samples])
        duration = sum(sample[0] for sample in fragment)
        pieces.append((piece, duration))
        moment += duration

    index = full(
        "sidx", 0, numbers(1, 1000, 0, 0), struct.pack(">HH", 0, len(pieces)),
        *[numbers(len(piece), duration, 0x90000000) for piece, duration in pieces],
    )
    (MEDIA / name).write_bytes(start + index + b"".join(piece for piece, _ in pieces))


def ranges(name):
    """Where the file's own list of pieces lies: what comes before it is how the film begins."""
    data, at = (MEDIA / name).read_bytes(), 0
    while at < len(data):
        size, kind = struct.unpack(">I4s", data[at:at + 8])
        if kind == b"sidx":
            return f'<SegmentBase indexRange="{at}-{at + size - 1}"><Initialization range="0-{at - 1}"/></SegmentBase>'
        at += size
    raise ValueError(f"{name} has no list of pieces")


def manifest():
    def track(kind, mime, codecs, name, more="", language="und"):
        return (f'    <AdaptationSet contentType="{kind}" mimeType="{mime}" lang="{language}">\n'
                f'      <Representation id="{name}" codecs="{codecs}" bandwidth="60000"{more}><BaseURL>{name}</BaseURL>{ranges(name)}</Representation>\n'
                f'    </AdaptationSet>\n')

    (MEDIA / "one.mpd").write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n'
        '<MPD xmlns="urn:mpeg:dash:schema:mpd:2011" profiles="urn:mpeg:dash:profile:isoff-on-demand:2011" type="static" mediaPresentationDuration="PT8S" minBufferTime="PT2S">\n'
        '  <Period>\n'
        + track("video", "video/mp4", "avc1.640016", "one-picture.mp4", ' width="640" height="360"')
        + track("audio", "audio/mp4", "mp4a.40.2", "one-sound.mp4", ' audioSamplingRate="48000"', "eng")
        + track("text", "application/mp4", "wvtt", "one-words.mp4", language="en")
        + '  </Period>\n</MPD>\n',
        encoding="utf-8", newline="\n",
    )


copy("film.webm", "video", "two-picture.webm")
copy("film.webm", "audio", "two-sound.webm")
pieces = {"movflags": "empty_moov+default_base_moof+global_sidx+frag_keyframe", "frag_duration": "4000000"}
copy("film-360.mp4", "video", "one-picture.mp4", **pieces)
copy("film-360.mp4", "audio", "one-sound.mp4", **pieces)
words_file("one-words.mp4", [
    [(1000, None, ""), (2000, "The first line", ""), (1000, None, "")],
    [(2000, "The second line,\nin two rows", "line:10%"), (2000, None, "")],
])
manifest()
for made in ("two-picture.webm", "two-sound.webm", "one-picture.mp4", "one-sound.mp4", "one-words.mp4", "one.mpd"):
    print(f"{(MEDIA / made).stat().st_size:8} {made}")
