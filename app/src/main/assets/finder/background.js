// Watches what pages load and reports videos to the app. Nothing leaves the phone.
const everything = { urls: ['<all_urls>'] };
const sent = new Map();
/** Which tab has a website open. Some websites fetch their videos in the background, where a request names no tab. */
const homes = new Map();
/** What the page of each tab has shown so far: its videos, the qualities that it named, and where its frames are. */
const pages = new Map();
const report = message => browser.runtime.sendNativeMessage('finder', message).catch(() => {});
const header = (headers, name) => (headers || []).find(item => item.name.toLowerCase() === name)?.value || '';
const originOf = url => { try { return new URL(url).origin; } catch { return ''; } };
const home = (url, isPrivate) => `${isPrivate} ${originOf(url)}`;
const keepShort = (map, length) => { if (map.size > length) map.delete(map.keys().next().value); };
const newPage = url => ({ url, first: url, videos: [], sets: [], links: new Set(), same: new Set(), looked: new Set(), parents: new Map(), sessions: new Set(), move: 0, opened: 0, old: null });
const pageOf = tab => { if (!pages.has(tab)) pages.set(tab, newPage('')); return pages.get(tab); };
const withoutPart = url => (url || '').split('#')[0];
/** The page before lives on for a moment after the next one has answered, and still asks for things. */
function isOld(tab, frame, address) {
  const { old, url } = pageOf(tab);
  return !!old && (frame ? old.frames.has(frame) : old.urls.has(withoutPart(address)) && withoutPart(address) !== withoutPart(url));
}
const hasVideo = tab => pageOf(tab).videos.length > 0;

/** The frame a video is in, and the ones around it. */
function framesFrom(tab, frame) {
  const { parents } = pageOf(tab), list = [];
  for (let at = frame; at >= 0 && list.length < 20; at = parents.get(at) ?? -1) list.push(at);
  return list;
}

function show(video) {
  if (video.kind === 'file' && isTooSmall(video.size)) return;
  // Named like a preview and as small as one. How long it is says more, once the page plays it.
  const message = { event: 'video', at: Date.now(), ...video, isPreview: video.kind === 'file' && video.size < 12e6 && hasPreviewName(video.asked || video.url) };
  if (!message.isPreview) {
    const page = pageOf(video.tab);
    page.videos = [...page.videos.filter(({ url }) => url !== video.url), message].slice(-60);
  }
  report(message);
  if (video.kind === 'file') findVersions(message);
}

browser.webRequest.onSendHeaders.addListener(({ requestId, url, requestHeaders, timeStamp }) => {
  const first = sent.get(requestId);
  const question = {
    referer: header(requestHeaders, 'referer'), origin: header(requestHeaders, 'origin'),
    cookie: header(requestHeaders, 'cookie'), agent: header(requestHeaders, 'user-agent'), authorization: header(requestHeaders, 'authorization')
  };
  // A redirect keeps its number. The address before it often outlives the one that it leads to.
  sent.set(requestId, first ? { ...question, asked: first.asked, askedCookie: first.askedCookie, time: first.time } : { ...question, asked: url, askedCookie: question.cookie, time: timeStamp });
  keepShort(sent, 400);
}, everything, ['requestHeaders']);

