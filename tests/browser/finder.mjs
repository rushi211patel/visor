// VISOR_FIREFOX=/path/to/firefox node --test tests/browser/finder.mjs
import assert from 'node:assert/strict';
import { after, before, test } from 'node:test';
import { Firefox, pause } from './firefox.mjs';
import { openWebsite } from './website.mjs';

const program = process.env.VISOR_FIREFOX;
const skip = program ? false : 'Set VISOR_FIREFOX to a Firefox of the version of GeckoView in app/build.gradle.kts';
let site, firefox;
before(async () => {
  if (skip) return;
  site = await openWebsite();
  firefox = await Firefox.start(program, site.first + '/report');
  firefox.reports = site.reports;
  console.log('Firefox', firefox.version);
}, { timeout: 60000 });
after(async () => { await firefox?.stop(); site?.close(); });

const isVideo = report => report.event === 'video' && !report.isPreview;
const seen = (from, event = 'video') => firefox.reports.slice(from).filter(report => report.event === event);
const page = (name, body) => test(name, { skip, timeout: 40000 }, body);

page('ordinary MP4 and WebM, with their size and length', async () => {
  for (const [path, type] of [['/html5', 'video/mp4'], ['/webm', 'video/webm']]) {
    const from = await firefox.open(site.first + path);
    const video = await firefox.waitFor('the video', from, isVideo);
    assert.deepEqual([video.kind, video.type, video.size > 300_000, video.isPrivate], ['file', type, true, false]);
    assert.equal(video.referer, site.first + path);
    const about = await firefox.waitFor('its length', from, report => report.event === 'about');
    assert.deepEqual([Math.round(about.duration / 1000), about.url, about.isPreview], [8, video.url, false]);
    assert.equal(new Set(seen(from).map(({ url }) => url)).size, 1);
    // The page names no picture, so none is reported.
    assert.equal(seen(from, 'poster').length, 0);
  }
});

page('a video that loads only after a tap on Play', async () => {
  const from = await firefox.open(site.first + '/tap');
  await pause(500);
  assert.equal(seen(from).length, 0);
  await firefox.run("document.querySelector('button').click()");
  assert.equal((await firefox.waitFor('the video', from, isVideo)).url, site.first + '/film/film-720.mp4');
});

page('a film that a person starts with sound is told of, and one that plays muted is not', async () => {
  const from = await firefox.open(site.first + '/html5');
  await firefox.waitFor('the player', from, report => report.event === 'about');
  await firefox.run("document.querySelector('video').muted = true, document.querySelector('video').play()");
  await pause(600);
  assert.equal(seen(from, 'watching').length, 0);
  await firefox.run("document.querySelector('video').muted = false");
  const watching = await firefox.waitFor('that it is watched', from, report => report.event === 'watching');
  assert.deepEqual([watching.url, watching.duration], [site.first + '/film/film-1080.mp4', 8000]);
});

page('a film in a sealed player is told of after a tap starts it', async () => {
  const from = await firefox.open(site.first + '/sealed');
  await pause(1500);
  // A tap on the player, as a person starts it. The page itself cannot reach the video in there.
  await firefox.click(100, 60);
  await pause(300);
  await firefox.run('1');
  const watching = await firefox.waitFor('that it is watched', from, report => report.event === 'watching');
  assert.equal(watching.url, site.first + '/film/film-720.mp4');
});

page('HLS with its qualities, languages and rates, and none of its pieces', async () => {
  const from = await firefox.open(site.first + '/hls');
  await firefox.run('start()');
  const stream = await firefox.waitFor('the stream', from, isVideo);
  assert.deepEqual([stream.kind, stream.heights, stream.languages], ['hls', [1080, 720, 360], ['eng', 'hin']]);
  assert.ok(stream.rates[0] > stream.rates[1] && stream.rates[1] > stream.rates[2]);
  await pause(300);
  const others = seen(from).filter(video => video.url !== stream.url);
  assert.ok(others.length > 0 && others.every(video => stream.children.includes(video.url)), JSON.stringify(others));
  assert.ok(others.some(video => video.duration === 8000));
});

