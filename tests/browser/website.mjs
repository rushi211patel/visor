// A small website that hands over its videos in the ways that real ones do. The films are test pictures from tests/media.
import { createServer } from 'node:http';
import { readFileSync } from 'node:fs';

const media = name => readFileSync(new URL('../media/' + name, import.meta.url));
/** A film that is as large as a real one. What is added is empty, and players skip it. */
function large(name) {
  const film = media(name), empty = Buffer.alloc(300_000);
  if (name.endsWith('.webm')) { empty[0] = 0xec; empty[1] = 0x08; empty.writeUIntBE(empty.length - 9, 3, 6); empty[1] = 0x01; empty[2] = 0; } else { empty.writeUInt32BE(empty.length, 0); empty.write('free', 4); }
  return Buffer.concat([film, empty]);
}
const types = { m3u8: 'application/vnd.apple.mpegurl', mpd: 'application/dash+xml', ts: 'video/mp2t', m4s: 'video/iso.segment', mp4: 'video/mp4', webm: 'video/webm', key: 'application/octet-stream' };

/** Plays a DASH stream the way players do: a script fetches the pieces and hands them to the browser. */
const player = (list = "['0', '2']", name = "(id, part) => part ? `/media/dash-${id}-${part}.m4s` : `/media/dash-${id}-init.mp4`") => `
  const name = ${name};
  async function play(video) {
    const source = new MediaSource();
    video.src = URL.createObjectURL(source);
    await new Promise(done => source.onsourceopen = done);
    source.duration = 8;
    for (const [index, id] of ${list}.entries()) {
      const buffer = source.addSourceBuffer(index ? 'audio/mp4; codecs="mp4a.40.2"' : 'video/mp4; codecs="avc1.640028"');
      for (const part of [0, 1, 2]) { const data = await (await fetch(name(id, part))).arrayBuffer(); await new Promise(done => { buffer.onupdateend = done; buffer.appendBuffer(data); }); }
    }
    await video.play();
  }`;

const pages = {
  '/html5': () => `<video src="/film/film-1080.mp4" controls preload=auto></video>`,
  // A player that is sealed off from the page, as many websites build theirs. What happens in there is not heard outside.
  '/sealed': () => `<div id=box></div><script>const part = box.attachShadow({ mode: 'closed' }); part.innerHTML = '<button style="position:fixed;left:0;top:0;width:200px;height:100px">Play</button><video src=/film/film-720.mp4 preload=auto style="margin-top:120px;width:300px"></video>'; part.querySelector('button').onclick = () => part.querySelector('video').play();</script>`,
  '/webm': () => `<video src="/film/film.webm" controls preload=auto></video>`,
  '/tap': () => `<button onclick="document.body.innerHTML = '<video src=/film/film-720.mp4 autoplay controls></video>'">Play</button>`,
  '/hls': () => `<button onclick="start()">Play</button><script>const get = name => fetch('/media/' + name).then(answer => answer.arrayBuffer());
    async function start() { await get('hls.m3u8'); await get('hls-1080.m3u8'); await get('hls-1080-0.ts'); await get('hls-eng.m3u8'); await get('hls-eng-0.ts'); document.title = 'done'; }</script>`,
  '/dash': () => `<video id=v muted controls></video><script>${player()} fetch('/media/dash.mpd').then(() => play(v));</script>`,
  '/hidden': () => `<script>fetch('/load.php?id=1')</script>`,
  '/embed': other => `<h1>A series</h1><iframe id=f src="${other}/player?film=720" width=400 height=300 allow=autoplay></iframe>`,
  '/player': () => `<video id=v controls preload=auto></video><script>v.src = '/film/film-' + new URLSearchParams(location.search).get('film') + '.mp4';</script>`,
  '/app': () => `<main id=m></main><script>
    const show = name => { m.innerHTML = '<video controls muted autoplay src="/film/' + name + '"></video>'; };
    const go = (address, name) => { history.pushState({}, '', address); setTimeout(show, 60, name); };
    show('film-360.mp4');</script>`,
  '/qualities': () => `<video controls preload=auto><source src="/film/film-360.mp4" label="360p"><source src="/film/film-1080.mp4" label="1080p"><source src="/film/film-720.mp4" label="720p"><source src="/film/gone.mp4" label="1440p"></video>`,
  '/original': () => `<video src="/film/clip_512kb.mp4" controls preload=auto></video><a href="/film/clip.mp4">MPEG4</a> <a href="/film/clip-two.mp4">Another film</a> <a href="/film/film.webm">One more</a>`,
  '/sources': () => `<video controls preload=none><source src="/media/dash.mpd" type="application/dash+xml"><source src="/film/film-720.mp4"><source src="/film/film-1080.mp4"></video>`,
  '/settings': () => `<video id=v controls preload=auto></video><script>fetch('/api/player.json').then(answer => answer.json()).then(({ sources }) => { v.src = sources[2].file; });</script>`,
  '/previews': () => `<style>video { width: 100% }</style>` + [1, 2, 3].map(number => `<video src="/film/preview.mp4?clip=${number}" muted loop autoplay playsinline></video>`).join(''),
  '/pieces': () => `<video id=v muted></video><script>${player("['0', '2']", "(id, part) => '/film/part?' + id + '-' + part")} play(v);</script>`,
  '/unknown': () => `<video id=v muted controls></video><script>${player("['0', '2']", "(id, part) => '/data?' + id + '-' + part")} play(v);</script>`,
  '/redirect': () => `<video src="/get.php?id=7" controls preload=auto></video>`,
  '/named': other => `<script>const settings = { file: "${other}/film/film-720.mp4" };</script>`,
  '/slow': () => `<script>fetch('/slow/film-1080.mp4')</script>`,
  '/restless': () => `<script>let number = 0; setInterval(() => fetch('/film/film-720.mp4?' + number++), 5)</script>`,
  '/dripping': () => `<script>let number = 0; setInterval(() => fetch('/drip/hls.m3u8?' + number++), 100)</script>`,
  // Full screen the way players do it: a box around the video, with a menu over it. The video fills only a part of the box.
  '/theatre': () => `<style>#box { background: #000; display: grid; place-items: center } #box:fullscreen video { width: 60vw; height: 50vh } #menu { position: absolute; left: 0; top: 0; width: 90px; height: 60px; overflow-y: auto } </style>
    <div id=box onclick="box.requestFullscreen()"><video id=v width=300 height=200 src="/film/film-720.mp4" muted autoplay loop></video><div id=menu><p id=item>A<p>B<p>C<p>D<p>E</div></div>`,
  '/theatre-frame': other => `<iframe id=f allow="fullscreen; autoplay" allowfullscreen width=300 height=200 src="${other}/theatre"></iframe>`,
  '/game': () => `<canvas id=box width=300 height=200 onclick="box.requestFullscreen()"></canvas>`,
  '/leads-away': () => `<video controls preload=auto><source src="/film/film-360.mp4" label="360p"><source src="/away.mp4" label="1080p"></video>`,
  '/locked': () => `<video id=v></video><script>setTimeout(() => v.dispatchEvent(new Event('encrypted')), 300)</script>`,
  '/signed-in': other => `<script>fetch('/media/hls.m3u8').then(() => fetch('${other}/media/hls-720-0.ts', { credentials: 'include' }))</script>`,
};

