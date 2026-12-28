"""Asks yt-dlp which videos a page has. It only finds the addresses; Oriel's own player and downloader do the rest.

Oriel hands in a "bridge" with two methods: lookup(name) gives the addresses of a website, the way Oriel itself looks them up,
and solve(script) runs a piece of JavaScript in a sealed engine and gives back its result.
"""
import http.cookiejar
import importlib
import ipaddress
import json
import os
import shutil
import socket
import sys
import threading
from urllib.parse import urlsplit

_bridge = None
_registered = False
# One search at a time: they share the bridge, and the newer yt-dlp is only swapped in between two searches.
_one_at_a_time = threading.Lock()
_real_getaddrinfo = socket.getaddrinfo

# The longest list of a playlist that is shown.
_MOST_ENTRIES = 200
# How many prepared players are kept. YouTube uses a few at a time and changes them every few days.
_MOST_PLAYERS = 4


def _is_address(name):
    try:
        ipaddress.ip_address(name.strip('[]'))
        return True
    except ValueError:
        return False


def _getaddrinfo(host, port, family=0, type=0, proto=0, flags=0):
    name = host.decode('ascii') if isinstance(host, bytes) else host
    if _bridge is None or not name or _is_address(name):
        return _real_getaddrinfo(host, port, family, type, proto, flags)
    try:
        addresses = [str(address) for address in _bridge.lookup(name)]
    except Exception as problem:
        raise socket.gaierror(socket.EAI_NONAME, str(problem))
    found = []
    for address in addresses:
        try:
            found += _real_getaddrinfo(address, port, family, type, proto, flags | socket.AI_NUMERICHOST)
        except socket.gaierror:
            pass  # An address of the other kind than was asked for.
    if not found:
        raise socket.gaierror(socket.EAI_NONAME, 'No address')
    return found


# Some providers answer certain names with an address of their own, so every lookup goes the way the page went.
socket.getaddrinfo = _getaddrinfo


def for_sandbox(script):
    """The sealed engine hands back the value of the last expression, so what would be printed is collected."""
    return ('var __said = [];\n'
            # Android's sealed engine is the bare language. The solver copies names and short texts of the script it reads with
            # this function of browsers, and without it YouTube hands over only links of which some stop after the beginning.
            'globalThis.structuredClone ??= value => JSON.parse(JSON.stringify(value));\n'
            'var console = { log: (...words) => { __said.push(words.join(" ")) }, error() {}, warn() {}, info() {}, debug() {} };\n'
            + script +
            '\n;__said.join("\\n")')


def _register():
    """Tells yt-dlp that Oriel runs its JavaScript. Once for each copy of yt-dlp that is loaded."""
    global _registered
    if _registered:
        return
    from yt_dlp.extractor.youtube.jsc._builtin.ejs import EJSBaseJCP
    from yt_dlp.extractor.youtube.jsc.provider import JsChallengeProviderError, register_preference, register_provider
    from yt_dlp.extractor.youtube.pot._provider import BuiltinIEContentProvider

    @register_provider
    class VisorJCP(EJSBaseJCP, BuiltinIEContentProvider):
        PROVIDER_NAME = 'visor'
        JS_RUNTIME_NAME = 'visor'
        # YouTube's player is prepared once and kept, not prepared again for every video: that was half of the wait.
        # yt-dlp leaves this off because it never deletes the old ones, which _tidy() does here.
        _ENABLE_PREPROCESSED_PLAYER_CACHE = True
        # One folder for each yt-dlp: what an older one prepared is not used, as the update may be the fix for it.
        _CACHE_SECTION = _section()

        def is_available(self):
            return _bridge is not None and self._available

        def _run_js_runtime(self, stdin):
            try:
                return str(_bridge.solve(for_sandbox(stdin)))
            except Exception as problem:
                raise JsChallengeProviderError(f'The JavaScript could not be run: {problem}')

    @register_preference(VisorJCP)
    def preference(provider, requests):
        return 1000

    _registered = True


def use(path):
    """Takes the newer yt-dlp that Oriel has downloaded to [path] instead of the one that came with the app."""
    global _registered
    if path in sys.path:
        return
    with _one_at_a_time:
        sys.path.insert(0, path)
        for name in [name for name in sys.modules if name == 'yt_dlp' or name.startswith('yt_dlp.')]:
            del sys.modules[name]
        importlib.invalidate_caches()
        _registered = False


def version():
    from yt_dlp.version import __version__
    return __version__


def _section():
    return f'challenge-solver-{version()}'


def _tidy(cache):
    """Deletes the prepared players of older yt-dlp versions, and all but the newest ones of this version."""
    try:
        for name in os.listdir(cache):
            if name.startswith('challenge-solver') and name != _section():
                shutil.rmtree(os.path.join(cache, name), ignore_errors=True)
        folder = os.path.join(cache, _section())
        players = [os.path.join(folder, name) for name in os.listdir(folder) if name.startswith('player')]
        for old in sorted(players, key=os.path.getmtime, reverse=True)[_MOST_PLAYERS:]:
            os.remove(old)
    except OSError:
        pass  # Nothing kept yet, or another search is tidying at the same moment.


class _Quiet:
    """yt-dlp's notes are not kept: they can hold addresses with sign-ins."""

    def debug(self, message): pass
    def info(self, message): pass
    def warning(self, message): pass
    def error(self, message): pass


