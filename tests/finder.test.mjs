import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import vm from 'node:vm';

const source = readFileSync(new URL('../app/src/main/assets/finder/rules.js', import.meta.url), 'utf8');
const module = { exports: {} };
new Function('module', source)(module);
const { kindOf, kindOfText, mayBePlaylist, namedIn, readPlaylist, readStart, isPreview, isTooSmall, hasPreviewName, heightOf, versionsIn, isOriginalOf, readIndex, refererFor, hasSubtitleName, languageOf, isSubtitleText, subtitlesIn, embedOf } = module.exports;
const base = 'https://media.example/show/index.m3u8';

test('recognises videos by type and by address', () => {
  assert.equal(kindOf('https://a.example/x', 'application/vnd.apple.mpegurl'), 'hls');
  assert.equal(kindOf('https://a.example/x', 'audio/mpegurl'), 'hls');
  assert.equal(kindOf('https://a.example/x.m3u8?t=1', 'text/plain'), 'hls');
  assert.equal(kindOf('https://a.example/x', 'application/dash+xml'), 'dash');
  assert.equal(kindOf('https://a.example/x', 'video/mp4'), 'file');
  assert.equal(kindOf('https://a.example/film.mkv', 'application/octet-stream'), 'file');
  for (const name of ['fragrance.mp4', 'initial-d.mp4', 'segway.mp4']) assert.equal(kindOf(`https://a.example/${name}`, 'video/mp4'), 'file');
});

test('ignores pieces of a stream and pages', () => {
  for (const name of ['1.ts', 'a.m4s?x=1', 'v.cmfv', 'sub.vtt', 'seg-12.mp4', 'init.mp4', 'init-stream0.mp4', 'chunk_3.mp4', 'video_frag12.mp4', 'v.mp4?a=1&bytestart=0&byteend=900', 'v.mp4?range=0-900'])
    assert.equal(kindOf(`https://a.example/${name}`, 'video/mp4'), null, name);
  assert.equal(kindOf('https://a.example/watch/film.mp4', 'text/html; charset=utf-8'), null);
  assert.equal(kindOf('https://a.example/', 'text/html'), null);
});

test('knows the words of a whole film from a few lines of a stream and from pictures for a seek bar', () => {
  const cues = (count, gap, line = i => 'Hello') => 'WEBVTT\n\n' + Array.from({ length: count }, (_, i) => `00:${String(Math.floor(i * gap / 60)).padStart(2, '0')}:${String(i * gap % 60).padStart(2, '0')}.000 --> 00:59:59.000\n${line(i)}\n`).join('\n');
  assert.equal(isSubtitleText(cues(40, 20)), true);
  assert.equal(isSubtitleText(cues(3, 2)), false);
  assert.equal(isSubtitleText(cues(40, 20, i => `sprite.jpg#xywh=${i},0,160,90`)), false);
  assert.equal(isSubtitleText(Array.from({ length: 9 }, (_, i) => `Dialogue: 0,0:0${i}:00.00,0:59:00.00,Default,,0,0,0,,Hi`).join('\n')), true);
  assert.equal(hasSubtitleName('https://a.example/subs/film.en.vtt?t=1'), true);
  for (const name of ['thumbnails.vtt', 'sprite-1.vtt', 'chapters.vtt', 'storyboard.vtt', 'film.mp4']) assert.equal(hasSubtitleName(`https://a.example/${name}`), false, name);
  assert.deepEqual(['film.en.vtt', 'film_English.srt', 'x.vtt?lang=pt-BR', 'film.vtt'].map(name => languageOf(`https://a.example/${name}`)), ['en', 'en', 'pt-BR', '']);
});

test('finds the subtitles that the settings of a player name', () => {
  const settings = String.raw`jwplayer("p").setup({tracks:[{file:"https:\/\/a.example\/s\/en.vtt",label:"English",kind:"captions"},{"file":"/s/hi.srt","label":"Hindi"},{file:"/t/thumbnails.vtt",kind:"thumbnails"}]})`;
  assert.deepEqual(subtitlesIn(settings), [
    { url: 'https://a.example/s/en.vtt', language: 'en', label: 'English' },
    { url: '/s/hi.srt', language: 'hi', label: 'Hindi' },
  ]);
  assert.deepEqual(subtitlesIn('var x = 1'), []);
});

