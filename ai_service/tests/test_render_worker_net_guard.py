"""The render worker downloads from public addresses only, and keeps its key to itself."""
from __future__ import annotations

import http.client
import http.server
import importlib.util
import io
import os
import re
import socket
import threading
import urllib.error

import pytest

WORKER = os.path.join(os.path.dirname(__file__), "..", "render_worker")


@pytest.fixture
def guard():
    spec = importlib.util.spec_from_file_location("render_worker_net_guard", os.path.join(WORKER, "net_guard.py"))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


@pytest.mark.parametrize("address, public", [
    ("93.184.216.34", True), ("2606:2800:220:1:248:1893:25c8:1946", True),
    ("127.0.0.1", False), ("10.42.0.7", False), ("172.16.0.1", False), ("192.168.1.1", False), ("169.254.169.254", False),
    ("100.64.0.1", False), ("0.0.0.0", False), ("224.0.0.1", False), ("::1", False), ("fe80::1%eth0", False), ("fd00::1", False),
    ("::ffff:10.0.0.1", False), ("64:ff9b::a00:1", False), ("not an address", False)])
def test_public_addresses(guard, address, public):
    assert guard.is_public_address(address) is public


def test_every_address_of_a_host_must_be_public(guard, monkeypatch):
    def answers(*addresses):
        monkeypatch.setattr(guard.socket, "getaddrinfo", lambda *_a, **_k: [(0, 0, 0, "", (a, 80)) for a in addresses])

    answers("93.184.216.34", "93.184.216.34")
    assert guard.public_addresses("site.example", 80) == ["93.184.216.34"]
    for mixed in (["93.184.216.34", "10.0.0.1"], ["10.0.0.1"], []):
        answers(*mixed)
        with pytest.raises(guard.NotPublicError):
            guard.public_addresses("site.example", 80)


@pytest.mark.parametrize("url", ["http://127.0.0.1:1/x", "http://localhost:1/x", "http://[::1]:1/x", "https://10.0.0.1/x",
                                 "file:///etc/hosts", "ftp://127.0.0.1/x", "data:text/plain,x"])
def test_other_addresses_are_not_opened(guard, url):
    with pytest.raises(urllib.error.URLError):
        guard.open_public(url, timeout=2)


def test_a_redirect_is_checked_like_the_first_address(guard, monkeypatch):
    seen = []

    class Handler(http.server.BaseHTTPRequestHandler):
        def do_GET(self):
            seen.append(self.path)
            if self.path == "/moved":
                self.send_response(302)
                self.send_header("Location", f"http://inside.example:{port}/secret")
                self.end_headers()
                return
            self.send_response(200)
            self.end_headers()
            self.wfile.write(b"file")

        def log_message(self, *_args):
            pass

    server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    port = server.server_address[1]
    threading.Thread(target=server.serve_forever, daemon=True).start()

    def lookup(host, want, **_kwargs):
        if host == "site.example":
            return [(socket.AF_INET, socket.SOCK_STREAM, 6, "", ("127.0.0.1", want))]
        return [(socket.AF_INET, socket.SOCK_STREAM, 6, "", ("10.0.0.1", want))]

    real_connect = socket.create_connection
    monkeypatch.setattr(guard.socket, "getaddrinfo", lookup)
    monkeypatch.setattr(guard.socket, "create_connection", lambda address, *a: _dial(address, real_connect, lookup, *a))
    monkeypatch.setattr(guard, "is_public_address", lambda ip: ip == "127.0.0.1")  # plays the public website
    try:
        with guard.open_public(f"http://site.example:{port}/ok", timeout=3) as response:
            assert response.read() == b"file"
        with pytest.raises(urllib.error.URLError):
            guard.open_public(f"http://site.example:{port}/moved", timeout=3)
        assert seen == ["/ok", "/moved"]
    finally:
        server.shutdown()


def _dial(address, _real, _lookup, timeout=None, source_address=None):
    plug = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    plug.settimeout(timeout)
    plug.connect(address)
    return plug


# ── callbacks ────────────────────────────────────────────────────────────────

OURS = "https://backend-stage.vacademy.io/ai-service/external/video/v1/render-callback/video-1"


@pytest.mark.parametrize("url, with_key", [
    (OURS, True),
    ("https://backend-stage.vacademy.io/admin-core-service/live-sessions/transcription/callback?token=t", False),
    ("https://partner.example/external/video/v1/render-callback/video-1", False),
    ("https://backend-stage.vacademy.io.partner.example/external/video/v1/render-callback/video-1", False),
    ("https://backend-stage.vacademy.io@partner.example/external/video/v1/render-callback/video-1", False),
    ("https://partner.example/?next=" + OURS, False),
    ("http://backend-stage.vacademy.io/ai-service/external/video/v1/render-callback/video-1", False),
    ("https://backend-stage.vacademy.io:8443/ai-service/external/video/v1/render-callback/video-1", False)])
def test_only_our_own_callback_gets_the_key(guard, url, with_key):
    assert guard.callback_headers(url, "k") == ({"X-Render-Key": "k"} if with_key else {})
    assert guard.callback_headers(url, "") == {}


def test_callbacks_go_to_public_addresses(guard):
    for url in ("http://127.0.0.1/x", "http://render-worker:8090/jobs", "ftp://site.example/x", "nonsense"):
        with pytest.raises(OSError):
            guard.check_callback(url)


def test_log_lines_carry_no_query(guard):
    assert guard.without_query("https://a.example/cb?token=secret") == "https://a.example/cb"


def _answer(raw: bytes) -> http.client.HTTPResponse:
    class Connection:
        def makefile(self, *_args, **_kwargs):
            return io.BytesIO(raw)

    response = http.client.HTTPResponse(Connection())
    response.begin()
    return response


def test_a_download_that_ends_early_is_an_error(guard):
    whole = io.BytesIO()
    guard.save_all(_answer(b"HTTP/1.1 200 OK\r\nContent-Length: 6\r\n\r\nabcdef"), whole, chunk=4)
    assert whole.getvalue() == b"abcdef"
    no_length = io.BytesIO()
    guard.save_all(_answer(b"HTTP/1.1 200 OK\r\n\r\nabcdef"), no_length, chunk=4)
    assert no_length.getvalue() == b"abcdef"
    for cut_off in (b"HTTP/1.1 200 OK\r\nContent-Length: 60\r\n\r\nabcdef",
                    b"HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n9\r\nabcdef"):
        with pytest.raises(http.client.IncompleteRead):
            guard.save_all(_answer(cut_off), io.BytesIO(), chunk=4)


def test_the_worker_has_no_other_way_to_download():
    for folder, _dirs, names in os.walk(WORKER):
        if os.sep + ".build" in folder:
            continue
        for name in names:
            if name.endswith(".py") and name != "net_guard.py":
                source = open(os.path.join(folder, name), encoding="utf-8").read()
                assert not re.search(r"\burlopen\(|\burlretrieve\(|requests\.get\(|follow_redirects=True", source), name


def test_the_image_contains_the_guard():
    with open(os.path.join(WORKER, "build.sh"), encoding="utf-8") as script:
        assert 'cp "$SCRIPT_DIR/net_guard.py" "$BUILD_DIR/"' in script.read()
