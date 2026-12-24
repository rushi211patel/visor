// Watches what pages load and reports videos to the app. Nothing leaves the phone.
const everything = { urls: ['<all_urls>'] };
const sent = new Map();
/** Which tab has a website open. Some websites fetch their videos in the background, where a request names no tab. */
const homes = new Map();
/** How many videos the page of each tab has shown so far. */
const shown = new Map();
const report = message => browser.runtime.sendNativeMessage('finder', message).catch(() => {});
const header = (headers, name) => (headers || []).find(item => item.name.toLowerCase() === name)?.value || '';
const home = (url, isPrivate) => { try { return `${isPrivate} ${new URL(url).origin}`; } catch { return ''; } };
const keepShort = (map, length) => { if (map.size > length) map.delete(map.keys().next().value); };
const show = video => { shown.set(video.tab, (shown.get(video.tab) || 0) + 1); report(video); };

browser.webRequest.onSendHeaders.addListener(({ requestId, requestHeaders }) => {
  sent.set(requestId, {
    referer: header(requestHeaders, 'referer'), origin: header(requestHeaders, 'origin'),
    cookie: header(requestHeaders, 'cookie'), agent: header(requestHeaders, 'user-agent')
  });
  keepShort(sent, 400);
}, everything, ['requestHeaders']);

browser.webRequest.onHeadersReceived.addListener(details => {
  const { requestId, url, statusCode, type: request, incognito } = details;
  const tab = details.tabId >= 0 ? details.tabId : homes.get(home(details.originUrl, incognito)) ?? -1;
  if (tab < 0 || statusCode < 200 || statusCode >= 300) return;
  const type = header(details.responseHeaders, 'content-type');
  let kind = kindOf(url, type, request);
  if (request === 'main_frame' || request === 'sub_frame') { homes.set(home(url, incognito), tab); keepShort(homes, 200); }
  // A new page starts a new list. An address that is itself a video belongs to the new list.
  if (request === 'main_frame') { shown.set(tab, 0); report({ event: 'page', tab, url }); }
  const isKnown = !!kind;
  if (!isKnown && !mayBePlaylist(url, type, request)) return;
  const range = Number(/\/(\d+)$/.exec(header(details.responseHeaders, 'content-range'))?.[1]);
  const size = range || (statusCode === 200 && Number(header(details.responseHeaders, 'content-length'))) || 0;
  const video = { event: 'video', tab, url, kind, type: type.split(';')[0].trim(), size, referer: details.documentUrl || '', agent: navigator.userAgent, ...sent.get(requestId) };
  if (kind === 'file') return void show(video);
  // Read the playlist as it passes, which avoids asking the site for it a second time.
  const copy = browser.webRequest.filterResponseData(requestId), decoder = new TextDecoder();
  let text = '';
  copy.ondata = ({ data }) => {
    copy.write(data);
    kind ||= kindOfText(new TextDecoder().decode(data.slice(0, 600)));
    // Not a playlist after all. From here on it passes without a stop.
    if (!kind) return copy.disconnect();
    if (text.length < 5e6) text += decoder.decode(data, { stream: true });
  };
  copy.onstop = () => { copy.close(); const found = kind && readPlaylist(kind, text, url); if (found) show({ ...video, kind, ...found }); };
  copy.onerror = () => { if (isKnown) show(video); };
}, everything, ['blocking', 'responseHeaders']);

for (const event of ['onCompleted', 'onErrorOccurred']) browser.webRequest[event].addListener(({ requestId }) => sent.delete(requestId), everything);

// Videos that a page names but has not started yet

const asking = new Map();
browser.webRequest.onBeforeSendHeaders.addListener(({ url, originUrl, requestHeaders }) => {
  const page = originUrl?.startsWith(browser.runtime.getURL('')) && asking.get(url);
  if (!page) return;
  // The same question the page itself would ask, without cookies, and without a word about this add-on.
  const kept = requestHeaders.filter(item => !/^(?:referer|origin|cookie)$/i.test(item.name));
  return { requestHeaders: [...kept, { name: 'Referer', value: page }] };
}, { urls: ['<all_urls>'], tabId: -1 }, ['blocking', 'requestHeaders']);

async function check(tab, page, address) {
  const stop = new AbortController(), timer = setTimeout(() => stop.abort(), 8000);
  asking.set(address, page);
  try {
    const answer = await fetch(address, { credentials: 'omit', cache: 'no-store', signal: stop.signal, headers: /\.(?:m3u8|mpd)(?:$|\?)/i.test(address) ? {} : { Range: 'bytes=0-1' } });
    const type = answer.headers.get('content-type') || '', kind = answer.ok && kindOf(answer.url, type);
    if (!kind || shown.get(tab)) return;
    const video = { event: 'video', tab, url: answer.url, kind, type: type.split(';')[0].trim(), referer: page, agent: navigator.userAgent };
    const size = Number(/\/(\d+)$/.exec(answer.headers.get('content-range'))?.[1]) || answer.status === 200 && Number(answer.headers.get('content-length')) || 0;
    if (kind === 'file') return void show({ ...video, size });
    const found = readPlaylist(kind, await answer.text(), answer.url);
    if (found) show({ ...video, ...found });
  } catch { /* It does not answer, so there is nothing to offer. */ } finally { clearTimeout(timer); stop.abort(); asking.delete(address); }
}

browser.runtime.onMessage.addListener((message, sender) => {
  const tab = sender.tab?.id ?? -1;
  if (message === 'tab') return Promise.resolve(tab);
  if (tab < 0 || !Array.isArray(message?.named) || shown.get(tab)) return;
  // One after the other, and only until the first that plays.
  (async () => { for (const address of message.named.slice(0, 6)) if (!shown.get(tab)) await check(tab, sender.url, address); })();
});