test('offers the other kinds of video file, also under a name that says nothing', () => {
  for (const name of ['a.avi', 'b.3gp', 'c.ogv', 'd.wmv', 'e.flv', 'f.mpg?x=1'])
    assert.equal(kindOf(`https://a.example/${name}`, 'application/octet-stream'), 'file', name);
  // Programs and pages with such a name are no films.
  assert.equal(kindOf('https://a.example/x.avi', 'application/javascript'), null);
  assert.equal(kindOf('https://a.example/x.3gp', 'text/html'), null);
});

test('takes one large .ts file for a film, and the small pieces of a stream for pieces', () => {
  assert.equal(kindOf('https://a.example/film.ts', 'video/mp2t', 'media', 700e6), 'file');
  assert.equal(kindOf('https://a.example/film.ts?t=1', 'application/octet-stream', '', 700e6), 'file');
  assert.equal(kindOf('https://a.example/seg-3.ts', 'video/mp2t', 'xmlhttprequest', 8e6), null);
  assert.equal(kindOf('https://a.example/1.ts', 'video/mp2t', 'xmlhttprequest'), null);
  // Cut out of a larger file, or a page about one.
  assert.equal(kindOf('https://a.example/x.ts?range=0-900', 'video/mp2t', '', 700e6), null);
  assert.equal(kindOf('https://a.example/x.ts', 'text/html', '', 700e6), null);
  // One large file that a playlist cuts into pieces is named by it, so that it is not offered beside the stream.
  assert.deepEqual(readPlaylist('hls', '#EXTM3U\n#EXT-X-BYTERANGE:9@0\nall.ts\n#EXT-X-BYTERANGE:9@9\nall.ts\n#EXT-X-ENDLIST', base).children, ['https://media.example/show/all.ts']);
});

test('takes what a video element loads for a video, whatever the website calls it', () => {
  assert.equal(kindOf('https://a.example/stream?id=5', 'application/octet-stream', 'media'), 'file');
  assert.equal(kindOf('https://a.example/stream?id=5', '', 'media'), 'file');
  assert.equal(kindOf('https://a.example/stream?id=5', 'application/octet-stream', 'xmlhttprequest'), null);
  assert.equal(kindOf('https://a.example/gone', 'text/html', 'media'), null);
  assert.equal(kindOf('https://a.example/1.m4s', '', 'media'), null);
});

test('recognises a playlist behind another name', () => {
  assert.equal(mayBePlaylist('https://a.example/load.php?id=1', 'text/plain; charset=utf-8', 'xmlhttprequest'), true);
  assert.equal(mayBePlaylist('https://a.example/api', 'application/json', 'xmlhttprequest'), false);
  assert.equal(mayBePlaylist('https://a.example/x', 'text/plain', 'script'), false);
  assert.equal(mayBePlaylist('https://a.example/seg-3.ts', 'application/octet-stream', 'xmlhttprequest'), false);
  assert.equal(kindOfText('\uFEFF#EXTM3U\n#EXT-X-VERSION:3'), 'hls');
  assert.equal(kindOfText('<?xml version="1.0"?>\n<!-- made by x -->\n<MPD type="static">'), 'dash');
  for (const text of ['', 'hello', '<html>', '{"a":"#EXTM3U"}']) assert.equal(kindOfText(text), null);
});

test('finds the videos that a script names', () => {
  assert.deepEqual(namedIn(String.raw`player.setup({"file":"https:\/\/a.example\/v\/master.m3u8?t=1\u0026e=2","image":"p.jpg"})`), ['https://a.example/v/master.m3u8?t=1&e=2']);
  assert.deepEqual(namedIn(`var x = '/films/one.mp4', y = "/films/one.mp4", z = "init.mp4", t = "a film.mp4 b"`), ['/films/one.mp4']);
  assert.deepEqual(namedIn('const a = "nothing here"'), []);
  const large = '"' + 'a'.repeat(5e5) + '.mp4';
  const start = Date.now();
  assert.deepEqual(namedIn(large + '"b"'.repeat(3e4)), []);
  assert.ok(Date.now() - start < 300, `took ${Date.now() - start} ms`);
});

test('reads qualities and languages of an HLS stream', () => {
  const found = readPlaylist('hls', `#EXTM3U
#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="Hindi",LANGUAGE="hi",URI="audio/hi.m3u8"
#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="English",LANGUAGE="en",URI="audio/en.m3u8"
#EXT-X-STREAM-INF:BANDWIDTH=1,RESOLUTION=1280x720,AUDIO="a"
720.m3u8
#EXT-X-STREAM-INF:BANDWIDTH=2,RESOLUTION=1920x1080,AUDIO="a"
1080.m3u8`, base);
  assert.deepEqual(found.heights, [1080, 720]);
  assert.deepEqual(found.languages, ['hi', 'en']);
  assert.ok(found.children.includes('https://media.example/show/audio/hi.m3u8') && found.children.includes('https://media.example/show/720.m3u8'));
  assert.equal(found.live, false);
  assert.equal(found.isProtected, false);
});