browser.webRequest.onHeadersReceived.addListener(details => {
  const { requestId, url, statusCode, type: request, incognito, frameId, parentFrameId } = details;
  const tab = details.tabId >= 0 ? details.tabId : homes.get(home(details.originUrl, incognito)) ?? -1;
  if (tab < 0 || statusCode < 200 || statusCode >= 300) return;
  const type = header(details.responseHeaders, 'content-type');
  const range = /(?:bytes )?(\d+)-\d+\/(\d+|\*)$/.exec(header(details.responseHeaders, 'content-range'));
  const size = Number(range?.[2]) || (statusCode === 200 && Number(header(details.responseHeaders, 'content-length'))) || 0;
  let kind = kindOf(url, type, request, size);
  if (request === 'main_frame' || request === 'sub_frame') { homes.set(home(url, incognito), tab); keepShort(homes, 200); }
  // A new page starts a new list. An address that is itself a video belongs to the new list.
  if (request === 'main_frame') {
    const last = pages.get(tab);
    pages.set(tab, { ...newPage(url), opened: details.timeStamp, old: last && { urls: new Set([last.first, last.url].map(withoutPart)), frames: new Set(last.parents.keys()) } });
    report({ event: 'page', tab, url });
  }
  if (request === 'sub_frame') openFrame(tab, frameId, parentFrameId);
  // Without a note of what was sent, the address of the page stands in for it. A page that wants to stay unnamed stays that way.
  const { asked = url, askedCookie = '', time = Infinity, ...question } = sent.get(requestId) || { referer: refererFor(details.documentUrl || '', url), agent: navigator.userAgent };
  // A slow answer to the page before. It has nothing to do with this one.
  if (request !== 'main_frame' && (time < pageOf(tab).opened || details.tabId >= 0 && isOld(tab, frameId, details.documentUrl))) return;
  // The contents come later than this answer. By then, another page may be open.
  const page = pageOf(tab), isHere = () => pages.get(tab) === page;
  const frames = details.tabId >= 0 ? framesFrom(tab, frameId) : [0];
  if (request !== 'main_frame' && request !== 'sub_frame' && hasSubtitleName(url)) return readSubtitles(tab, frames, requestId, url, question, isHere);
  if (/^(?:xmlhttprequest|media|other)$/.test(request)) shareSession(tab, url, size, question);
  const isKnown = !!kind;
  const isSettings = !isKnown && request === 'xmlhttprequest' && /^application\/(?:[\w.-]+\+)?json/i.test(type) && size < 6e5;
  if (!isKnown && !isSettings && !mayBePlaylist(url, type, request)) return;
  // A large .ts file on a page with a stream belongs to that stream.
  if (kind === 'file' && tsFile.test(url) && page.videos.some(video => video.kind !== 'file')) return;
  const video = { event: 'video', tab, frames, url, kind, type: type.split(';')[0].trim(), size, ...question, isPrivate: incognito };
  if (asked !== url) Object.assign(video, { asked, askedCookie });
  if (kind === 'file' && (request !== 'xmlhttprequest' || isTooSmall(size) || Number(range?.[1]) > 0)) {
    // From the middle of a file, a script only reads more of what it began.
    if (!(Number(range?.[1]) > 0 && request === 'xmlhttprequest')) show(video);
    return;
  }
  // Read it as it passes, which avoids asking the site for it a second time.
  const copy = browser.webRequest.filterResponseData(requestId), decoder = new TextDecoder();
  let text = '';
  copy.ondata = ({ data }) => {
    copy.write(data);
    if (kind === 'file') {
      copy.disconnect();
      const { isPiece, isSilent, isSound } = readStart(new Uint8Array(data));
      if (!isPiece && isHere()) show({ ...video, isSilent, ...(isSound && { type: 'audio/mp4' }) });
      return;
    }
    if (!isSettings) kind ||= kindOfText(new TextDecoder().decode(data.slice(0, 600)));
    // Not a playlist after all. From here on it passes without a stop.
    if (!kind && !isSettings || isSettings && text.length > 6e5) return copy.disconnect();
    if (text.length < 5e6) text += decoder.decode(data, { stream: true });
  };
  copy.onstop = () => {
    copy.close();
    if (!isHere()) return;
    // The settings of a player name every quality, also the ones that the page does not play.
    if (isSettings) keepSubtitles(tab, frames, subtitlesIn(text).map(item => ({ ...item, url: new URL(item.url, details.documentUrl || url).href })));
    if (isSettings) return keepSets(tab, versionsIn(text).map(set => set.map(item => ({ ...item, url: new URL(item.url, details.documentUrl || url).href }))));
    const found = kind && kind !== 'file' && readPlaylist(kind, text, url);
    if (found) show({ ...video, kind, ...found });
  };
  copy.onerror = () => { if (isKnown && isHere()) show(video); };
}, everything, ['blocking', 'responseHeaders']);

for (const event of ['onCompleted', 'onErrorOccurred']) browser.webRequest[event].addListener(({ requestId }) => sent.delete(requestId), everything);
browser.tabs.onRemoved.addListener(tab => pages.delete(tab));

