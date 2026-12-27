// While a video of the page fills the screen, Visor lays controls of its own over it. This is their hand on the page: whether the picture
// fills the screen, and how fast it plays. The video stays in the page's own player.
let app = null, film = null, isFilled = false;
const changes = new ResizeObserver(() => fill());

const areaOf = item => { const { width, height } = item.getBoundingClientRect(); return width * height; };
/** The largest video in what fills the screen. Some players keep theirs in a part that the page itself cannot look into. */
function filmIn(part) {
  const inside = part.openOrClosedShadowRoot ? [part, part.openOrClosedShadowRoot] : [part];
  const all = inside.flatMap(item => [...item.querySelectorAll('video')]).concat(part instanceof HTMLVideoElement ? part : []).filter(areaOf);
  if (all.length) return all.sort((a, b) => areaOf(b) - areaOf(a))[0];
  for (const item of inside.flatMap(item => [...item.querySelectorAll('*')])) if (item.openOrClosedShadowRoot) { const found = filmIn(item); if (found) return found; }
  return null;
}

/** Enlarges the picture around the middle of the screen until no bars are left. Returns whether there were any. */
function fill() {
  if (!film) return false;
  const put = (scale, move) => { for (const [name, value] of [['scale', scale], ['translate', move]]) if (value) film.style.setProperty(name, value, 'important'); else film.style.removeProperty(name); };
  put();
  const { left, top, width, height } = film.getBoundingClientRect(), { videoWidth, videoHeight } = film;
  if (!width || !height || !videoWidth || !videoHeight) return false;
  // Inside its own frame, the picture may have bars as well.
  const inner = /^(?:cover|fill)$/.test(getComputedStyle(film).objectFit) ? 1 : Math.min(width / videoWidth, height / videoHeight);
  const [across, down] = inner === 1 ? [width, height] : [videoWidth * inner, videoHeight * inner];
  const scale = Math.max(innerWidth / across, innerHeight / down);
  if (scale < 1.02) return false;
  if (isFilled) put(String(scale), `${innerWidth / 2 - left - width / 2}px ${innerHeight / 2 - top - height / 2}px`);
  return true;
}

const answer = () => app?.postMessage({ speed: film.playbackRate, isFilled, canFill: fill(), isWide: film.videoWidth > film.videoHeight });

function take(item) { film = item; changes.observe(item); fill(); }
function leave() { const wish = isFilled; isFilled = false; fill(); isFilled = wish; changes.disconnect(); film = null; }

/** Looks at what fills the screen now. Pages may take another video for the next episode, or for an advertisement. */
function follow() {
  const full = document.fullscreenElement;
  // A player from another website is a page of its own, and answers for itself.
  const found = full && !(full instanceof HTMLIFrameElement) && filmIn(full);
  if (!full && app) { leave(); isFilled = false; app.disconnect(); app = null; }
  if (!found || found === film) return;
  if (film) leave();
  take(found);
  if (!app) {
    app = browser.runtime.connectNative('screen');
    app.onMessage.addListener(receive);
    app.onDisconnect.addListener(() => { app = null; });
  }
  answer();
}

function receive({ isFilled: wish, speed }) {
  follow();
  if (!film) return;
  if (speed) film.defaultPlaybackRate = film.playbackRate = speed;
  if (wish !== undefined) { isFilled = wish; isFilled = fill() && wish; }
  answer();
}

document.addEventListener('fullscreenchange', () => { follow(); setTimeout(follow, 500); });
addEventListener('playing', follow, true);
// The window, or the picture inside the video, which has no size until it is loaded.
addEventListener('resize', () => { if (film) answer(); }, true);

/** Whether the video lies in [item]. */
const isAround = item => { for (let at = film; at; at = at.parentNode || at.host) if (at === item) return true; return false; };
/** A list or menu over the video that can be scrolled. */
function isInList(event) {
  for (let item = event.composedPath()[0]; item && !isAround(item); item = item.parentNode || item.host)
    if (item instanceof Element && item.scrollHeight > item.clientHeight + 1 && /auto|scroll/.test(getComputedStyle(item).overflowY)) return true;
  return false;
}
addEventListener('touchstart', event => { if (app && film && isInList(event)) app.postMessage({ isInList: true }); }, { capture: true, passive: true });
