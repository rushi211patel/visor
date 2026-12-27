// The page helper tells the app where a website's picture is (app/src/main/assets/finder/tab.js).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import vm from 'node:vm';

const source = readFileSync(new URL('../app/src/main/assets/finder/tab.js', import.meta.url), 'utf8');

/** Runs the helper on a pretended page and returns what it told the app. */
async function told(links, address = 'https://a.example/film/1') {
  const reports = [];
  const link = ({ rel = 'icon', href, sizes = '', type = '' }) => ({ rel, type, sizes: sizes ? sizes.split(' ') : [], href: new URL(href, address).href });
  vm.runInNewContext(source, {
    URL, location: new URL(address), setTimeout,
    document: { readyState: 'complete', querySelectorAll: () => links.map(link) },
    addEventListener: () => {},
    browser: { runtime: { sendMessage: async () => 4, sendNativeMessage: async (name, message) => { reports.push(message); } } },
  });
  await new Promise(done => setImmediate(done));
  return reports.map(report => report.icon).filter(Boolean);
}

test('the largest picture that can be drawn', async () => {
  assert.deepEqual(await told([{ href: '/16.png', sizes: '16x16' }, { href: '/192.png', sizes: '192x192' }, { href: '/32.png', sizes: '32x32' }]), ['https://a.example/192.png']);
  assert.deepEqual(await told([{ href: '/small.ico' }, { rel: 'apple-touch-icon', href: '/touch.png' }]), ['https://a.example/touch.png']);
  assert.deepEqual(await told([{ href: '/logo.svg', sizes: 'any' }, { href: '/logo', type: 'image/svg+xml', sizes: '512x512' }, { href: '/48.png', sizes: '48x48' }]), ['https://a.example/48.png']);
});

test('without one, the usual place', async () => {
  assert.deepEqual(await told([]), ['https://a.example/favicon.ico']);
  assert.deepEqual(await told([{ href: 'http://plain.example/i.png' }]), ['https://a.example/favicon.ico']);
});

test('nothing from a page without encryption', async () => {
  assert.deepEqual(await told([], 'http://old.example/'), []);
});
