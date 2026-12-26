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
async function found(failures, answer = () => ({ ok: true, status: 206, url: film, headers: { get: name => ({ 'content-type': 'video/mp4', 'content-range': 'bytes 0-65535/900000' })[name] }, arrayBuffer: async () => new ArrayBuffer(0) })) {
  const videos = [];
  let asked = 0, listen;
  const event = { addListener() {} };
  vm.runInNewContext(`${rules}\n${background}`, {
    URL, Headers, AbortController, TextDecoder, clearTimeout, navigator: { userAgent: 'test' },
    setTimeout: work => setImmediate(work),
    fetch: async () => { if (asked++ < failures) throw new TypeError('NetworkError'); return answer(); },
    browser: {
      webRequest: { onSendHeaders: event, onHeadersReceived: event, onBeforeSendHeaders: event, onCompleted: event, onErrorOccurred: event },
      webNavigation: { onHistoryStateUpdated: event, onReferenceFragmentUpdated: event },
      tabs: { onRemoved: event },
      runtime: { getURL: () => 'moz-extension://x/', onMessage: { addListener: added => { listen = added; } }, sendNativeMessage: async (name, message) => { if (message.event === 'video') videos.push(message.url); } },
    },
  });
  listen({ named: [film] }, { tab: { id: 1, incognito: false }, frameId: 0, url: 'https://a.example/named' });
  for (let turn = 0; turn < 20; turn++) await settle();
  return { videos, asked };
}

test('one request that does not get through is asked again', async () => {
  assert.deepEqual(await found(0), { videos: [film], asked: 1 });
  assert.deepEqual(await found(1), { videos: [film], asked: 2 });
});

test('it is not asked again and again, and what is no video is asked once', async () => {
  assert.deepEqual(await found(9), { videos: [], asked: 2 });
  assert.deepEqual(await found(0, () => ({ ok: false, status: 404, url: film, headers: { get: () => null } })), { videos: [], asked: 1 });
});
