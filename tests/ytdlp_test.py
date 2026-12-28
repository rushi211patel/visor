"""Checks app/src/main/python/visor_ytdlp.py on this computer, with a small website of its own.

It needs the same packages as the app, in any folder:  python -m pip install --target DIR -r app/requirements.txt
Then:  python tests/ytdlp_test.py DIR
"""
import json
import os
import socket
import subprocess
import sys
import tempfile
import threading
import time
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

if len(sys.argv) > 1:
    sys.path.insert(0, sys.argv.pop(1))
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'app', 'src', 'main', 'python'))
import visor_ytdlp  # noqa: E402

MEDIA = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'media')


class Website(BaseHTTPRequestHandler):
    cookies = []

    def do_GET(self):
        Website.cookies.append(self.headers.get('Cookie') or '')
        if self.path == '/watch':
            kind, body = 'text/html', b'<html><head><title>A film</title></head><body><video src="/film-360.mp4"></video></body></html>'
        elif self.path == '/film-360.mp4':
            kind = 'video/mp4'
            with open(os.path.join(MEDIA, 'film-360.mp4'), 'rb') as film:
                body = film.read()
        else:
            self.send_error(404)
            return
        self.send_response(200)
        self.send_header('Content-Type', kind)
        self.send_header('Content-Length', str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_HEAD(self):
        self.do_GET()

    def log_message(self, *args):
        pass


class Bridge:
    """A name that no lookup of this computer knows, which only the bridge leads to the website."""

    def __init__(self):
        self.asked = []

    def lookup(self, name):
        self.asked.append(name)
        if name != 'videos.invalid':
            raise ValueError('Unknown')
        return ['127.0.0.1']

    def solve(self, script):
        with tempfile.NamedTemporaryFile('w', suffix='.js', delete=False, encoding='utf-8') as file:
            file.write(script)
        run = "const vm=require('vm'),fs=require('fs');process.stdout.write(String(vm.runInNewContext(fs.readFileSync(process.argv[1],'utf8'),{})))"
        try:
            return subprocess.run(['node', '-e', run, file.name], capture_output=True, text=True, check=True).stdout
        finally:
            os.unlink(file.name)


class ExtractTest(unittest.TestCase):
    def test_javascript_gives_back_what_it_printed(self):
        script = 'console.log(JSON.stringify({ type: "result", responses: [1], preprocessed_player: "large" }));'
        said = json.loads(Bridge().solve(visor_ytdlp.for_sandbox(script)))
        self.assertEqual({'type': 'result', 'responses': [1], 'preprocessed_player': 'large'}, said)

    def test_a_player_of_youtube_is_prepared_only_once(self):
        visor_ytdlp._register()
        from yt_dlp import YoutubeDL
        from yt_dlp.extractor.youtube.jsc._registry import _jsc_providers
        from yt_dlp.extractor.youtube.jsc.provider import JsChallengeRequest, JsChallengeType, NChallengeInput
        made = next(kind for kind in _jsc_providers.value.values() if kind.PROVIDER_NAME == 'visor')

        with tempfile.TemporaryDirectory() as folder, YoutubeDL({'cachedir': folder, 'quiet': True}) as ydl:
            fetched, handed = [], []

            class Solver(made):
                def _get_player(self, video_id, player_url):
                    fetched.append(player_url)
                    return 'the whole player'

                def _construct_stdin(self, player, preprocessed, requests):
                    handed.append((player, preprocessed))
                    return ''

                def _run_js_runtime(self, stdin):
                    said = {'type': 'result', 'responses': [{'type': 'result', 'data': {'a': 'b'}}]}
                    if not handed[-1][1]:
                        said['preprocessed_player'] = 'the prepared player'
                    return json.dumps(said)

            solver = Solver.__new__(Solver)
            solver.ie = type('Extractor', (), {'cache': ydl.cache})()
            solver.logger = type('Logger', (), {'info': lambda self, message: None})()
            for _ in range(2):
                request = JsChallengeRequest(JsChallengeType.N, NChallengeInput('https://videos.invalid/player.js', ['a']))
                list(solver._real_bulk_solve([request]))
            self.assertEqual(['https://videos.invalid/player.js'], fetched)
            self.assertEqual([('the whole player', False), ('the prepared player', True)], handed)

    def test_only_the_newest_prepared_players_of_this_version_are_kept(self):
        with tempfile.TemporaryDirectory() as cache:
            old = os.path.join(cache, 'challenge-solver-1999.01.01')
            kept = os.path.join(cache, visor_ytdlp._section())
            other = os.path.join(cache, 'youtube-sts')
            for folder in (old, kept, other):
                os.mkdir(folder)
            for number, name in enumerate(['lib', 'player1', 'player2', 'player3', 'player4', 'player5', 'player6']):
                file = os.path.join(kept, name + '.json')
                open(file, 'w').close()
                os.utime(file, (1000 + number, 1000 + number))
            visor_ytdlp._tidy(cache)
            self.assertEqual(['lib.json', 'player3.json', 'player4.json', 'player5.json', 'player6.json'], sorted(os.listdir(kept)))
            self.assertEqual(sorted([visor_ytdlp._section(), 'youtube-sts']), sorted(os.listdir(cache)))
            # Where nothing is kept yet, there is nothing to do.
            visor_ytdlp._tidy(os.path.join(cache, 'none'))

    def test_javascript_has_what_the_solver_needs_in_a_bare_engine(self):
        # As on the phone: the language alone, without what a browser or Node add to it.
        script = 'console.log(JSON.stringify(structuredClone({ type: "Identifier", name: "a" })));'
        self.assertEqual({'type': 'Identifier', 'name': 'a'}, json.loads(Bridge().solve(visor_ytdlp.for_sandbox(script))))

    def test_names_are_looked_up_by_visor(self):
        bridge = Bridge()
        visor_ytdlp._bridge = bridge
        try:
            self.assertEqual('127.0.0.1', socket.getaddrinfo('videos.invalid', 80)[0][4][0])
            with self.assertRaises(socket.gaierror):
                socket.getaddrinfo('elsewhere.invalid', 80)
            # An address is no name, so nothing is asked for it.
            socket.getaddrinfo('127.0.0.1', 80)
            self.assertEqual(['videos.invalid', 'elsewhere.invalid'], bridge.asked)
        finally:
            visor_ytdlp._bridge = None

    def test_a_sign_in_of_an_encrypted_page_never_travels_unencrypted(self):
        from yt_dlp.cookies import YoutubeDLCookieJar
        jar = YoutubeDLCookieJar()
        visor_ytdlp._add_cookies(jar, 'key=1', 'https://videos.invalid/watch')
        self.assertEqual('key=1', jar.get_cookie_header('https://videos.invalid/film.mp4'))
        self.assertIsNone(jar.get_cookie_header('http://videos.invalid/film.mp4'))
        plain = YoutubeDLCookieJar()
        visor_ytdlp._add_cookies(plain, 'key=1', 'http://videos.invalid/watch')
        self.assertEqual('key=1', plain.get_cookie_header('http://videos.invalid/film.mp4'))

    def test_one_search_runs_at_a_time(self):
        running, most, answers = [], [], []

        def slow(address, bridge, *rest):
            running.append(address)
            most.append(len(running))
            time.sleep(0.2)
            running.remove(address)
            return '{}'

        real, visor_ytdlp._extract = visor_ytdlp._extract, slow
        try:
            searches = [threading.Thread(target=lambda name=name: answers.append(visor_ytdlp.extract(name, Bridge()))) for name in 'ab']
            for search in searches:
                search.start()
            for search in searches:
                search.join()
        finally:
            visor_ytdlp._extract = real
        self.assertEqual(([1, 1], ['{}', '{}']), (most, answers))

    def test_a_page_of_a_website(self):
        server = ThreadingHTTPServer(('127.0.0.1', 0), Website)
        threading.Thread(target=server.serve_forever, daemon=True).start()
        try:
            address = f'http://videos.invalid:{server.server_port}/watch'
            result = json.loads(visor_ytdlp.extract(address, Bridge(), cookies='key=1', agent='Test'))
            # yt-dlp numbers the videos of a page. The app names them after the tab anyway.
            self.assertTrue(result['title'].startswith('A film'), result)
            self.assertTrue(result['formats'][0]['url'].endswith('/film-360.mp4'))
            self.assertIn('key=1', Website.cookies[0])
            self.assertIn('error', json.loads(visor_ytdlp.extract(f'http://videos.invalid:{server.server_port}/nothing', Bridge())))
        finally:
            server.shutdown()


if __name__ == '__main__':
    unittest.main()