export async function openWebsite() {
  const asked = [], reports = [];
  let own = [];
  const serve = (request, response) => {
    const url = new URL(request.url, 'http://x'), path = url.pathname, isSecond = request.headers.host === new URL(own[1]).host;
    if (path === '/report') {
      let text = '';
      request.on('data', data => text += data).on('end', () => { reports.push(JSON.parse(text)); response.writeHead(204, { 'access-control-allow-origin': '*' }).end(); });
      return;
    }
    asked.push({ path: request.url, host: request.headers.host, headers: request.headers });
    const send = (type, body, more = {}) => {
      const head = { 'content-type': type, 'cache-control': 'no-store', 'accept-ranges': 'bytes', 'access-control-allow-origin': request.headers.origin || '*', 'access-control-allow-credentials': 'true', ...more };
      const range = /bytes=(\d+)-(\d*)/.exec(request.headers.range || '');
      if (!range) return response.writeHead(200, { ...head, 'content-length': body.length }).end(request.method === 'HEAD' ? '' : body);
      const from = Number(range[1]), to = Math.min(range[2] ? Number(range[2]) : body.length - 1, body.length - 1);
      response.writeHead(206, { ...head, 'content-range': `bytes ${from}-${to}/${body.length}`, 'content-length': to - from + 1 }).end(body.subarray(from, to + 1));
    };
    if (pages[path]) return send('text/html; charset=utf-8', Buffer.from(`<!doctype html><meta name=viewport content="width=device-width"><title>${path}</title><body>${pages[path](isSecond ? own[0] : own[1])}`), { 'set-cookie': `site=${isSecond ? 'second' : 'first'}; Path=/` });
    try {
      if (path === '/load.php') return send('text/plain', media('hls.m3u8'));
      if (path === '/get.php') return response.writeHead(302, { location: `/film/film-720.mp4?token=${asked.length}` }).end();
      if (path === '/away.mp4') return response.writeHead(302, { location: own[1] + '/film/film-1080.mp4?away' }).end();
      if (path === '/api/player.json') return send('application/json', Buffer.from(JSON.stringify({ title: 'A film', sources: [1080, 720, 360].map(height => ({ file: `/film/film-${height}.mp4`, label: height + 'p' })) })));
      const [, id, part] = /^\?(\d)-(\d)$/.exec(url.search) || [];
      if (path === '/film/part') return send('video/mp4', media(part === '0' ? `dash-${id}-init.mp4` : `dash-${id}-${part}.m4s`));
      if (path === '/data') return send('application/octet-stream', media(part === '0' ? `dash-${id}-init.mp4` : `dash-${id}-${part}.m4s`));
      const name = { 'clip.mp4': 'film-1080.mp4', 'clip_512kb.mp4': 'film-360.mp4', 'clip-two.mp4': 'film-720.mp4' }[path.split('/').pop()] || path.split('/').pop(), type = types[name.split('.').pop()];
      if (path.startsWith('/slow/')) return setTimeout(() => send(type, large(name)), 700);
      // It begins at once and hands over the rest a moment later.
      const begin = (head, body) => { response.writeHead(200, head).write(body.subarray(0, 15)); setTimeout(() => response.end(body.subarray(15)), 500); };
      if (path.startsWith('/drip/')) return begin({ 'content-type': type }, media(name));
      // Without a type, the browser waits for the first words of this page. Until then, the page before lives on.
      if (path === '/late') return begin({}, Buffer.from('<!doctype html><title>/late</title><body>A page without a video'));
      if (path.startsWith('/film/')) return send(type, large(name));
      if (path.startsWith('/media/')) return send(type, media(name));
    } catch { /* There is no such film. */ }
    response.writeHead(404).end();
  };
  const servers = await Promise.all([0, 1].map(() => new Promise(done => { const server = createServer(serve).listen(0, '127.0.0.1', () => done(server)); })));
  own = [`http://127.0.0.1:${servers[0].address().port}`, `http://localhost:${servers[1].address().port}`];
  return { first: own[0], second: own[1], asked, reports, close: () => servers.forEach(server => { server.closeAllConnections(); server.close(); }) };
}
