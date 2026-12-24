// The app knows its tabs and the browser numbers them. This tells the app which number belongs to which tab.
const introduce = triesLeft => browser.runtime.sendMessage('tab').then(id => {
  const report = more => browser.runtime.sendNativeMessage('tab', { id, ...more }).catch(() => {});
  report();
  // Going back can show a page from memory, without loading its videos again.
  addEventListener('pageshow', event => {
    if (!event.persisted) return;
    report({ returned: location.href });
    browser.runtime.sendMessage({ returned: location.href }).catch(() => {});
  });
}).catch(() => { if (triesLeft > 0) setTimeout(introduce, 300, triesLeft - 1); });

introduce(10);