/** Words for a whole film that the page has loaded. Its contents say whether it is that, and not a few lines of a stream. */
function readSubtitles(tab, frames, requestId, url, { cookie = '', authorization = '', referer = '' }, isHere) {
  shareSession(tab, url, 16, { cookie, authorization });
  const copy = browser.webRequest.filterResponseData(requestId), decoder = new TextDecoder();
  let text = '';
  copy.ondata = ({ data }) => {
    copy.write(data);
    if (text.length < 2e6) text += decoder.decode(data, { stream: true });
  };
  copy.onstop = () => {
    copy.close();
    if (isHere() && isSubtitleText(text)) keepSubtitles(tab, frames, [{ url, language: languageOf(url), label: '', referer }]);
  };
}

function keepSubtitles(tab, frames, list) {
  if (list.length) report({ event: 'subtitles', tab, frames, list, at: Date.now() });
}

/** Another player in the same place, for example after choosing the next episode. What was in there before is gone. */
function openFrame(tab, frame, parent) {
  const page = pageOf(tab);
  page.parents.set(frame, parent);
  if (page.videos.some(video => video.frames.includes(frame))) {
    page.videos = page.videos.filter(video => !video.frames.includes(frame));
    report({ event: 'frame', tab, frame });
  }
}

/** Pieces and keys may lie on another website, with a sign-in of its own. The app sends it there and nowhere else. */
function shareSession(tab, url, size, { cookie = '', authorization = '' }) {
  const { sessions } = pageOf(tab), origin = originOf(url);
  if (!cookie && !authorization || sessions.has(origin) || !segment.test(url) && size !== 16) return;
  sessions.add(origin);
  report({ event: 'session', tab, origin, cookie, authorization });
}

// Pages that change without loading anew

/** What the page showed before counts only as long as people still see it. */
function moved({ tabId: tab, frameId, url }) {
  const page = pageOf(tab);
  if (frameId || page.url === url) return;
  page.url = url;
  const at = page.move = Date.now();
  for (const wait of [350, 1500, 4000]) setTimeout(settle, wait, tab, url, at, wait);
}

async function settle(tab, url, at, wait) {
  if (pages.get(tab)?.move !== at) return;
  const frames = await browser.webNavigation.getAllFrames({ tabId: tab }).catch(() => []);
  const answers = await Promise.all((frames || []).map(({ frameId }) => browser.tabs.sendMessage(tab, { playsSince: at }, { frameId }).catch(() => false)));
  const page = pages.get(tab);
  if (page?.move !== at) return;
  if (answers.includes(true)) { if (wait === 350) report({ event: 'page', tab, url, isSame: true }); return; }
  page.move = 0;
  // A page may ask for the next video a moment before it changes its address.
  const since = at - 500;
  page.videos = page.videos.filter(video => video.at >= since);
  report({ event: 'page', tab, url, since });
  browser.tabs.sendMessage(tab, { lookSince: since }).catch(() => {});
}

