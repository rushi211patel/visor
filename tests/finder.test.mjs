import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

const source = readFileSync(new URL('../app/src/main/assets/finder/rules.js', import.meta.url), 'utf8');
const module = { exports: {} };
new Function('module', source)(module);
const { kindOf, readPlaylist } = module.exports;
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
