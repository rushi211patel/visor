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