browser.webNavigation.onHistoryStateUpdated.addListener(moved);
// Only "#/film/5" is another page. "#comments" is a place on this one.
browser.webNavigation.onReferenceFragmentUpdated.addListener(change => { if (/#!?\//.test(change.url)) moved(change); });

// Videos that a page names but has not started yet

const asking = new Map(), turns = new Map();
browser.webRequest.onBeforeSendHeaders.addListener(({ url, originUrl, requestHeaders }) => {
  const question = originUrl?.startsWith(browser.runtime.getURL('')) && asking.get(url);
  if (!question) return;
  // The same question the page itself would ask, and without a word about this add-on.
  const kept = requestHeaders.filter(item => !/^(?:referer|origin|cookie)$/i.test(item.name));
  for (const [name, value] of Object.entries(question)) if (value) kept.push({ name, value });
  return { requestHeaders: kept };
}, { urls: ['<all_urls>'], tabId: -1 }, ['blocking', 'requestHeaders']);

/**
 * One question at a time about an address. What goes along with it is found by the address,
 * so a second one at the same moment would take the sign-in of the first, which may be of another tab.
 */
function ask(address, question, from = 0) {
  const turn = Promise.resolve(turns.get(address)).then(() => askNow(address, question, from));
  turns.set(address, turn);
  turn.then(() => turns.get(address) === turn && turns.delete(address));
  return turn;
}

/** The first [most] bytes of an answer. However little was asked for, a website may send any amount. */
async function startOf(answer, most) {
  const reader = answer.body?.getReader(), parts = [];
  let length = 0;
  while (reader && length < most) {
    const { done, value } = await reader.read();
    if (done) break;
    parts.push(value.subarray(0, most - length));
    length += parts.at(-1).length;
  }
  const bytes = new Uint8Array(length);
  parts.reduce((at, part) => { bytes.set(part, at); return at + part.length; }, 0);
  return bytes;
}

/** Asks for 64 kB of a file, which say how high its picture is, or for a playlist. Null when it is no video, and undefined when no answer came. */
async function askNow(address, question, from) {
  const stop = new AbortController(), timer = setTimeout(() => stop.abort(), 15000);
  asking.set(address, question);
  try {
    const answer = await fetch(address, { credentials: 'omit', cache: 'no-store', signal: stop.signal, headers: /\.(?:m3u8|mpd)(?:$|\?)/i.test(address) ? {} : { Range: `bytes=${from}-${from + 65535}` } });
    const type = answer.headers.get('content-type') || '';
    const size = Number(/\/(\d+)$/.exec(answer.headers.get('content-range'))?.[1]) || answer.status === 200 && Number(answer.headers.get('content-length')) || 0;
    const kind = answer.ok && kindOf(answer.url, type, '', size);
    if (!kind) return null;
    const found = kind !== 'file' ? readPlaylist(kind, new TextDecoder().decode(await startOf(answer, 5e6)), answer.url)
      : answer.status === 206 ? readIndex(await startOf(answer, 65536)) : { height: 0, next: 0 };
    return found && { url: answer.url, kind, type: type.split(';')[0].trim(), size, ...found };
  } catch { return undefined; } finally { clearTimeout(timer); stop.abort(); asking.delete(address); }
}

async function check(tab, frame, address, from, isPrivate) {
  const page = pageOf(tab), referer = refererFor(from, address);
  let found = await ask(address, { Referer: referer });
  // A connection can drop for a moment, and nothing else would ever ask again.
  if (found === undefined && pages.get(tab) === page) {
    await new Promise(done => setTimeout(done, 2000));
    if (pages.get(tab) === page && !hasVideo(tab)) found = await ask(address, { Referer: referer });
  }
  if (!found || pages.get(tab) !== page || hasVideo(tab)) return;
  const { height, next, ...video } = found;
  // Its picture has been asked for, and needs no second look.
  page.looked.add(found.url);
  show({ tab, frames: framesFrom(tab, frame), ...video, ...(height ? { heights: [height] } : {}), ...(found.url === address ? {} : { asked: address }), referer, agent: navigator.userAgent, isPrivate });
  const later = next && await pictureOf(found, address, { Referer: referer });
  if (later && pages.get(tab) === page) report({ event: 'about', tab, frame, url: found.url, duration: 0, height: later, isPreview: hasPreviewName(address) });
}

/** How high the picture of a file is. An index at the end of the file takes a second question, to where the first one led. */
async function pictureOf({ url, height, next, size }, asked, { Referer, ...own }) {
  if (height || !next || next >= size) return height || 0;
  const question = originOf(url) === originOf(asked) ? { Referer, ...own } : { Referer: refererFor(Referer, url) };
  return (await ask(url, question, next))?.height || 0;
}

/** How high the picture of a film is that the page plays as it is, so that its quality can be named also before its player says. */
async function measure({ tab, url, type = '', referer, cookie, authorization, heights }) {
  const page = pageOf(tab);
  if (heights || type.startsWith('audio/') || page.looked.has(url)) return;
  page.looked.add(url);
  const question = { Referer: referer, Cookie: cookie, Authorization: authorization };
  const found = await ask(url, question);
  const height = found?.kind === 'file' && await pictureOf(found, url, question);
  if (height && pages.get(tab) === page) report({ event: 'about', tab, url, duration: 0, height, isPreview: hasPreviewName(url) });
}

function keepSets(tab, sets) {
  const page = pageOf(tab), isKnown = set => page.sets.some(other => other.map(item => item.url).join() === set.map(item => item.url).join());
  const fresh = sets.filter(set => !isKnown(set));
  if (!fresh.length) return;
  page.sets = [...fresh, ...page.sets].slice(0, 60);
  // The page may name its qualities only after it started the video.
  page.videos.filter(video => video.kind === 'file').forEach(findVersions);
}

/** Pages often play a middle quality and name better ones beside it. Only for a video that the page really has does this ask how large they are. */
async function findVersions(video) {
  const { tab, url, asked, size, type, referer, cookie, authorization } = video;
  const page = pageOf(tab), isIt = item => item.url === url || item.url === asked;
  const set = (page.sets.find(list => list.some(isIt)) || [{ url, height: 0 }]).slice(0, 8);
  const originals = [...page.links].filter(link => !set.some(item => item.url === link) && (isOriginalOf(link, url) || isOriginalOf(link, asked || ''))).slice(0, 3);
  const all = [...set, ...originals.map(link => ({ url: link, height: 0 }))], key = all.map(item => item.url).join(' ');
  if (all.length < 2) return measure(video);
  if (page.looked.has(key)) return;
  page.looked.add(key);
  // Until the answer is here, the app says that something better may still come.
  report({ event: 'looking', tab, url });
  const versions = await Promise.all(all.map(async item => {
    // A sign-in goes only to the website that it came from.
    const own = originOf(item.url) === originOf(url) ? { Cookie: cookie, Authorization: authorization } : {};
    const question = { Referer: referer && (originOf(item.url) === originOf(url) ? referer : refererFor(referer, item.url)), ...own };
    if (isIt(item) && item.height) return { ...item, size, type };
    const found = await ask(item.url, question);
    if (found?.kind !== 'file' || isTooSmall(found.size)) return null;
    return { url: item.url, height: item.height || await pictureOf(found, item.url, question), size: found.size, type: found.type };
  }));
  // Of two with the same height, the larger file has the better picture.
  const known = versions.filter(item => item?.height).sort((a, b) => b.height - a.height || b.size - a.size);
  const list = known.filter((item, index) => known.findIndex(({ height }) => height === item.height) === index);
  if (pages.get(tab) !== page) return;
  if (list.length > 1 || list.length && !isIt(list[0])) report({ event: 'versions', tab, url, versions: list });
  report({ event: 'looked', tab, url });
}

browser.runtime.onMessage.addListener((message, sender) => {
  const tab = sender.tab?.id ?? -1, frame = sender.frameId || 0;
  if (message === 'tab') return Promise.resolve(tab);
  if (tab < 0 || !message) return;
  if (message.returned) pages.set(tab, newPage(message.returned)); else if (isOld(tab, frame, sender.url)) return;
  if (message.locked) report({ event: 'locked', tab, frame });
  if (message.element) follow(tab, frame, message.element);
  if (message.watching) report({ event: 'watching', tab, url: message.watching.src, duration: Math.round(message.watching.duration * 1000), position: Math.round(message.watching.at * 1000) });
  if (Array.isArray(message.named)) {
    const page = pageOf(tab), links = (message.links || []).filter(link => !page.links.has(link));
    links.forEach(link => page.links.add(link));
    for (const urls of message.same || []) if (!page.same.has(urls.join())) { page.same.add(urls.join()); report({ event: 'same', tab, urls }); }
    keepSets(tab, message.versions || []);
    keepSubtitles(tab, framesFrom(tab, frame), message.subtitles || []);
    if (message.poster) report({ event: 'poster', tab, frames: framesFrom(tab, frame), url: message.poster });
    if (message.embed && frame === 0) report({ event: 'player', tab, url: message.embed });
    if (links.length) page.videos.filter(video => video.kind === 'file').forEach(findVersions);
    // One after the other, and only until the first that plays.
    (async () => { for (const address of message.named.slice(0, 6)) if (!hasVideo(tab)) await check(tab, frame, address, sender.url, !!sender.tab.incognito); })();
  }
});

/** What the page's own player knows about a video. */
function follow(tab, frame, element) {
  const page = pageOf(tab), isMade = !/^https?:/.test(element.src);
  report({ event: 'about', tab, frame, url: isMade ? '' : element.src, duration: Math.round(element.duration * 1000), height: Math.min(element.width || element.height, element.height), isTall: element.width > 0 && element.width <= element.height, isPreview: isPreview(element) });
  // A script feeds this player, and nothing that it loaded looked like a video.
  if (isMade && !isPreview(element)) setTimeout(() => { if (pages.get(tab) === page && !hasVideo(tab)) report({ event: 'unknown', tab }); }, 5000);
}