page('DASH that a script plays piece by piece', async () => {
  const from = await firefox.open(site.first + '/dash');
  const about = await firefox.waitFor('the player', from, report => report.event === 'about');
  assert.deepEqual([about.url, Math.round(about.duration / 1000), about.height, about.isPreview], ['', 8, 1080, false]);
  // The page asks for it, and the finder may have looked a moment earlier. The app keeps one for each address.
  const streams = seen(from);
  assert.ok(streams.length > 0 && new Set(streams.map(({ url }) => url)).size === 1);
  for (const { kind, heights, duration } of streams) assert.deepEqual([kind, heights, duration], ['dash', [1080, 360], 8000]);
});

page('what the page before still gets is not the video of the next one', async () => {
  await firefox.open(site.first + '/slow');
  // Not a new document at once: the answer for the old one arrives while this one is open.
  const from = await firefox.open(site.first + '/tap');
  await pause(900);
  assert.deepEqual(seen(from), []);
});

page('a playlist behind another name', async () => {
  const from = await firefox.open(site.first + '/hidden');
  assert.equal((await firefox.waitFor('the stream', from, isVideo)).kind, 'hls');
});

page('a player from another website, and the next episode in the same place', async () => {
  const from = await firefox.open(site.first + '/embed');
  const one = await firefox.waitFor('the first', from, isVideo);
  assert.deepEqual([one.url, one.referer], [site.second + '/film/film-720.mp4', site.second + '/player?film=720']);
  await firefox.run(`f.src = '${site.second}/player?film=1080'`);
  const gone = await firefox.waitFor('the frame to change', from, report => report.event === 'frame');
  assert.ok(one.frames.includes(gone.frame));
  const two = await firefox.waitFor('the second', from, report => isVideo(report) && report.url.includes('1080'));
  assert.ok(firefox.reports.indexOf(gone) < firefox.reports.indexOf(two));
});

page('what the page before still asks for while the next one is on its way', async () => {
  await firefox.open(site.first + '/restless');
  const from = await firefox.open(site.second + '/tap');
  await pause(700);
  assert.deepEqual(seen(from), []);
});

page('what the page before had begun to get when the next one answered', async () => {
  await firefox.open(site.first + '/dripping');
  await pause(500);
  const from = await firefox.open(site.second + '/late');
  await pause(900);
  assert.deepEqual(seen(from).map(({ url }) => url), []);
});

page('a page that changes without loading anew', async () => {
  const from = await firefox.open(site.first + '/app');
  await firefox.waitFor('the first film', from, isVideo);
  await firefox.waitFor('it to play', from, report => report.event === 'about');
  // Only the address changes, and the same film goes on.
  await firefox.run("history.replaceState({}, '', '/app?t=3')");
  await firefox.waitFor('the same page', from, report => report.event === 'page' && report.isSame && report.url.endsWith('?t=3'), 3);
  await pause(1500);
  assert.equal(seen(from, 'page').some(report => report.since), false);
  await firefox.run("go('/app/next', 'film-720.mp4')");
  const moved = await firefox.waitFor('the next page', from, report => report.event === 'page' && report.since, 3);
  const next = await firefox.waitFor('the next film', from, report => isVideo(report) && report.url.includes('720'));
  assert.ok(moved.url.endsWith('/app/next') && next.at >= moved.since && seen(from)[0].at < moved.since);
  // A page without a film, with an address that only this kind of app has.
  await firefox.run("document.querySelector('main').innerHTML = 'A list'; location.hash = '#/list'");
  await firefox.waitFor('the page without a film', from, report => report.event === 'page' && report.since && report.url.endsWith('#/list'), 3);
});

