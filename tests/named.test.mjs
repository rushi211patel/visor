// A video that a page names but has not started reaches the app also when something hiccups on the way:
// app/src/main/assets/finder/look.js sends the address, and background.js asks for the file.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import vm from 'node:vm';

const read = name => readFileSync(new URL(`../app/src/main/assets/finder/${name}`, import.meta.url), 'utf8');
const rules = read('rules.js'), look = read('look.js'), background = read('background.js');
const film = 'https://a.example/film.mp4';
const settle = () => new Promise(done => setImmediate(done));

/** Runs the reader on a pretended page with one film. The first [failures] messages find nobody listening. */
async function sent(failures) {
  const messages = [], timers = [];
  let calls = 0;
  const video = { getAttribute: () => film, querySelectorAll: () => [] };
  vm.runInNewContext(`${rules}\n${look}`, {
    URL, document: { baseURI: 'https://a.example/named', scripts: [], querySelectorAll: selector => selector === 'video' ? [video] : [] },
    requestIdleCallback: work => timers.push(work), setTimeout: (work, time, ...more) => timers.push(() => work(...more)),
    browser: { runtime: { onMessage: { addListener() {} }, sendMessage: async message => {
      if (calls++ < failures) throw new Error('Could not establish connection. Receiving end does not exist.');
      messages.push(message);
    } } },
  });
  // As time passes, everything that was planned runs.
  for (let turn = 0; turn < 100 && timers.length; turn++) { timers.shift()(); await settle(); }
  return messages.flatMap(message => [...message.named]);
}

test('the address arrives once when all is well', async () => {
  assert.deepEqual(await sent(0), [film]);
});

test('the address is sent again when the message did not arrive', async () => {
  assert.deepEqual(await sent(1), [film]);
  assert.deepEqual(await sent(4), [film]);
});

/** Hands the background script a named film, whose first [failures] requests do not get through. */
async function found(failures, answer = () => ({ ok: true, status: 206, url: film, headers: { get: name => ({ 'content-type': 'video/mp4', 'content-range': 'bytes 0-65535/900000' })[name] }, body: null }), pages = [['https://a.example/named', 1]]) {
  const videos = [], sentWith = [];
  let asked = 0, listen, beforeSending;
  const event = { addListener() {} };
  vm.runInNewContext(`${rules}\n${background}`, {
    URL, Headers, AbortController, TextDecoder, clearTimeout, navigator: { userAgent: 'test' },
    setTimeout: work => setImmediate(work),
    fetch: async url => {
      if (asked++ < failures) throw new TypeError('NetworkError');
      // As the browser does: the headers are looked at a moment after the request was made.
      await settle();
      const added = beforeSending({ url, originUrl: 'moz-extension://x/background', requestHeaders: [] });
      sentWith.push(added?.requestHeaders.find(header => header.name === 'Referer')?.value);
      return answer();
    },
    browser: {
      webRequest: { onSendHeaders: event, onHeadersReceived: event, onBeforeSendHeaders: { addListener: added => { beforeSending = added; } }, onCompleted: event, onErrorOccurred: event },
      webNavigation: { onHistoryStateUpdated: event, onReferenceFragmentUpdated: event },
      tabs: { onRemoved: event },
      runtime: { getURL: () => 'moz-extension://x/', onMessage: { addListener: added => { listen = added; } }, sendNativeMessage: async (name, message) => { if (message.event === 'video') videos.push(message.url); } },
    },
  });
  for (const [url, id] of pages) listen({ named: [film] }, { tab: { id, incognito: false }, frameId: 0, url });
  for (let turn = 0; turn < 40; turn++) await settle();
  return { videos, asked, sentWith };
}

test('one request that does not get through is asked again', async () => {
  const counted = async failures => { const { videos, asked } = await found(failures); return { videos, asked }; };
  assert.deepEqual(await counted(0), { videos: [film], asked: 1 });
  assert.deepEqual(await counted(1), { videos: [film], asked: 2 });
});

test('it is not asked again and again, and what is no video is asked once', async () => {
  const counted = async (...how) => { const { videos, asked } = await found(...how); return { videos, asked }; };
  assert.deepEqual(await counted(9), { videos: [], asked: 2 });
  assert.deepEqual(await counted(0, () => ({ ok: false, status: 404, url: film, headers: { get: () => null } })), { videos: [], asked: 1 });
});

test('two tabs that ask about one file at the same time each send their own page', async () => {
  const { sentWith } = await found(0, undefined, [['https://a.example/one', 1], ['https://a.example/two', 2]]);
  assert.deepEqual(sentWith, ['https://a.example/one', 'https://a.example/two']);
});

test('no more is read than was asked for, however much the website sends', async () => {
  let pieces = 0;
  const endless = () => ({ ok: true, status: 206, url: film, headers: { get: name => ({ 'content-type': 'video/mp4', 'content-range': 'bytes 0-65535/900000' })[name] },
    body: new ReadableStream({ pull(stream) { pieces++; stream.enqueue(new Uint8Array(16384)); } }) });
  assert.deepEqual((await found(0, endless)).videos, [film]);
  assert.ok(pieces < 8, `${pieces} pieces were read`);
});

test('a film that the page plays as it is gets its quality named, also before its player says', async () => {
  const bytes = readFileSync(new URL('media/film-360.mp4', import.meta.url));
  const messages = [];
  let heard, asked = 0;
  const event = { addListener() {} };
  vm.runInNewContext(`${rules}\n${background}`, {
    URL, Headers, AbortController, TextDecoder, Uint8Array, DataView, clearTimeout, setTimeout: work => setImmediate(work), navigator: { userAgent: 'test' },
    fetch: async url => { asked++; return { ok: true, status: 206, url, headers: { get: name => ({ 'content-type': 'video/mp4', 'content-range': `bytes 0-65535/900000` })[name] }, body: new Blob([bytes.subarray(0, 65536)]).stream() }; },
    browser: {
      webRequest: { onSendHeaders: event, onHeadersReceived: { addListener: added => { heard = added; } }, onBeforeSendHeaders: event, onCompleted: event, onErrorOccurred: event },
      webNavigation: { onHistoryStateUpdated: event, onReferenceFragmentUpdated: event },
      tabs: { onRemoved: event },
      runtime: { getURL: () => 'moz-extension://x/', onMessage: event, sendNativeMessage: async (name, message) => { messages.push(message); } },
    },
  });
  const played = { requestId: '1', url: film, statusCode: 206, type: 'media', tabId: 1, frameId: 0, parentFrameId: -1, incognito: false, documentUrl: 'https://a.example/page', responseHeaders: [{ name: 'content-type', value: 'video/mp4' }, { name: 'content-range', value: 'bytes 0-899999/900000' }] };
  // A page asks for its film more than once.
  heard(played);
  heard({ ...played, requestId: '2' });
  for (let turn = 0; turn < 100; turn++) await settle();
  assert.deepEqual(messages.filter(message => message.event === 'about').map(message => [message.url, message.height]), [[film, 360]]);
  assert.equal(asked, 1);
});