test('tells live, finished and single-file streams apart', () => {
  assert.equal(readPlaylist('hls', '#EXTM3U\n#EXTINF:4,\n1.ts', base).live, true);
  assert.equal(readPlaylist('hls', '#EXTM3U\n#EXTINF:4,\n1.ts\n#EXT-X-ENDLIST', base).live, false);
  assert.deepEqual(readPlaylist('hls', '#EXTM3U\n#EXT-X-BYTERANGE:9@0\nall.mp4\n#EXT-X-BYTERANGE:9@9\nall.mp4\n#EXT-X-ENDLIST', base).children, ['https://media.example/show/all.mp4']);
});

test('recognises protected streams, and ordinary encryption as playable', () => {
  const key = line => readPlaylist('hls', `#EXTM3U\n${line}\n#EXTINF:4,\n1.ts`, base).isProtected;
  assert.equal(key('#EXT-X-KEY:METHOD=SAMPLE-AES,URI="skd://x",KEYFORMAT="com.apple.streamingkeydelivery"'), true);
  assert.equal(key('#EXT-X-KEY:METHOD=AES-128,URI="k",KEYFORMAT="com.widevine"'), true);
  assert.equal(key('#EXT-X-KEY:METHOD=AES-128,URI="key.bin"'), false);
  assert.equal(key('#EXT-X-KEY:METHOD=AES-128,URI="key.bin",KEYFORMAT="identity"'), false);
  assert.equal(readPlaylist('dash', '<MPD type="static"><ContentProtection schemeIdUri="x"/></MPD>', base).isProtected, true);
});

test('reads a DASH stream and refuses anything that is not a playlist', () => {
  const found = readPlaylist('dash', `<MPD type="dynamic"><AdaptationSet contentType="audio" lang="ta"></AdaptationSet>
    <AdaptationSet mimeType="video/mp4"><Representation id="1" height="480"/><Representation id="2" height="1080"><BaseURL>v.mp4?a=1&amp;b=2</BaseURL></Representation></AdaptationSet></MPD>`, base);
  assert.deepEqual([found.heights, found.languages, found.live, found.children], [[1080, 480], ['ta'], true, ['https://media.example/show/v.mp4?a=1&b=2']]);
  assert.equal(readPlaylist('hls', '<html>', base), null);
  assert.equal(readPlaylist('dash', '<html>', base), null);
});

test('reads how large each quality gets, and how long a stream is', () => {
  const master = readPlaylist('hls', '#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=9000,AVERAGE-BANDWIDTH=5000,RESOLUTION=1920x1080\na.m3u8\n#EXT-X-STREAM-INF:PROGRAM-ID=1,BANDWIDTH=3000,RESOLUTION=1280x720\nb.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=2000,RESOLUTION=1280x720\nc.m3u8', base);
  assert.deepEqual([master.heights, master.rates, master.duration], [[1080, 720], [5000, 3000], 0]);
  assert.equal(readPlaylist('hls', '#EXTM3U\n#EXTINF:4.5,\n1.ts\n#EXTINF:3,name\n2.ts\n#EXT-X-ENDLIST', base).duration, 7500);
  assert.equal(readPlaylist('hls', '#EXTM3U\n#EXTINF:4.5,\n1.ts', base).duration, 0);
  const dash = readPlaylist('dash', '<MPD type="static" mediaPresentationDuration="PT1H2M3.5S"><AdaptationSet contentType="audio"><Representation bandwidth="100"/></AdaptationSet><AdaptationSet><Representation height="720" bandwidth="900"/></AdaptationSet></MPD>', base);
  assert.deepEqual([dash.duration, dash.heights, dash.rates], [3723500, [720], [1000]]);
});

test('tells a piece of a stream from a film by its first bytes', () => {
  const media = name => new Uint8Array(readFileSync(new URL('media/' + name, import.meta.url)));
  assert.deepEqual(readStart(media('film-360.mp4')), { isPiece: false, isSilent: false, isSound: false });
  assert.deepEqual(readStart(media('film.webm')), { isPiece: false, isSilent: false, isSound: false });
  assert.equal(readStart(media('dash-0-1.m4s')).isPiece, true);
  // The first bytes of a stream with only a picture.
  assert.deepEqual(readStart(media('dash-0-init.mp4')), { isPiece: false, isSilent: true, isSound: false });
  // And of the sound that belongs to it, which a website may call a video too.
  assert.deepEqual(readStart(media('dash-2-init.mp4')), { isPiece: false, isSilent: false, isSound: true });
  assert.equal(isTooSmall(media('dash-0-init.mp4').length), true);
  assert.equal(isTooSmall(0), false);
});