page('better qualities that the page names and does not play', async () => {
  for (const path of ['/qualities', '/settings']) {
    const from = await firefox.open(site.first + path);
    const { url, versions } = await firefox.waitFor('its qualities', from, report => report.event === 'versions');
    assert.ok(seen(from).some(video => isVideo(video) && video.url === url));
    // The one that is gone is not offered.
    assert.deepEqual(versions.map(({ height, size }) => [height, size > 300_000]), [[1080, true], [720, true], [360, true]]);
  }
});

page('the original that a page links beside a small copy', async () => {
  const from = await firefox.open(site.first + '/original');
  const { url, versions } = await firefox.waitFor('the original', from, report => report.event === 'versions');
  assert.equal(url, site.first + '/film/clip_512kb.mp4');
  // Nobody named the heights. They are in the files, and another film is left alone.
  assert.deepEqual(versions.map(version => [version.url, version.height]), [[site.first + '/film/clip.mp4', 1080], [url, 360]]);
});

page('one film as a stream and as files', async () => {
  const from = await firefox.open(site.first + '/sources');
  const { urls } = await firefox.waitFor('its sources', from, report => report.event === 'same');
  assert.deepEqual(urls, ['/media/dash.mpd', '/film/film-720.mp4', '/film/film-1080.mp4'].map(path => site.first + path));
});

page('previews are not taken for the video', async () => {
  const from = await firefox.open(site.first + '/previews');
  await firefox.waitFor('a clip to play', from, report => report.event === 'about');
  await pause(400);
  assert.ok(seen(from, 'about').every(report => report.isPreview) && seen(from).every(report => report.isPreview));
});

page('pieces with ordinary names are not videos, and the app learns that there is one it cannot read', async () => {
  const from = await firefox.open(site.first + '/pieces');
  await firefox.waitFor('it to play', from, report => report.event === 'about');
  assert.deepEqual(seen(from), []);
  const next = await firefox.open(site.first + '/unknown');
  await firefox.waitFor('a note about it', next, report => report.event === 'unknown', 12);
  assert.deepEqual(seen(next), []);
});

page('an address that leads to another one', async () => {
  const from = await firefox.open(site.first + '/redirect');
  const video = await firefox.waitFor('the video', from, isVideo);
  assert.match(video.url, /film-720\.mp4\?token=/);
  assert.equal(video.asked, site.first + '/get.php?id=7');
});

page('a video that is only named is asked for without cookies, and without saying which page', async () => {
  // The cookie of the other website is there, and must not be sent.
  await firefox.open(site.second + '/html5');
  const from = await firefox.open(site.first + '/named');
  const count = site.asked.length;
  const video = await firefox.waitFor('the video', from, isVideo);
  assert.equal(video.referer, site.first + '/');
  const { headers } = site.asked.findLast(({ path }) => path === '/film/film-720.mp4');
  assert.deepEqual([headers.referer, headers.cookie, headers.origin], [site.first + '/', undefined, undefined]);
  assert.ok(site.asked.length - count < 6);
  // The first bytes of the file say how high its picture is.
  assert.deepEqual(video.heights, [720]);
});

page('a sign-in stays with its website when that leads on to another one', async () => {
  await firefox.open(site.second + '/html5');
  const from = await firefox.open(site.first + '/leads-away');
  const { versions } = await firefox.waitFor('the qualities', from, report => report.event === 'versions');
  assert.deepEqual(versions.map(({ height }) => height), [1080, 360]);
  const first = site.asked.findLast(({ path }) => path === '/away.mp4'), then = site.asked.findLast(({ path }) => path === '/film/film-1080.mp4?away');
  assert.equal(first.headers.cookie, 'site=first');
  assert.deepEqual([then.host, then.headers.cookie, then.headers.authorization], [new URL(site.second).host, undefined, undefined]);
});

page('a locked video', async () => {
  const from = await firefox.open(site.first + '/locked');
  await firefox.waitFor('the lock', from, report => report.event === 'locked');
});

page('a sign-in on the website that has the pieces', async () => {
  await firefox.open(site.second + '/html5');
  const from = await firefox.open(site.first + '/signed-in');
  const session = await firefox.waitFor('the sign-in', from, report => report.event === 'session');
  // Cookies of 127.0.0.1 and localhost are apart, so this is the one of the second website.
  assert.deepEqual([session.origin, session.cookie.includes('site=second')], [site.second, true]);
});

