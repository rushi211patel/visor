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
    def test_javascript_gives_back_what_it_printed_without_the_player(self):
        script = 'console.log(JSON.stringify({ type: "result", responses: [1], preprocessed_player: "large" }));'
        self.assertEqual({'type': 'result', 'responses': [1]}, json.loads(Bridge().solve(visor_ytdlp.for_sandbox(script))))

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