test('knows a preview by what the page does with it', () => {
  const clip = { src: 'https://a.example/x.mp4', duration: 12, muted: true, loop: true, controls: false };
  assert.equal(isPreview(clip), true);
  assert.equal(isPreview({ ...clip, muted: false }), false);
  assert.equal(isPreview({ ...clip, controls: true }), false);
  assert.equal(isPreview({ ...clip, duration: 900 }), false);
  assert.equal(isPreview({ ...clip, loop: false }), false);
  assert.equal(isPreview({ ...clip, loop: false, src: 'https://a.example/previews/x.mp4' }), true);
  assert.equal(isPreview({ ...clip, duration: 0 }), false);
  for (const name of ['thumbs/5.mp4', 'a_preview.mp4', 'v/hover-3.webm', 'sprite.mp4']) assert.equal(hasPreviewName('https://a.example/' + name), true, name);
  for (const name of ['thumbelina.mp4', 'films/the-previewer.mp4', 'x.mp4?from=preview']) assert.equal(hasPreviewName('https://a.example/' + name), false, name);
});

test('reads the height that a label or an address names', () => {
  const heights = { '1080p': 1080, 'HD 720': 720, '1080p60 HD': 1080, '1920x1080': 1080, '4K': 2160, '/v/film_720p.mp4': 720, '/720/film-1080p.mp4': 1080, '/480P_2000K_55.mp4': 480, 'mp4_360': 360, 'High': 0, '': 0, '/v/10801.mp4': 0, 'film-2160.webm': 2160 };
  for (const [text, height] of Object.entries(heights)) assert.equal(heightOf(text), height, text);
  assert.equal(heightOf(null), 0);
});

test('puts the qualities of one film together, and never two films', () => {
  const heights = text => versionsIn(text).map(set => set.map(({ height }) => height));
  // By a list with labels, by a map, and by addresses that differ in nothing else.
  assert.deepEqual(heights(String.raw`{"sources":[{"file":"https:\/\/c.example\/x1\/a.mp4?t=1\u0026e=2","label":"720p"},{"file":"https:\/\/c.example\/x2\/b.mp4","label":"1080p"}]}`), [[1080, 720]]);
  assert.equal(versionsIn(String.raw`{"sources":[{"file":"https:\/\/c.example\/a.mp4?t=1\u0026e=2","label":"720p"},{"file":"/b.mp4","label":"1080p"}]}`)[0][1].url, 'https://c.example/a.mp4?t=1&e=2');
  assert.deepEqual(heights(`var files = { "1080p": "/a/9f.mp4", '480p': '/a/7c.mp4' }`), [[1080, 480]]);
  assert.deepEqual(heights(`setup({ low: '/v/55/film_480P_900K.mp4', high: "/v/55/film_1080P_4000K.mp4" })`), [[1080, 480]]);
  // Several films, each with a name of its own.
  assert.deepEqual(heights(`[{"title":"One","file":"/1/a.mp4","quality":"1080p"},{"title":"Two","file":"/2/b.mp4","quality":"720p"}]`), []);
  assert.deepEqual(heights(`["/v/1/film_1080p.mp4", "/v/2/film_720p.mp4"]`), []);
  assert.deepEqual(heights(`[{"title":"One","sources":[{"src":"/1/a.mp4","res":1080},{"src":"/1/b.mp4","res":720}]},{"title":"Two","sources":[{"src":"/2/a.mp4","res":1080},{"src":"/2/b.mp4","res":480}]}]`), [[1080, 720], [1080, 480]]);
  assert.deepEqual(heights(`["/v/1/preview_1080p.mp4", "/v/1/preview_720p.mp4"]`), []);
  const start = Date.now();
  versionsIn('[' + '{"file":"/v/film_720p.mp4","label":"720p"},'.repeat(12000));
  assert.ok(Date.now() - start < 1000, `took ${Date.now() - start} ms`);
});

