"""A headless browser that opens other people's addresses stays on public websites."""
from __future__ import annotations

import asyncio
import glob
import http.server
import os
import socket
import threading

import pytest

from app.services import browser_guard, safe_http
from app.services.browser_guard import NotPublicError, PublicPagesOnly

ADDRESSES = {
    "site.example": ["93.184.216.34"],
    "inside.example": ["10.42.0.7"],
    "both.example": ["93.184.216.34", "10.42.0.7"],
    "2130706433": ["127.0.0.1"],
}


@pytest.fixture
def names(monkeypatch):
    asked = []

    async def resolve(host, _port):
        asked.append(host)
        if host not in ADDRESSES:
            raise socket.gaierror("no such host")
        return ADDRESSES[host]

    monkeypatch.setattr(safe_http, "_resolve_host", resolve)
    return asked


@pytest.mark.parametrize("url, allowed", [
    ("https://site.example/a.png", True),
    ("https://site.example:8443/a.png", True),
    ("data:image/png;base64,AAAA", True),
    ("blob:https://site.example/1", True),
    ("http://inside.example/", False),
    ("http://both.example/", False),
    ("http://2130706433/", False),
    ("http://nowhere.example/", False),
    ("http://localhost:8072/", False),
    ("file:///etc/hosts", False),
    ("ftp://site.example/x", False),
    ("http://[", False),
])
def test_which_addresses_a_page_may_load(names, url, allowed):
    assert asyncio.run(PublicPagesOnly().allows(url)) is allowed


def test_one_lookup_per_host(names):
    guard = PublicPagesOnly()

    async def many():
        for i in range(5):
            await guard.allows(f"https://site.example/{i}.png")

    asyncio.run(many())
    assert names == ["site.example"]


class _Route:
    def __init__(self, url):
        self.request = type("Request", (), {"url": url})()
        self.did = None

    async def continue_(self):
        self.did = "continue"

    async def abort(self, _reason=""):
        self.did = "abort"


class _Response:
    def __init__(self, address):
        self._address = address

    async def server_addr(self):
        if isinstance(self._address, Exception):
            raise self._address
        return self._address


class _Context:
    async def route(self, _pattern, handler):
        self.on_request = handler

    def on(self, event, handler):
        assert event == "response"
        self.on_response = handler


def _capture(*answers):
    """One capture whose page got these answers; raises what check() raises."""
    async def run():
        context = _Context()
        guard = await PublicPagesOnly().attach(context)
        for address in answers:
            context.on_response(_Response(address))
        await guard.check()

    asyncio.run(run())


def test_requests_are_let_through_or_dropped(names, monkeypatch):
    async def run(url):
        context = _Context()
        await PublicPagesOnly().attach(context)
        route = _Route(url)
        await context.on_request(route, route.request)
        return route.did

    assert asyncio.run(run("https://site.example/")) == "continue"
    assert asyncio.run(run("http://inside.example/")) == "abort"

    async def broken(_self, _url):
        raise RuntimeError("lookup broke")

    monkeypatch.setattr(PublicPagesOnly, "allows", broken)
    assert asyncio.run(run("https://site.example/")) == "abort"


def test_an_answer_from_inside_drops_the_capture():
    _capture({"ipAddress": "93.184.216.34", "port": 443}, None, RuntimeError("page closed"))
    _capture({"ipAddress": "[2606:2800:220:1:248:1893:25c8:1946]", "port": 443})
    for inside in ("10.42.0.7", "127.0.0.1", "169.254.169.254", "[::1]", "::ffff:10.0.0.1"):
        with pytest.raises(NotPublicError):
            _capture({"ipAddress": "93.184.216.34", "port": 443}, {"ipAddress": inside, "port": 80})


# ── with a real browser: a redirect never reaches the request check ──────────

def _browser_path():
    for pattern in ("~/Library/Caches/ms-playwright/chromium_headless_shell-*/*/chrome-headless-shell",
                    "~/.cache/ms-playwright/chromium_headless_shell-*/*/headless_shell",
                    "~/.cache/ms-playwright/chromium_headless_shell-*/*/chrome-headless-shell"):
        found = sorted(glob.glob(os.path.expanduser(pattern)))
        if found:
            return found[-1]
    return None


def _serve(address, family, reply):
    class Handler(http.server.BaseHTTPRequestHandler):
        def do_GET(self):
            seen.append(self.path)
            status, headers, body = reply(self.path)
            self.send_response(status)
            for name, value in headers.items():
                self.send_header(name, value)
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def log_message(self, *_args):
            pass

    seen = []
    server_class = type("Server", (http.server.ThreadingHTTPServer,), {"address_family": family})
    server = server_class((address, 0), Handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    return server, seen


@pytest.mark.parametrize("page, dropped, inside_seen", [
    ("<h1>hello</h1><img src='/ok.png'>", False, 0),
    ("<h1>hello</h1><img src='/moved'>", True, 1),
    ("<h1>hello</h1><iframe src='{inside}/direct'></iframe>", False, 0),
])
def test_real_browser(monkeypatch, page, dropped, inside_seen):
    playwright = pytest.importorskip("playwright.async_api")
    path = _browser_path()
    if not path:
        pytest.skip("no browser installed")
    try:
        inside, seen = _serve("::1", socket.AF_INET6, lambda _path: (200, {"Content-Type": "text/html"}, b"inside"))
    except OSError:
        pytest.skip("no IPv6 loopback here")
    inside_url = f"http://[::1]:{inside.server_address[1]}"

    def reply(where):
        if where == "/moved":
            return 302, {"Location": inside_url + "/secret"}, b""
        if where == "/":
            return 200, {"Content-Type": "text/html"}, page.format(inside=inside_url).encode()
        return 200, {"Content-Type": "image/png"}, b""

    public, _ = _serve("127.0.0.1", socket.AF_INET, reply)
    # 127.0.0.1 plays the public website, ::1 the service on the inside.
    monkeypatch.setattr(safe_http, "is_public_address", lambda ip: ip == "127.0.0.1")

    async def run():
        async with playwright.async_playwright() as pw:
            browser = await pw.chromium.launch(headless=True, executable_path=path)
            try:
                context = await browser.new_context()
                guard = await browser_guard.PublicPagesOnly().attach(context)
                tab = await context.new_page()
                await tab.goto(f"http://127.0.0.1:{public.server_address[1]}/", wait_until="load")
                await guard.check()
            finally:
                await browser.close()

    try:
        if dropped:
            with pytest.raises(NotPublicError):
                asyncio.run(run())
        else:
            asyncio.run(run())
        assert len(seen) == inside_seen
    finally:
        public.shutdown()
        inside.shutdown()
