"""Run the real UI against deterministic, in-browser session API fixtures."""
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
import json
import os
import shutil
import subprocess
import sys
import threading

HERE = Path(__file__).resolve().parent
RESOURCES = HERE.parents[1] / "main/resources"
STATIC = RESOURCES / "META-INF/resources/spring-agent-kit"
RUN = HERE.parents[3] / ".run"
CHROME = (os.environ.get("CHROME_BIN") or shutil.which("google-chrome") or shutil.which("chromium")
          or "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome")


def fixture(legacy=False, route=None):
    html = (RESOURCES / "templates/spring-agent-kit/index.html").read_text()
    html = html.replace('id="sak-app"', 'id="sak-app" data-api="/agent/api/chat"')
    html = html.replace('name="csrf"', 'name="csrf" data-header="X-CSRF" content="fixture"')
    html = html.replace('<button th:each="item : ${suggestions}" th:text="${item}"></button>', '')
    html = html.replace('</head>', '<style>' + (STATIC / "agent.css").read_text() + '</style></head>')
    scripts = [HERE / "mock.js", STATIC / "agent.js", HERE / "verify.js"]
    config = ''
    if route:
        config = '<script>window.__ROUTE_TEST__=' + json.dumps(route) + ';</script>'
    if legacy:
        html = html.split('<body>')[0] + """<body>
          <div id="sak-app" class="sak-shell" data-api="/agent/api/chat">
            <header><span id="sak-status"></span></header>
            <main id="sak-messages"><div id="sak-welcome"></div></main>
            <form id="sak-form"><textarea id="sak-input"></textarea><button id="sak-send"></button></form>
          </div></body></html>"""
        scripts = [STATIC / "agent.js", HERE / "legacy.js"]
    html = html.replace('</body>', config + ''.join(
        '<script>' + path.read_text() + '</script>' for path in scripts) + '</body>')
    RUN.mkdir(exist_ok=True)
    target = RUN / ("legacy-ui-test.html" if legacy else "ui-test.html")
    target.write_text(html)
    return html


def serve(html):
    body = html.encode()
    class Handler(BaseHTTPRequestHandler):
        def do_GET(self):
            if self.path.split('?', 1)[0] == '/favicon.ico':
                self.send_response(204)
                self.end_headers()
                return
            self.send_response(200)
            self.send_header('Content-Type', 'text/html; charset=utf-8')
            self.send_header('Content-Length', str(len(body)))
            self.end_headers()
            self.wfile.write(body)
        def log_message(self, *args):
            pass
    server = ThreadingHTTPServer(('127.0.0.1', 0), Handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    return server, f'http://127.0.0.1:{server.server_address[1]}'


def check(url, width, height):
    result = subprocess.run([CHROME, '--headless', '--no-first-run', '--disable-background-networking',
                             '--user-data-dir=' + str(RUN / 'ui-test-profile'),
                             f'--window-size={width},{height}', '--virtual-time-budget=5000',
                             '--dump-dom', url], capture_output=True, text=True, timeout=30)
    if result.returncode or '<body data-test="passed">' not in result.stdout:
        print(result.stderr[-1000:], file=sys.stderr)
        print(result.stdout.partition('<body')[2][:500], file=sys.stderr)
        raise SystemExit(f'UI regression at {width}x{height}')
    print(f'UI checks passed at {width}x{height}')


def run(html, path, width, height):
    server, base = serve(html)
    try:
        check(base + path, width, height)
    finally:
        server.shutdown()
        server.server_close()


if __name__ == '__main__':
    session = '00000000-0000-0000-0000-000000000001'
    html = fixture()
    for width, height in ((1280, 800), (390, 844)):
        run(html, '/agent', width, height)
    for route, path in (('direct', '/agent/c/' + session), ('legacy', '/agent#' + session)):
        route_html = fixture(route=route)
        for width, height in ((1280, 800), (390, 844)):
            run(route_html, path, width, height)
    run(fixture(legacy=True), '/agent', 1024, 768)
