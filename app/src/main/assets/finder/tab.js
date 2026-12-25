// The app knows its tabs and the browser numbers them. This tells the app which number belongs to which tab.
// Where the website's own picture is, for its tile on the start screen. The largest one that Android can draw, which SVG is not.
const picture = () => {
  const size = link => Math.max(0, ...[...link.sizes].map(parseFloat).filter(Number.isFinite)) || (/apple/i.test(link.rel) ? 180 : 16);
  const links = [...document.querySelectorAll('link[rel~="icon" i], link[rel^="apple-touch-icon" i]')]
    .filter(link => link.href.startsWith('https:') && !/svg/i.test(link.type) && !/\.svg($|[?#])/i.test(link.href));
  links.sort((a, b) => size(b) - size(a));
  return links[0]?.href ?? new URL('/favicon.ico', location.href).href;
};

const introduce = triesLeft => browser.runtime.sendMessage('tab').then(id => {
  const report = more => browser.runtime.sendNativeMessage('tab', { id, ...more }).catch(() => {});
  report();
  // Once the page is there, as some add their pictures late.
  const tellPicture = () => { if (location.protocol === 'https:') report({ page: location.href, icon: picture() }); };
  if (document.readyState === 'complete') tellPicture(); else addEventListener('load', tellPicture, { once: true });
  // Going back can show a page from memory, without loading its videos again.
  addEventListener('pageshow', event => {
    if (!event.persisted) return;
    report({ returned: location.href });
    browser.runtime.sendMessage({ returned: location.href }).catch(() => {});
  });
}).catch(() => { if (triesLeft > 0) setTimeout(introduce, 300, triesLeft - 1); });

introduce(10);
