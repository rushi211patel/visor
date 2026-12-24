// Runs the finder in the real browser engine: a Firefox of the same version as the app's GeckoView, without a window.
import { spawn } from 'node:child_process';
import { cpSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const pause = time => new Promise(done => setTimeout(done, time));

export class Firefox {
  /** Everything the finder told the app, in order. */
  reports = [];
  #waiting = new Map();
  #number = 0;

  /** [listen] is an address that takes the reports, because this browser has no app around it. */
  static async start(program, listen) {
    const self = new Firefox();
    self.folder = mkdtempSync(join(tmpdir(), 'visor-firefox-'));
    const profile = join(self.folder, 'profile'), addon = join(self.folder, 'finder');
    cpSync(fileURLToPath(new URL('../../app/src/main/assets/finder', import.meta.url)), addon, { recursive: true });
    const change = (name, edit) => writeFileSync(join(addon, name), edit(readFileSync(join(addon, name), 'utf8')));
    change('background.js', text => text.replace("browser.runtime.sendNativeMessage('finder', message)", `(globalThis.line = (globalThis.line || Promise.resolve()).then(() => fetch('${listen}', { method: 'POST', body: JSON.stringify(message) })))`));
    change('full.js', text => text.replace("browser.runtime.connectNative('screen')", `(app => { app({ event: 'screen', isOpen: true }); return { postMessage: message => app({ event: 'screen', ...message }), disconnect: () => app({ event: 'screen', isOpen: false }), onMessage: { addListener: listen => addEventListener('visor', ({ detail }) => listen(JSON.parse(detail))) }, onDisconnect: { addListener() {} } }; })(message => browser.runtime.sendMessage({ visor: message }))`));
    change('background.js', text => text + "\nbrowser.runtime.onMessage.addListener(message => { if (message?.visor) report(message.visor); });");
    change('manifest.json', text => text.replace(', "nativeMessagingFromContent", "geckoViewAddons"', ''));
    mkdirSync(profile);
    writeFileSync(join(profile, 'user.js'), ['media.autoplay.default", 0', 'app.update.enabled", false', 'browser.shell.checkDefaultBrowser", false', 'datareporting.policy.dataSubmissionEnabled", false', 'network.captive-portal-service.enabled", false', 'network.connectivity-service.enabled", false'].map(line => `user_pref("${line});`).join('\n'));
    self.process = spawn(program, ['--headless', '--no-remote', '--profile', profile, '--remote-debugging-port', '0'], { stdio: ['ignore', 'ignore', 'pipe'] });
    const address = await new Promise((done, fail) => {
      let text = '';
      self.process.stderr.on('data', data => { text += data; const found = /WebDriver BiDi listening on (ws:\S+)/.exec(text); if (found) done(found[1]); });
      setTimeout(() => fail(new Error('Firefox did not start: ' + text)), 40000).unref();
    });
    self.socket = new WebSocket(address + '/session');
    await new Promise((done, fail) => { self.socket.onopen = done; self.socket.onerror = () => fail(new Error('No connection to Firefox')); });
    self.socket.onmessage = ({ data }) => {
      const answer = JSON.parse(data), waiting = self.#waiting.get(answer.id);
      if (!waiting) return;
      self.#waiting.delete(answer.id);
      if (answer.type === 'error') waiting.fail(new Error(`${answer.error}: ${answer.message}`)); else waiting.done(answer.result);
    };
    const { capabilities } = await self.call('session.new', { capabilities: {} });
    self.version = capabilities.browserVersion;
    await self.call('webExtension.install', { extensionData: { type: 'path', path: addon } });
    // Unlike the first tab, a new one is in front, and only there may a page fill the screen.
    self.tab = (await self.call('browsingContext.create', { type: 'tab', background: false })).context;
    return self;
  }

  call(method, params) {
    const id = ++this.#number;
    return new Promise((done, fail) => { this.#waiting.set(id, { done, fail }); this.socket.send(JSON.stringify({ id, method, params })); });
  }

  async open(url) {
    const from = this.reports.length;
    await this.call('browsingContext.navigate', { context: this.tab, url, wait: 'interactive' });
    // The page before may still have had something to say.
    return this.reports.indexOf(await this.waitFor('the page', from, report => report.event === 'page' && report.url === url));
  }

  /** Runs [script] in the page as if a finger had started it. */
  async run(script) {
    const { result, exceptionDetails } = await this.call('script.evaluate', { expression: script, target: { context: this.tab }, awaitPromise: true, userActivation: true });
    if (exceptionDetails) throw new Error(exceptionDetails.text);
    return result.value;
  }

  /** Clicks the way a person does, because some things only a person may start. */
  async click(x, y, context = this.tab) {
    const move = { type: 'pointerMove', x, y }, press = ['pointerDown', 'pointerUp'].map(type => ({ type, button: 0 }));
    await this.call('input.performActions', { context, actions: [{ type: 'pointer', id: 'finger', actions: [move, ...press] }] });
  }

  /** Waits for a report since number [from] that [fits]. */
  async waitFor(what, from, fits, seconds = 10) {
    for (const end = Date.now() + seconds * 1000; Date.now() < end; await pause(40)) {
      const found = this.reports.slice(from).find(fits);
      if (found) return found;
    }
    throw new Error(`Not within ${seconds} s: ${what}. Reports: ${JSON.stringify(this.reports.slice(from).map(({ event, kind, url, isPreview }) => ({ event, kind, url, isPreview })))}`);
  }

  async stop() {
    await Promise.race([this.call('browser.close', {}).catch(() => {}), pause(5000)]);
    this.socket.close();
    await Promise.race([new Promise(done => this.process.once('exit', done)), pause(4000)]);
    await pause(500);
    try { rmSync(this.folder, { recursive: true, force: true, maxRetries: 5, retryDelay: 300 }); } catch { /* Windows may hold a file for a moment longer. It is in the folder for temporary files. */ }
  }
}

export { pause };
