// Looks for videos that the page names but has not started. It reads only the page itself, while the phone has nothing else to do.
/** Every address that was found so far, and when. */
const known = new Map();
function look(since = 0, triesLeft = 10) {
  const named = new Set(), versions = [], same = [], subtitles = new Map();
  const read = address => { try { const { protocol, href } = new URL(address, document.baseURI); return /^https?:$/.test(protocol) ? href : ''; } catch { return ''; } };
  const add = address => { const href = read(address); if (href && !hasPreviewName(href) && (known.get(href) ?? Infinity) >= since) { if (!known.has(href) || since) named.add(href); } };
  // The subtitles that the page's own player offers.
  for (const track of document.querySelectorAll('video track[src]')) {
    const url = read(track.getAttribute('src')), kind = (track.getAttribute('kind') || 'subtitles').toLowerCase();
    if (url && (kind === 'subtitles' || kind === 'captions') && !known.has('words ' + url)) subtitles.set(url, { url, language: track.getAttribute('srclang') || languageOf(url), label: track.getAttribute('label') || '' });
  }
  for (const video of document.querySelectorAll('video')) {
    // A clip that repeats without sound is decoration or a preview.
    if (video.loop && video.muted && !video.controls) continue;
    if (video.getAttribute('src')) add(video.getAttribute('src'));
    const files = [...video.querySelectorAll('source[src]')];
    files.forEach(file => add(file.getAttribute('src')));
    const label = file => ['label', 'title', 'res', 'size', 'data-res', 'data-height', 'data-quality', 'data-label'].map(name => heightOf(file.getAttribute(name))).find(Boolean) || heightOf(file.getAttribute('src'));
    // The sources of one video are the same film, as a stream and as files.
    if (files.length > 1) same.push(files.map(file => read(file.getAttribute('src'))).filter(Boolean).slice(0, 30));
    versions.push(toSet(files.map(file => ({ url: read(file.getAttribute('src')), height: label(file) })).filter(({ url }) => url)));
  }
  for (const item of document.querySelectorAll('meta[property^="og:video"], meta[itemprop="contentUrl"]')) if (/\.(?:m3u8|mpd|mp4|webm)(?:$|\?)/i.test(item.content)) add(item.content);
  for (const script of document.scripts) if (!script.src) {
    namedIn(script.textContent).forEach(add);
    for (const item of subtitlesIn(script.textContent)) { const url = read(item.url); if (url && !known.has('words ' + url) && !subtitles.has(url)) subtitles.set(url, { ...item, url }); }
    versionsIn(script.textContent).forEach(set => versions.push(set.map(({ url, height }) => ({ url: read(url), height }))));
  }
  // Beside a small copy that it plays, a page may link the original.
  const links = [...new Set([...document.querySelectorAll('a[href]')].slice(0, 5000).map(link => link.href).filter(href => /^https?:.*\.(?:mp4|webm|m4v|mkv|mov)(?:$|[?#])/i.test(href)))].slice(0, 100);
  const now = Date.now();
  named.forEach(address => { if (!known.has(address)) known.set(address, now); });
  const sets = versions.filter(Boolean);
  // What the page shows for its video: the picture of its largest player, or the one it gives for sharing.
  const player = [...document.querySelectorAll('video[poster]')].sort((a, b) => b.clientWidth * b.clientHeight - a.clientWidth * a.clientHeight)[0];
  const given = player?.getAttribute('poster') || document.querySelectorAll('meta[property="og:image"], meta[name="twitter:image"]')[0]?.content;
  // An empty address would be read as that of the page itself.
  const picture = given?.trim() ? read(given) : '';
  const poster = picture && !known.has('picture ' + picture) ? picture : '';
  // Asked for by "Look harder": a player that sits in a frame of its own can be opened by itself.
  const frames = typeof window === 'object' && window === window.top ? [...document.querySelectorAll('iframe[src]')].map(frame => ({
    url: read(frame.getAttribute('src')), width: frame.clientWidth, height: frame.clientHeight, full: frame.allowFullscreen || /fullscreen/.test(frame.getAttribute('allow') || '')
  })) : [];
  const found = embedOf(frames), embed = found && !known.has('player ' + found) ? found : '';
  if (!named.size && !sets.length && !links.length && !same.length && !subtitles.size && !poster && !embed) return;
  if (embed) known.set('player ' + embed, now);
  if (poster) known.set('picture ' + poster, now);
  subtitles.forEach((_, url) => known.set('words ' + url, now));
  // Streams have every quality and language, so they come first. After them comes the best of the files.
  const order = address => /\.(?:mp4|webm|mkv)(?:$|\?)/i.test(address) ? 10000 - heightOf(address) : 0;
  browser.runtime.sendMessage({ named: [...named].sort((a, b) => order(a) - order(b)), versions: sets, links, same, subtitles: [...subtitles.values()], poster, embed }).catch(() => {
    // Nobody was listening yet, as can happen right after the app opens. What did not arrive is told again.
    named.forEach(address => known.delete(address));
    subtitles.forEach((_, url) => known.delete('words ' + url));
    known.delete('picture ' + poster);
    known.delete('player ' + embed);
    if (triesLeft > 0) setTimeout(look, 300, since, triesLeft - 1);
  });
}
const whenIdle = since => requestIdleCallback(() => look(since), { timeout: 3000 });
whenIdle();
setTimeout(whenIdle, 3000);
// The page changed without loading anew.
browser.runtime.onMessage.addListener(message => { if (message?.lookSince) { whenIdle(message.lookSince); setTimeout(whenIdle, 2500, message.lookSince); } });