def _cookie(name, value, domain, secure):
    return http.cookiejar.Cookie(0, name, value, None, False, domain, True, domain.startswith('.'), '/', True, secure, None, False, None, None, {})


def _add_cookies(jar, header, address):
    """Only the website that was asked gets what the page was signed in with, and from an encrypted page only encrypted."""
    parts = urlsplit(address)
    host = parts.hostname
    for part in (header or '').split(';'):
        name, separator, value = part.strip().partition('=')
        if separator and name and host:
            jar.set_cookie(_cookie(name, value, host, parts.scheme == 'https'))


def _reason(problem):
    """The first sentence of yt-dlp's complaint, without what is meant for its own developers."""
    text = str(problem).replace('ERROR: ', '')
    for end in ('; please report', '. Use --', ' Use --', '. See https://', ' See https://'):
        text = text.split(end)[0]
    if text.startswith('[') and '] ' in text:
        text = text.split('] ', 1)[1]
    head, separator, tail = text.partition(': ')
    if separator and ' ' not in head:
        text = tail  # The video's number at the start says nothing to the user.
    return text.strip().rstrip('.')[:300]


def _format(item, jar):
    address = item.get('url') or ''
    headers = item.get('http_headers') or {}
    return {
        'url': address,
        'manifest': item.get('manifest_url') or '',
        'protocol': item.get('protocol') or '',
        'ext': item.get('ext') or '',
        # "none" says there is none; an empty value says that nobody knows.
        'vcodec': item.get('vcodec') or '',
        'acodec': item.get('acodec') or '',
        'height': item.get('height') or 0,
        'width': item.get('width') or 0,
        'tbr': item.get('tbr') or item.get('abr') or 0,
        'size': item.get('filesize') or item.get('filesize_approx') or 0,
        'language': item.get('language') or '',
        'preference': item.get('language_preference') or 0,
        'agent': headers.get('User-Agent') or '',
        'referer': headers.get('Referer') or '',
        'cookie': (jar.get_cookie_header(address) or '') if address.startswith('http') else '',
    }


def _subtitles(info):
    """Only subtitles that somebody made. The ones a computer guessed are left out."""
    words = []
    for language, tracks in (info.get('subtitles') or {}).items():
        if language == 'live_chat':
            continue
        for ending in ('vtt', 'srt', 'ttml'):
            track = next((track for track in tracks if track.get('ext') == ending and track.get('url')), None)
            if track:
                words.append({'url': track['url'], 'language': language, 'label': track.get('name') or ''})
                break
    return words


def _chapters(info):
    """The named parts of a video, where the website has them."""
    return [{'at': int(part['start_time'] * 1000), 'title': part.get('title') or ''}
            for part in info.get('chapters') or [] if part.get('start_time') is not None]


def _summary(info, jar):
    if info.get('_type') == 'playlist':
        entries = []
        for entry in info.get('entries') or []:
            address = entry and (entry.get('webpage_url') or entry.get('url'))
            if address and address.startswith('http'):
                entries.append({'url': address, 'title': entry.get('title') or '', 'duration': entry.get('duration') or 0})
            if len(entries) >= _MOST_ENTRIES:
                break
        return {'title': info.get('title') or '', 'entries': entries}
    formats = info.get('formats') or [info]
    usable = [item for item in formats if item.get('url') and not item.get('has_drm') and item.get('protocol') != 'mhtml']
    if not usable:
        protected = any(item.get('has_drm') for item in formats)
        return {'error': 'This video is protected, so it plays only on its own page' if protected else 'No video was found on this page'}
    return {
        'title': info.get('title') or '',
        'duration': info.get('duration') or 0,
        'thumbnail': info.get('thumbnail') or '',
        'live': bool(info.get('is_live')),
        'formats': [_format(item, jar) for item in usable],
        'subtitles': _subtitles(info),
        'chapters': _chapters(info),
    }


def extract(address, bridge, cookies='', agent='', cache='', whole_list=False):
    """What [address] has, as a piece of JSON. [cookies] are those of its own website, as a page would send them."""
    with _one_at_a_time:
        return _extract(address, bridge, cookies, agent, cache, whole_list)


def _extract(address, bridge, cookies, agent, cache, whole_list):
    global _bridge
    _bridge = bridge
    try:
        _register()
        from yt_dlp import YoutubeDL
        from yt_dlp.utils import DownloadError
        options = {
            'quiet': True, 'no_warnings': True, 'logger': _Quiet(), 'skip_download': True, 'noplaylist': not whole_list,
            'extract_flat': 'in_playlist', 'socket_timeout': 20, 'cachedir': cache or False,
            # A newer puzzle solver, checked by yt-dlp against its published checksum, where the one in the app is too old.
            'remote_components': ['ejs:github'],
        }
        if cookies and agent:
            options['http_headers'] = {'User-Agent': agent}
        with YoutubeDL(options) as ydl:
            _add_cookies(ydl.cookiejar, cookies, address)
            try:
                info = ydl.extract_info(address, download=False)
            except DownloadError as problem:
                return json.dumps({'error': _reason(problem)})
            return json.dumps(_summary(info, ydl.cookiejar))
    except Exception as problem:
        return json.dumps({'error': _reason(problem)})
    finally:
        _bridge = None
        if cache:
            _tidy(cache)
