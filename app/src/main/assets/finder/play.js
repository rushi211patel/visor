// Follows the videos of a page: how long they are, whether they still play after the page changed, and whether one is locked.
const started = new WeakMap(), told = new WeakMap();
const tell = message => browser.runtime.sendMessage(message).catch(() => {});

function describe(item) {
  if (!(item instanceof HTMLVideoElement) || !item.currentSrc || !(item.duration > 0)) return;
  const element = { src: item.currentSrc, duration: item.duration, height: item.videoHeight, width: item.videoWidth, muted: item.muted || item.volume === 0, loop: item.loop, controls: item.controls };
  // The same element is told about again only when something about it is different.
  const text = JSON.stringify(element);
  if (told.get(item) === text) return;
  told.set(item, text);
  // An endless one is live, and has no length that could be sent.
  tell({ element: { ...element, duration: Number.isFinite(element.duration) ? element.duration : 0 } });
}

// A film that someone plays on purpose: with sound, in view, not going round, on a page that was tapped. Oriel may take it into its player.
function watching({ target }) {
  if (!(target instanceof HTMLVideoElement) || target.paused || target.muted || !target.volume || target.loop || !(target.duration > 0) || !navigator.userActivation?.hasBeenActive) return;
  const { width, height } = target.getBoundingClientRect();
  if (width && height) tell({ watching: { src: target.currentSrc, duration: Number.isFinite(target.duration) ? target.duration : 0, at: target.currentTime } });
}
for (const event of ['playing', 'volumechange']) addEventListener(event, watching, true);

// A player may be sealed off in a part of its own, from which nothing is heard outside. After a tap, the videos in such parts
// are looked for and listened to directly. Only after a tap, so that nothing is searched while a page is just read.
const heard = new WeakSet();
const sealedVideos = part => [...part.querySelectorAll('*')].flatMap(({ openOrClosedShadowRoot: inside }) => inside ? [...inside.querySelectorAll('video'), ...sealedVideos(inside)] : []);
const hear = ({ target }) => { describe(target); watching({ target }); };
let search;
addEventListener('click', () => {
  clearTimeout(search);
  search = setTimeout(() => {
    for (const video of sealedVideos(document)) {
      if (heard.has(video)) continue;
      heard.add(video);
      for (const event of ['loadedmetadata', 'playing', 'volumechange']) video.addEventListener(event, hear);
      hear({ target: video });
    }
  }, 500);
}, { capture: true, passive: true });

addEventListener('loadstart', ({ target }) => started.set(target, Date.now()), true);
for (const event of ['loadedmetadata', 'playing', 'volumechange']) addEventListener(event, ({ target }) => describe(target), true);
addEventListener('encrypted', () => tell({ locked: true }), true);

/** Whether a video from before [time] is still what people see here: it plays, or it stands paused in view. */
function plays(time) {
  return [...document.querySelectorAll('video')].some(item => {
    if (!item.currentSrc || item.ended || (started.get(item) ?? 0) > time) return false;
    if (!item.paused) return true;
    const { width, height, top, bottom } = item.getBoundingClientRect();
    return item.readyState > 0 && width * height > innerWidth * innerHeight * 0.1 && bottom > innerHeight * 0.1 && top < innerHeight * 0.9;
  });
}

browser.runtime.onMessage.addListener(message => { if (message?.playsSince) return Promise.resolve(plays(message.playsSince)); });
