// Looks for videos that the page names but has not started. It reads only the page itself, while the phone has nothing else to do.
const known = new Set();
function look() {
  const named = new Set();
  const add = address => { try { const { protocol, href } = new URL(address, document.baseURI); if (/^https?:$/.test(protocol) && !known.has(href)) named.add(href); } catch { /* Not an address. */ } };
  for (const item of document.querySelectorAll('video[src], video source[src]')) add(item.getAttribute('src'));
  for (const item of document.querySelectorAll('meta[property^="og:video"], meta[itemprop="contentUrl"]')) if (/\.(?:m3u8|mpd|mp4|webm)(?:$|\?)/i.test(item.content)) add(item.content);
  for (const script of document.scripts) if (!script.src) namedIn(script.textContent).forEach(add);
  if (!named.size) return;
  named.forEach(address => known.add(address));
  // Streams have every quality and language, so they come first.
  browser.runtime.sendMessage({ named: [...named].sort((a, b) => /\.mp4/i.test(a) - /\.mp4/i.test(b)) }).catch(() => {});
}
const whenIdle = () => requestIdleCallback(look, { timeout: 3000 });
whenIdle();
setTimeout(whenIdle, 3000);
