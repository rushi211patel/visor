import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

const source = readFileSync(new URL('../app/src/main/assets/finder/rules.js', import.meta.url), 'utf8');
const module = { exports: {} };
new Function('module', source)(module);
const { kindOf, kindOfText, mayBePlaylist, namedIn, readPlaylist } = module.exports;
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
  for (const name of ['1.ts', 'a.m4s?x=1', 'v.cmfv', 'sub.vtt', 'seg-12.mp4', 'init.mp4', 'init-stream0.mp4', 'chunk_3.mp4', 'video_frag12.mp4'])
    assert.equal(kindOf(`https://a.example/${name}`, 'video/mp4'), null, name);
  assert.equal(kindOf('https://a.example/watch/film.mp4', 'text/html; charset=utf-8'), null);
  assert.equal(kindOf('https://a.example/', 'text/html'), null);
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