test('knows the original that a copy was made from', () => {
  const pairs = { 'film.mp4': ['film_512kb.mp4', 'film.480p.webm', 'film.mp4.1080p.vp9.webm', 'film-low.mp4', 'film.ia.mp4', 'FILM_854x480.mp4'], 'Film_4K.webm': ['Film_4K.webm.480p.vp9.webm'] };
  for (const [name, copies] of Object.entries(pairs)) for (const copy of copies) assert.ok(isOriginalOf(`https://a.example/${name}`, `https://b.example/x/${copy}?t=1`), copy);
  for (const other of ['film.mp4', 'film-2.mp4', 'film-102.mp4', 'film_trailer.mp4', 'films_720p.mp4', 'other_720p.mp4']) assert.ok(!isOriginalOf('https://a.example/film.mp4', `https://a.example/${other}`), other);
  assert.ok(!isOriginalOf('https://a.example/v.mp4', 'https://a.example/v_720p.mp4'));
});

test('reads the height of the picture from the file itself', () => {
  const media = name => new Uint8Array(readFileSync(new URL('media/' + name, import.meta.url)));
  for (const [name, height] of Object.entries({ 'film-1080.mp4': 1080, 'film-360.mp4': 360, 'dash-0-init.mp4': 1080 })) {
    const film = media(name), start = readIndex(film.slice(0, 2000));
    // The index of a file may come after its film.
    assert.equal(start.height || readIndex(film.slice(start.next)).height, height, name);
  }
  // With 200 kB of film before the index.
  const film = media('film-720.mp4'), first = new DataView(film.buffer, film.byteOffset).getUint32(0), body = new Uint8Array(200_000);
  body.set([0, 3, 13, 64, 0x6d, 0x64, 0x61, 0x74]);
  const late = new Uint8Array([...film.slice(0, first), ...body, ...film.slice(first)]), { height, next } = readIndex(late.slice(0, 65536));
  assert.deepEqual([height, next, readIndex(late.slice(next, next + 65536)).height], [0, first + 200_000, 720]);
  assert.ok(readIndex(media('film.webm').slice(0, 4000)).height > 0);
  // A picture that stands upright is named by its width, as everywhere: 1080 by 1920 is 1080p.
  const upright = media('film-1080.mp4'), head = Buffer.from(upright.buffer, upright.byteOffset, upright.byteLength), tkhd = head.indexOf('tkhd');
  assert.ok(tkhd > 0);
  const at = tkhd + 4 + (upright[tkhd + 4] === 1 ? 92 : 80), across = head.readUInt32BE(at - 4), down = head.readUInt32BE(at);
  head.writeUInt32BE(down, at - 4);
  head.writeUInt32BE(across, at);
  assert.equal(readIndex(upright).height, 1080);
  for (const nothing of [new Uint8Array(0), new Uint8Array(5000), media('hls-720-0.ts').slice(0, 5000), new TextEncoder().encode('<html>'.repeat(100))]) assert.deepEqual(readIndex(nothing), { height: 0, next: 0 });
});

test('a file that says nonsense about its own parts is left alone', () => {
  // A part that gives its length the long way, and claims less than its own head. The finder once read such a one forever.
  for (const length of [0n, 1n, 15n, 1n << 62n]) {
    const bytes = new Uint8Array(256);
    bytes.set([0, 0, 0, 1, ...new TextEncoder().encode('ftyp')]);
    new DataView(bytes.buffer).setBigUint64(8, length);
    assert.deepEqual({ ...vm.runInNewContext('readIndex(bytes)', { readIndex, bytes }, { timeout: 1000 }) }, { height: 0, next: 0 }, String(length));
  }
});

test('says no more about the page than a browser does', () => {
  assert.equal(refererFor('https://a.example/secret?id=1#x', 'https://a.example/v.mp4'), 'https://a.example/secret?id=1');
  assert.equal(refererFor('https://a.example/secret?id=1', 'https://b.example/v.mp4'), 'https://a.example/');
  assert.equal(refererFor('https://a.example/secret', 'http://a.example/v.mp4'), '');
  assert.equal(refererFor('', 'https://b.example/v.mp4'), '');
});

test('picks the player that a page shows in a frame of its own', () => {
  const frame = (url, width, height, full = true) => ({ url, width, height, full });
  assert.equal(embedOf([frame('https://ads.example/big', 800, 600, false), frame('https://play.example/e/1', 360, 203), frame('https://play.example/e/small', 210, 118)]), 'https://play.example/e/1');
  // Too small to be watched, or no website.
  assert.equal(embedOf([frame('https://a.example/dot', 1, 1), frame('about:blank', 400, 300)]), '');
});
