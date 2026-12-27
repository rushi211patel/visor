// What counts as a video. The laptop app uses the same rules.
const mediaType = /mpegurl|dash\+xml|^video\/(?!mp2t|iso\.segment)|^audio\/(?!mpegurl)/i;
const mediaPath = /\.(?:m3u8|mpd|mp4|webm|m4v|mkv|mov|avi|3gp|3g2|ogv|wmv|flv|mpg|mpeg|asf)(?:$|[?#])/i;
const segment = /\.(?:m4s|cmf[vat]|ts|aac|vtt)(?:$|[?#])|[/_.-](?:seg(?:ment)?|chunk|frag(?:ment)?|init)(?:[-_.]?\d[^/?#]*|[-_.][^/?#]*)?\.mp4(?:$|[?#])|[?&](?:bytestart|byteend)=\d|[?&](?:range|bytes)=\d+-\d/i;
/** Sound effects and the first bytes of a stream are smaller than any video that someone came for. */
const isTooSmall = size => size > 0 && size < 2e5;

/** A film in one file of the kind that streams are cut into. A piece of a stream is far smaller. */
const tsFile = /\.(?:ts|m2ts|mts)(?:$|[?#])/i;
const isFilmTs = (url, type, size) => size >= 40e6 && tsFile.test(url) && /^$|mp2t|octet-stream/i.test(type) && !/[?&](?:bytestart|byteend|range|bytes)=\d/i.test(url);

/** [request] is what the page wanted it for. What a video element loads is a video, whatever the website calls it. [size] is that of the whole file, or 0. */
function kindOf(url, type, request = '', size = 0) {
  if (isFilmTs(url, type, size)) return 'file';
  if (segment.test(url)) return null;
  if (/mpegurl/i.test(type) || /\.m3u8(?:$|[?#])/i.test(url)) return 'hls';
  if (/dash\+xml/i.test(type) || /\.mpd(?:$|[?#])/i.test(url)) return 'dash';
  if (request === 'media' && !/^(?:text|image)\//i.test(type)) return 'file';
  // A name alone says little where the website names another kind of thing, such as a program.
  if (mediaType.test(type) || mediaPath.test(url) && !/html|image|json|text|javascript|css|font|xml/i.test(type)) return 'file';
  return null;
}

/** Some websites hide a playlist behind another name and type. Only its first line gives it away. */
const mayBePlaylist = (url, type, request) => /^(?:xmlhttprequest|other)$/.test(request) && !segment.test(url) && /^$|^text\/(?:plain|xml)|octet-stream|^application\/xml/i.test(type);
const kindOfText = text => /^\uFEFF?\s*#EXTM3U/.test(text) ? 'hls' : /^\uFEFF?\s*(?:<\?xml[^>]*>\s*)?(?:<!--[\s\S]*?-->\s*)*<MPD[\s>]/.test(text) ? 'dash' : null;

/**
 * Looks at the first bytes of a file that a script fetched. Some players put a film together from pieces with ordinary names,
 * and such a piece plays nothing by itself. A film whose picture and sound are two files is a film without sound.
 */
function readStart(bytes) {
  const word = at => String.fromCharCode(...bytes.slice(at, at + 4));
  if (/^(?:styp|moof|sidx|emsg|prft)$/.test(word(4)) || word(0) === '\x1f\x43\xb6\x75') return { isPiece: true, isSilent: false, isSound: false };
  const text = new TextDecoder('latin1').decode(bytes), hasIndex = text.includes('moov') && text.includes('trak');
  // Such a file says itself which of the two it holds. Websites often call both of them a video.
  const isApart = hasIndex && text.includes('mvex'), picture = text.includes('vide'), sound = text.includes('soun');
  return { isPiece: false, isSilent: isApart && picture && !sound, isSound: isApart && sound && !picture };
}

/** The player that a page shows in a frame of its own: the largest one that may fill the screen, which adverts and small boxes seldom may. */
function embedOf(frames) {
  return frames.filter(({ url, width, height, full }) => full && /^https?:/.test(url) && width >= 200 && height >= 112)
    .sort((a, b) => b.width * b.height - a.width * a.height)[0]?.url || '';
}

/** Short clips that show what a video is about while a finger or a mouse is over its picture. */
const previewName = /(?:^|[/_.-])(?:previews?|thumb(?:nail)?s?|hover|rollover|sprites?|storyboards?)(?:[/_.-]|\d|$)/i;
const hasPreviewName = url => { try { return previewName.test(new URL(url, 'https://x.invalid').pathname); } catch { return false; } };
/** [item] is what a page does with a video element. Whoever turns its sound on or gets controls for it has come to watch it. */
function isPreview(item) {
  if (!(item.duration > 0) || item.controls || !item.muted) return false;
  return item.duration <= 45 && item.loop || item.duration <= 60 && hasPreviewName(item.src || '');
}

const plainText = text => text.replaceAll('\\/', '/').replaceAll('\\u0026', '&').replaceAll('&amp;', '&');

// The same film in several qualities, each in a file of its own

const usualHeights = '4320|2880|2160|1440|1080|960|720|576|540|480|432|406|400|360|288|270|240|234|180|144';
const heightWord = new RegExp(`(?<![a-z0-9])(?:\\d{3,4}x)?(${usualHeights})(?:p\\d{0,3}|i)?(?![a-z0-9])`, 'gi');
const rateWord = /[-_]\d{2,5}k(?:bps)?(?![a-z0-9])/gi;

/** The height that a label or an address names, such as 1080 for "1080p HD" and "/film_1080p60.mp4". 0 when it names none. */
function heightOf(text) {
  const words = [...String(text ?? '').matchAll(heightWord)];
  const best = words.find(word => /[pi]\d*$/i.test(word[0])) || words.at(-1);
  if (best) return Number(best[1]);
  return /(?<![a-z0-9])8k(?![a-z0-9])/i.test(text) ? 4320 : /(?<![a-z0-9])4k(?![a-z0-9])/i.test(text) ? 2160 : 0;
}
const pathOf = url => { try { return decodeURI(new URL(url, 'https://x.invalid').pathname); } catch { return ''; } };
/** What stays the same in the addresses of one film's qualities. */
const stemOf = url => pathOf(url).replace(heightWord, '#').replace(rateWord, '');

/** Keeps the first file for each height. A set with one height leaves nothing to choose. */
function toSet(list) {
  const set = [];
  for (const item of list) if (item.height && !set.some(other => other.height === item.height || other.url === item.url)) set.push({ url: item.url, height: item.height });
  return set.length > 1 ? set.sort((a, b) => b.height - a.height) : null;
}

const copyWords = new RegExp(`^(?:[._-]+(?:(?:\\d{3,4}x)?(?:${usualHeights})(?:p\\d{0,3}|i)?|\\d{2,5}kb?(?:ps)?|mp4|m4v|webm|mov|mkv|avi|mpe?g4?|ogv|vp[89]|av1|hevc|[hx]26[45]|[shl][dq]|low|medium|small|mobile|web|ia|transcoded|converted|compressed))+$`, 'i');
/** Whether a page that plays [copy] links the film it was made from: "film.mp4" beside "film_512kb.mp4" or "film.mp4.480p.webm". */
function isOriginalOf(address, copy) {
  const nameIn = url => pathOf(url).split('/').pop().replace(/\.\w{2,4}$/, ''), name = nameIn(address), other = nameIn(copy);
  return name.length > 3 && other.toLowerCase().startsWith(name.toLowerCase()) && copyWords.test(other.slice(name.length));
}

/** The height of the picture from the first bytes of a file. An MP4 may have its index at the end, and then [next] is where that begins. */
function readIndex(bytes) {
  const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength), word = at => String.fromCharCode(...bytes.subarray(at, at + 4));
  const sensible = height => height >= 64 && height <= 8640;
  if (bytes.length < 200) return { height: 0, next: 0 };
  if (view.getUint32(0) === 0x1a45dfa3) {
    // WebM and MKV: the width, and right after it the height.
    for (let at = 0; at + 12 < bytes.length; at++) if (bytes[at] === 0xb0 && /^8[1-3]$/.test(bytes[at + 1].toString(16))) {
      const place = at + 2 + (bytes[at + 1] & 7), length = bytes[place + 1] & 7;
      if (bytes[place] !== 0xba || !/^8[1-3]$/.test(bytes[place + 1].toString(16)) || place + 2 + length > bytes.length) continue;
      const height = bytes.subarray(place + 2, place + 2 + length).reduce((sum, byte) => sum * 256 + byte, 0);
      const width = bytes.subarray(at + 2, place).reduce((sum, byte) => sum * 256 + byte, 0);
      if (sensible(height)) return { height: Math.min(height, width || height), next: 0 };
    }
    return { height: 0, next: 0 };
  }
  // Each track says how large it is. For sound that is 0.
  for (let at = 4; at + 100 < bytes.length; at++) if (bytes[at] === 0x74 && word(at) === 'tkhd') {
    // The width stands right before the height, both with a fraction. A picture that stands upright is named by its width.
    const place = at + 4 + (bytes[at + 4] === 1 ? 92 : 80), height = view.getUint16(place);
    if (sensible(height)) return { height: Math.min(height, view.getUint16(place - 4) || height), next: 0 };
  }
  let at = 0;
  while (at + 16 <= bytes.length) {
    const long = view.getUint32(at) === 1, size = long ? Number(view.getBigUint64(at + 8)) : view.getUint32(at);
    // A part is at least as long as its own head. One that claims less would be read again and again.
    if (!/^[a-z0-9 ]{4}$/i.test(word(at + 4)) || word(at + 4) === 'moov' || size < (long ? 16 : 8) || !Number.isSafeInteger(at + size)) return { height: 0, next: 0 };
    at += size;
  }
  return { height: 0, next: at };
}

/** From a place in [text] outwards to the bracket that is open there, at most [reach] letters away. -1 when there is none. */
function openBefore(text, from, reach) {
  let depth = 0;
  for (let at = from; at >= 0 && at > from - reach; at--) {
    if (text[at] === '}' || text[at] === ']') depth++;
    else if ((text[at] === '{' || text[at] === '[') && depth-- === 0) return at;
  }
  return -1;
}

/** The sets of qualities that a script or an answer for a player names, as lists of addresses with their heights. */
function versionsIn(text) {
  if (text.length > 6e5 || !/\.(?:mp4|webm|m4v|mkv)/i.test(text)) return [];
  const plain = plainText(text), groups = new Map();
  const add = (group, item) => { if (!groups.has(group)) groups.set(group, []); groups.get(group).push(item); };
  let count = 0;
  for (const match of plain.matchAll(/["'](https?:\/\/|\/)([^"'\s<>\\{}]{1,1500}?\.(?:mp4|webm|m4v|mkv)(?:\?[^"'\s<>\\]{0,3000})?)["']/gi)) {
    if (++count > 200) break;
    const url = match[1] + match[2];
    if (segment.test(url) || hasPreviewName(url)) continue;
    const named = heightOf(pathOf(url));
    if (named) add('path ' + stemOf(url), { url, height: named });
    const start = openBefore(plain, match.index - 1, 800);
    if (start < 0) continue;
    // Either { "1080p": "film.mp4", "720p": … }, or [{ "file": "film.mp4", "label": "1080p" }, …].
    const key = /["']?([\w -]{1,24})["']?\s*:\s*$/.exec(plain.slice(Math.max(start, match.index - 40), match.index))?.[1];
    if (heightOf(key)) { add('map ' + start, { url, height: heightOf(key) }); continue; }
    const end = plain.indexOf('}', match.index + match[0].length);
    const item = plain.slice(start, end < 0 || end > match.index + match[0].length + 800 ? match.index + match[0].length : end);
    const labels = [...item.matchAll(/["']?(label|quality|res|resolution|height|size|definition|name|title|type|format)["']?\s*:\s*["']?([^"',}\]]{1,24})/gi)];
    const height = labels.map(label => heightOf(label[2])).find(Boolean);
    // A list of films, each with a name or a picture of its own, is not a list of qualities.
    const isFilm = /["']?(?:poster|thumb\w*|image|slug|description)["']?\s*:/i.test(item) || labels.some(([, name, value]) => /^(?:title|name)$/i.test(name) && !heightOf(value));
    if (height && !isFilm && plain[start] === '{') add('list ' + openBefore(plain, start - 1, 20000), { url, height });
  }
  const sets = [];
  for (const set of [...groups.values()].map(toSet)) if (set && !sets.some(other => set.every(item => other.some(({ url }) => url === item.url)))) sets.push(set);
  // The largest set of a film says the most about it.
  return sets.sort((a, b) => b.length - a.length).slice(0, 20);
}

// Subtitles that a website has in files of their own

const subtitleFile = /\.(?:vtt|srt|ass|ssa|ttml|dfxp)(?:$|[?#])/i;
/** The same kinds of file also hold the small pictures over a seek bar, and the names of chapters. */
const notSubtitles = /(?:^|[/_.-])(?:thumb(?:nail)?s?|sprites?|storyboards?|previews?|chapters?)(?:[/_.-]|\d|$)/i;
const hasSubtitleName = url => { try { const { pathname } = new URL(url, 'https://x.invalid'); return subtitleFile.test(pathname) && !notSubtitles.test(pathname); } catch { return false; } };

const languageWords = {
  english: 'en', hindi: 'hi', tamil: 'ta', telugu: 'te', malayalam: 'ml', kannada: 'kn', marathi: 'mr', bengali: 'bn', gujarati: 'gu', punjabi: 'pa', urdu: 'ur', arabic: 'ar',
  spanish: 'es', french: 'fr', german: 'de', italian: 'it', portuguese: 'pt', russian: 'ru', japanese: 'ja', korean: 'ko', chinese: 'zh', turkish: 'tr', indonesian: 'id', dutch: 'nl', polish: 'pl', thai: 'th', vietnamese: 'vi',
  eng: 'en', hin: 'hi', tam: 'ta', tel: 'te', spa: 'es', fre: 'fr', fra: 'fr', ger: 'de', deu: 'de', ita: 'it', por: 'pt', rus: 'ru', jpn: 'ja', kor: 'ko', chi: 'zh', zho: 'zh', ara: 'ar'
};
const codes = new Set(Object.values(languageWords));
/** The language that the name of a file says, such as "movie.en.vtt" or "?lang=fr". '' when it says none. */
function languageOf(url) {
  try {
    const { pathname, searchParams } = new URL(url, 'https://x.invalid');
    const asked = searchParams.get('lang') || searchParams.get('language') || searchParams.get('tlang');
    if (/^[a-z]{2,3}(?:[-_][a-z0-9]+)?$/i.test(asked || '')) return asked;
    const words = pathname.split('/').pop().replace(/\.\w+$/, '').split(/[._ -]+/).reverse();
    for (const word of words.map(word => word.toLowerCase())) if (languageWords[word] || codes.has(word)) return languageWords[word] || word;
  } catch { /* Not an address. */ }
  return '';
}

/** Whether a file that was loaded holds the words of a whole film, and not a few lines of a stream or pictures for a seek bar. */
function isSubtitleText(text) {
  if (/#xywh=|\.(?:jpe?g|png|webp)\b/i.test(text)) return false;
  const times = [...text.matchAll(/(?:(\d{1,2}):)?(\d{1,2}):(\d{2})[.,](\d{1,3})\s*-->|^Dialogue:[^,]*,(\d+):(\d{2}):(\d{2})\.(\d{2}),|<p\b[^>]*\bbegin="(?:(\d+):)?(\d+):(\d+)/gm)]
    .map(found => found[2] !== undefined ? (+found[1] || 0) * 3600 + +found[2] * 60 + +found[3] : found[5] !== undefined ? +found[5] * 3600 + +found[6] * 60 + +found[7] : (+found[9] || 0) * 3600 + +found[10] * 60 + +found[11]);
  return times.length >= 8 && Math.max(...times) - Math.min(...times) >= 90;
}

/** The subtitle files that the settings of a player name, with their language and name where it says them. */
function subtitlesIn(text) {
  if (text.length > 6e5 || !/\.(?:vtt|srt|ass|ssa|ttml|dfxp)/i.test(text)) return [];
  const plain = plainText(text), found = new Map();
  for (const match of plain.matchAll(/["']((?:https?:\/\/|\/)[^"'\s<>\\{}]{1,1500}?\.(?:vtt|srt|ass|ssa|ttml|dfxp)(?:\?[^"'\s<>\\]{0,3000})?)["']/gi)) {
    if (found.size >= 40) break;
    const url = match[1];
    const start = openBefore(plain, match.index - 1, 800), end = plain.indexOf('}', match.index + match[0].length);
    const item = start >= 0 && plain[start] === '{' && end >= 0 && end < match.index + 800 ? plain.slice(start, end) : '';
    const value = names => new RegExp(`["']?(?:${names})["']?\\s*:\\s*["']([^"']{1,40})["']`, 'i').exec(item)?.[1] || '';
    if (/^(?:thumbnails?|chapters?|metadata|descriptions?)$/i.test(value('kind')) || !hasSubtitleName(url)) continue;
    const label = value('label|name');
    const language = value('srclang|language|lang') || languageWords[label.toLowerCase()] || languageOf(url);
    if (!found.has(url)) found.set(url, { url, language, label });
  }
  return [...found.values()];
}

/** The addresses of videos in the text of a script, such as the settings of a player. */
function namedIn(text) {
  if (text.length > 6e5 || !/\.(?:m3u8|mpd|mp4|webm|mkv)/i.test(text)) return [];
  const plain = plainText(text);
  const found = [...plain.matchAll(/["']([^"'\s<>\\{}]{1,1500}?\.(?:m3u8|mpd|mp4|webm|mkv)(?:\?[^"'\s<>\\]{0,3000})?)["']/gi)].map(match => match[1]);
  return [...new Set(found)].filter(address => !segment.test('/' + address)).slice(0, 20);
}

/** Reads a playlist the page has already loaded: its qualities, languages, parts and protection. */
function readPlaylist(kind, text, base) {
  const unique = list => [...new Set(list)];
  const children = [];
  const child = path => { try { children.push(new URL(path, base).href); } catch { /* Not an address. */ } };
  if (kind === 'dash') {
    if (!/<MPD[\s>]/.test(text)) return null;
    for (const [, path] of text.matchAll(/<BaseURL[^>]*>([^<]+)</g)) child(path.trim().replaceAll('&amp;', '&'));
    const audio = [...text.matchAll(/<AdaptationSet\b[^>]*>/g)].map(match => match[0]).filter(tag => /audio/.test(tag));
    const number = (tag, name) => Number(new RegExp(`\\b${name}="(\\d+)"`).exec(tag)?.[1]) || 0;
    const tracks = [...text.matchAll(/<Representation\b[^>]*>/g)].map(match => match[0]);
    const sound = Math.max(0, ...tracks.filter(tag => !number(tag, 'height')).map(tag => number(tag, 'bandwidth')).filter(rate => rate < 2e6));
    const [, hours, minutes, seconds] = /\bmediaPresentationDuration="PT(?:(\d+)H)?(?:(\d+)M)?(?:([\d.]+)S)?"/.exec(text) || [];
    return {
      ...ratesOf(tracks.map(tag => [number(tag, 'height'), number(tag, 'bandwidth') + sound])), duration: Math.round(((hours || 0) * 3600 + (minutes || 0) * 60 + Number(seconds || 0)) * 1000),
      isProtected: /<(?:\w+:)?ContentProtection\b/.test(text), live: /<MPD\b[^>]*type="dynamic"/.test(text), children,
      languages: unique(audio.map(tag => /\blang="([^"]+)"/.exec(tag)?.[1]).filter(Boolean))
    };
  }
  if (!/^\uFEFF?\s*#EXTM3U/.test(text)) return null;
  const lines = text.split(/\r?\n/), qualities = [], languages = [];
  let isProtected = false;
  lines.forEach((line, index) => {
    if (/^#EXT-X-(?:SESSION-)?KEY:/.test(line) && (/METHOD=SAMPLE-AES/.test(line) || /KEYFORMAT="(?!identity")/.test(line))) isProtected = true;
    if (line.startsWith('#EXT-X-STREAM-INF:')) {
      // The average says how large the file gets. The other number is only its peak.
      qualities.push([Number(/RESOLUTION=\d+x(\d+)/.exec(line)?.[1]) || 0, Number(/AVERAGE-BANDWIDTH=(\d+)/.exec(line)?.[1] || /[:,]BANDWIDTH=(\d+)/.exec(line)?.[1]) || 0]);
      // Looked for from here on, without copying the rest of a long list for every quality.
      let at = index + 1;
      while (at < lines.length && (!lines[at] || lines[at].startsWith('#'))) at++;
      if (at < lines.length) child(lines[at]);
    } else if (/^#EXT-X-(?:MEDIA|I-FRAME-STREAM-INF):/.test(line)) {
      const uri = /URI="([^"]+)"/.exec(line)?.[1];
      if (uri) child(uri);
      if (/TYPE=AUDIO/.test(line)) languages.push(/LANGUAGE="([^"]+)"/.exec(line)?.[1] || /NAME="([^"]+)"/.exec(line)?.[1]);
    }
  });
  const master = qualities.length > 0 || children.length > 0;
  // Parts that are pieces of one MP4 file would otherwise look like a separate video.
  // So would the one .ts file that all pieces of a stream are cut from.
  if (!master) for (const part of unique(lines.filter(line => line && !line.startsWith('#') && /\.(?:mp4|ts)(?:$|[?#])/i.test(line))).slice(0, 20)) child(part);
  const live = !master && !text.includes('#EXT-X-ENDLIST');
  const duration = master || live ? 0 : Math.round(lines.reduce((sum, line) => sum + (Number(/^#EXTINF:([\d.]+)/.exec(line)?.[1]) || 0), 0) * 1000);
  return { isProtected, live, children, ...ratesOf(qualities), duration, languages: unique(languages.filter(Boolean)) };
}

/** The heights from large to small, and beside each the bits a second of its best version. */
function ratesOf(qualities) {
  const best = new Map();
  for (const [height, rate] of qualities) if (height) best.set(height, Math.max(best.get(height) || 0, rate));
  const list = [...best].sort((a, b) => b[0] - a[0]);
  return { heights: list.map(([height]) => height), rates: list.map(([, rate]) => rate) };
}

/** What a browser tells another website about the page it comes from: the website, but not which page. */
function refererFor(page, address) {
  try {
    const from = new URL(page), to = new URL(address);
    if (from.origin === to.origin) return page.split('#')[0];
    return from.protocol === 'https:' && to.protocol === 'http:' ? '' : from.origin + '/';
  } catch { return ''; }
}

if (typeof module === 'object') module.exports = { kindOf, tsFile, subtitleFile, hasSubtitleName, languageOf, isSubtitleText, subtitlesIn, kindOfText, mayBePlaylist, namedIn, readPlaylist, readStart, embedOf, isPreview, isTooSmall, hasPreviewName, heightOf, versionsIn, toSet, isOriginalOf, readIndex, refererFor };
