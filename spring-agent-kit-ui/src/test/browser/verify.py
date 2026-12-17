"""Run the real UI against deterministic, in-browser session API fixtures."""
from pathlib import Path
import os
import shutil
import subprocess
import sys

HERE = Path(__file__).resolve().parent
RESOURCES = HERE.parents[1] / "main/resources"
STATIC = RESOURCES / "META-INF/resources/spring-agent-kit"
RUN = HERE.parents[3] / ".run"
CHROME = (os.environ.get("CHROME_BIN") or shutil.which("google-chrome") or shutil.which("chromium")
          or "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome")


def fixture(legacy=False):
    html = (RESOURCES / "templates/spring-agent-kit/index.html").read_text()
    html = html.replace('id="sak-app"', 'id="sak-app" data-api="/agent/api/chat"')
    html = html.replace('name="csrf"', 'name="csrf" data-header="X-CSRF" content="fixture"')
    html = html.replace('<button th:each="item : ${suggestions}" th:text="${item}"></button>', '')
    html = html.replace('</head>', '<style>' + (STATIC / "agent.css").read_text() + '</style></head>')
    scripts = [HERE / "mock.js", STATIC / "agent.js", HERE / "verify.js"]
    if legacy:
        html = html.split('<body>')[0] + """<body>
          <div id="sak-app" class="sak-shell" data-api="/agent/api/chat">
            <header><span id="sak-status"></span></header>
            <main id="sak-messages"><div id="sak-welcome"></div></main>
            <form id="sak-form"><textarea id="sak-input"></textarea><button id="sak-send"></button></form>
          </div></body></html>"""
        scripts = [STATIC / "agent.js", HERE / "legacy.js"]
    html = html.replace('</body>', ''.join('<script>' + path.read_text() + '</script>' for path in scripts) + '</body>')
    RUN.mkdir(exist_ok=True)
    target = RUN / ("legacy-ui-test.html" if legacy else "ui-test.html")
    target.write_text(html)
    return target.as_uri()


def check(url, width, height):
    result = subprocess.run([CHROME, '--headless', '--no-first-run', '--disable-background-networking',
                             '--user-data-dir=' + str(RUN / 'ui-test-profile'),
                             f'--window-size={width},{height}', '--virtual-time-budget=3000',
                             '--dump-dom', url], capture_output=True, text=True, timeout=30)
    if result.returncode or '<body data-test="passed">' not in result.stdout:
        print(result.stderr[-1000:], file=sys.stderr)
        print(result.stdout.partition('<body')[2][:500], file=sys.stderr)
        raise SystemExit(f'UI regression at {width}x{height}')
    print(f'UI checks passed at {width}x{height}')


if __name__ == '__main__':
    url = fixture()
    check(url, 1280, 800)
    check(url, 390, 844)
    check(fixture(legacy=True), 1024, 768)