// Oriel's controls over a page in full screen

const say = message => firefox.run(`dispatchEvent(new CustomEvent('visor', { detail: ${JSON.stringify(JSON.stringify(message))} }))`);
const box = `(() => { const { left, top, right, bottom } = v.getBoundingClientRect(), high = (right - left) * 9 / 16; return JSON.stringify([left <= 1, right >= innerWidth - 1, (top + bottom - high) / 2 <= 1, (top + bottom + high) / 2 >= innerHeight - 1]); })()`;

page('a video in full screen follows the controls that the app lays over it', async () => {
  const from = await firefox.open(site.first + '/theatre');
  await firefox.waitFor('it to play', from, report => report.event === 'about');
  assert.deepEqual(seen(from, 'screen'), []);
  await firefox.click(150, 100);
  const first = await firefox.waitFor('the controls', from, report => report.event === 'screen' && report.speed);
  assert.deepEqual([first.speed, first.isFilled, first.canFill], [1, false, true]);
  assert.equal(await firefox.run(box), '[false,false,false,false]');
  await say({ isFilled: true });
  await firefox.waitFor('it to fill the screen', from, report => report.event === 'screen' && report.isFilled);
  // No bars on any side, although the picture has another shape than its place on the page.
  assert.equal(await firefox.run(box), '[true,true,true,true]');
  // The page gives it another place. It still fills the screen.
  await firefox.run("v.style.cssText += 'width: 30vw; height: 30vh; margin-left: 20vw'; new Promise(done => setTimeout(done, 300))");
  assert.equal(await firefox.run(box), '[true,true,true,true]');
  await say({ speed: 1.5 });
  await firefox.waitFor('the speed', from, report => report.event === 'screen' && report.speed === 1.5 && report.isFilled);
  assert.equal(await firefox.run('v.playbackRate'), 1.5);
  await say({ isFilled: false });
  await firefox.waitFor('the whole picture', from, report => report.event === 'screen' && report.speed === 1.5 && !report.isFilled);
  assert.equal(await firefox.run('getComputedStyle(v).scale + getComputedStyle(v).translate'), 'nonenone');
  // A finger on the menu scrolls it, and one on the video is for Oriel.
  const touch = id => firefox.run(`${id}.dispatchEvent(new Event('touchstart', { bubbles: true }))`), lists = () => seen(from, 'screen').filter(report => report.isInList).length;
  await touch('v'); await touch('box'); await pause(200);
  assert.equal(lists(), 0);
  await touch('item');
  await firefox.waitFor('the list', from, report => report.isInList);
  await say({ isFilled: true });
  await firefox.run('document.exitFullscreen()');
  await firefox.waitFor('the end', from, report => report.event === 'screen' && report.isOpen === false);
  assert.equal(await firefox.run('getComputedStyle(v).scale'), 'none');
});

page('a player from another website in full screen answers once, and a game has no such controls', async () => {
  const from = await firefox.open(site.first + '/theatre-frame');
  await firefox.waitFor('it to play', from, report => report.event === 'about');
  const { contexts } = await firefox.call('browsingContext.getTree', { root: firefox.tab });
  await firefox.click(100, 100, contexts[0].children[0].context);
  await firefox.waitFor('the controls', from, report => report.event === 'screen' && report.canFill);
  await pause(700);
  assert.equal(seen(from, 'screen').filter(report => report.isOpen).length, 1);
  await firefox.run('document.exitFullscreen()');
  await firefox.waitFor('the end', from, report => report.event === 'screen' && report.isOpen === false);
  const game = await firefox.open(site.first + '/game');
  await firefox.click(150, 100);
  await pause(700);
  assert.equal(await firefox.run('!!document.fullscreenElement'), true);
  assert.deepEqual(seen(game, 'screen'), []);
  await firefox.run('document.exitFullscreen()');
});
