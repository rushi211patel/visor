// Watches what pages load and reports videos to the app. Nothing leaves the phone.
const everything = { urls: ['<all_urls>'] };
const sent = new Map();
const report = message => browser.runtime.sendNativeMessage('finder', message).catch(() => {});
const header = (headers, name) => (headers || []).find(item => item.name.toLowerCase() === name)?.value || '';

browser.runtime.onMessage.addListener((message, sender) => message === 'tab' ? Promise.resolve(sender.tab?.id ?? -1) : undefined);

browser.webRequest.onSendHeaders.addListener(({ requestId, requestHeaders }) => {
  sent.set(requestId, {
    referer: header(requestHeaders, 'referer'), origin: header(requestHeaders, 'origin'),
    cookie: header(requestHeaders, 'cookie'), agent: header(requestHeaders, 'user-agent')
  });
  if (sent.size > 400) sent.delete(sent.keys().next().value);
}, everything, ['requestHeaders']);

browser.webRequest.onHeadersReceived.addListener(details => {
  const { requestId, url, statusCode, type: request, tabId: tab } = details;
  if (tab < 0 || statusCode < 200 || statusCode >= 300) return;
  const type = header(details.responseHeaders, 'content-type'), kind = kindOf(url, type);
  // A new page starts a new list. An address that is itself a video belongs to the new list.
  if (request === 'main_frame') report({ event: 'page', tab, url });
  if (!kind) return;
  const range = Number(/\/(\d+)$/.exec(header(details.responseHeaders, 'content-range'))?.[1]);
  const size = range || (statusCode === 200 && Number(header(details.responseHeaders, 'content-length'))) || 0;
  const video = { event: 'video', tab, url, kind, type: type.split(';')[0].trim(), size, referer: details.documentUrl || '', agent: navigator.userAgent, ...sent.get(requestId) };
  if (kind === 'file') return void report(video);
  // Read the playlist as it passes, which avoids asking the site for it a second time.
  const copy = browser.webRequest.filterResponseData(requestId), decoder = new TextDecoder();
  let text = '';
  copy.ondata = ({ data }) => { copy.write(data); if (text.length < 5e6) text += decoder.decode(data, { stream: true }); };
  copy.onstop = () => { copy.close(); const found = readPlaylist(kind, text, url); if (found) report({ ...video, ...found }); };
  copy.onerror = () => report(video);
}, everything, ['blocking', 'responseHeaders']);

for (const event of ['onCompleted', 'onErrorOccurred']) browser.webRequest[event].addListener(({ requestId }) => sent.delete(requestId), everything);
