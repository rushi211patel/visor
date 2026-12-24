// What counts as a video. The laptop app uses the same rules.
const mediaType = /mpegurl|dash\+xml|^video\/(?!mp2t|iso\.segment)|^audio\/(?!mpegurl)/i;
const mediaPath = /\.(?:m3u8|mpd|mp4|webm|m4v|mkv|mov)(?:$|[?#])/i;
const segment = /\.(?:m4s|cmf[vat]|ts|aac|vtt)(?:$|[?#])|[/_.-](?:seg(?:ment)?|chunk|frag(?:ment)?|init)(?:[-_.]?\d[^/?#]*|[-_.][^/?#]*)?\.mp4(?:$|[?#])/i;

/** [request] is what the page wanted it for. What a video element loads is a video, whatever the website calls it. */
function kindOf(url, type, request = '') {
  if (segment.test(url)) return null;
  if (/mpegurl/i.test(type) || /\.m3u8(?:$|[?#])/i.test(url)) return 'hls';
  if (/dash\+xml/i.test(type) || /\.mpd(?:$|[?#])/i.test(url)) return 'dash';
  if (request === 'media' && !/^(?:text|image)\//i.test(type)) return 'file';
  if (mediaType.test(type) || mediaPath.test(url) && !/html|image|json|text/i.test(type)) return 'file';
  return null;
}

/** Some websites hide a playlist behind another name and type. Only its first line gives it away. */
const mayBePlaylist = (url, type, request) => /^(?:xmlhttprequest|other)$/.test(request) && !segment.test(url) && /^$|^text\/(?:plain|xml)|octet-stream|^application\/xml/i.test(type);
const kindOfText = text => /^\uFEFF?\s*#EXTM3U/.test(text) ? 'hls' : /^\uFEFF?\s*(?:<\?xml[^>]*>\s*)?(?:<!--[\s\S]*?-->\s*)*<MPD[\s>]/.test(text) ? 'dash' : null;

/** The addresses of videos in the text of a script, such as the settings of a player. */
function namedIn(text) {
  if (text.length > 6e5 || !/\.(?:m3u8|mpd|mp4|webm|mkv)/i.test(text)) return [];
  const plain = text.replaceAll('\\/', '/').replaceAll('\\u0026', '&').replaceAll('&amp;', '&');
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
    return {
      isProtected: /<(?:\w+:)?ContentProtection\b/.test(text), live: /<MPD\b[^>]*type="dynamic"/.test(text), children,
      heights: unique([...text.matchAll(/<Representation\b[^>]*\bheight="(\d+)"/g)].map(match => Number(match[1]))).sort((a, b) => b - a),
      languages: unique(audio.map(tag => /\blang="([^"]+)"/.exec(tag)?.[1]).filter(Boolean))
    };
  }
  if (!/^\uFEFF?\s*#EXTM3U/.test(text)) return null;
  const lines = text.split(/\r?\n/), heights = [], languages = [];
  let isProtected = false;
  lines.forEach((line, index) => {
    if (/^#EXT-X-(?:SESSION-)?KEY:/.test(line) && (/METHOD=SAMPLE-AES/.test(line) || /KEYFORMAT="(?!identity")/.test(line))) isProtected = true;
    if (line.startsWith('#EXT-X-STREAM-INF:')) {
      const height = Number(/RESOLUTION=\d+x(\d+)/.exec(line)?.[1]);
      if (height) heights.push(height);
      const next = lines.slice(index + 1).find(item => item && !item.startsWith('#'));
      if (next) child(next);
    } else if (/^#EXT-X-(?:MEDIA|I-FRAME-STREAM-INF):/.test(line)) {
      const uri = /URI="([^"]+)"/.exec(line)?.[1];
      if (uri) child(uri);
      if (/TYPE=AUDIO/.test(line)) languages.push(/LANGUAGE="([^"]+)"/.exec(line)?.[1] || /NAME="([^"]+)"/.exec(line)?.[1]);
    }
  });
  const master = heights.length > 0 || children.length > 0;
  // Parts that are pieces of one MP4 file would otherwise look like a separate video.
  if (!master) for (const part of unique(lines.filter(line => line && !line.startsWith('#') && /\.mp4/i.test(line))).slice(0, 20)) child(part);
  return { isProtected, live: !master && !text.includes('#EXT-X-ENDLIST'), children, heights: unique(heights).sort((a, b) => b - a), languages: unique(languages.filter(Boolean)) };
}

if (typeof module === 'object') module.exports = { kindOf, kindOfText, mayBePlaylist, namedIn, readPlaylist };
