"""
Downloads and callbacks for addresses that arrive in a request.

The worker runs next to our other services, so an address it is handed may only
lead to a public website or bucket. Every connection (the first one and each
redirect) goes to a host whose addresses are all public, and to the very address
that was checked. Only http and https are opened: no files, no ftp.

Our storage buckets are reached through boto3 where the caller knows them; this
is the way for everything else.
"""
from __future__ import annotations

import http.client
import ipaddress
import os
import socket
import ssl
import urllib.request
from typing import Dict, List, Union
from urllib.parse import urlsplit

#: The one place the worker's own key is sent back to: the AI service's render callback.
CALLBACK_KEY_HOST = os.environ.get("RENDER_CALLBACK_HOST", "backend-stage.vacademy.io").strip().lower()
CALLBACK_KEY_PATH = "/external/video/v1/render-callback/"

#: Shared address space (carrier NAT), which `is_global` alone does not rule out everywhere.
_ALSO_PRIVATE = (ipaddress.ip_network("100.64.0.0/10"), ipaddress.ip_network("64:ff9b::/96"))


class NotPublicError(OSError):
    """The address does not lead to a public website."""


def is_public_address(text: str) -> bool:
    try:
        ip = ipaddress.ip_address(str(text).split("%", 1)[0])
    except ValueError:
        return False
    if isinstance(ip, ipaddress.IPv6Address):
        inner = ip.ipv4_mapped or ip.sixtofour or (ip.teredo[1] if ip.teredo else None)
        if inner is not None and not is_public_address(str(inner)):
            return False
    if ip.is_multicast or ip.is_unspecified or ip.is_reserved or ip.is_loopback or ip.is_link_local:
        return False
    if any(ip.version == net.version and ip in net for net in _ALSO_PRIVATE):
        return False
    return ip.is_global


def public_addresses(host: str, port: int) -> List[str]:
    """Every address of the host; raises unless all of them are public."""
    found: List[str] = []
    for info in socket.getaddrinfo(host, port, type=socket.SOCK_STREAM):
        if info[4][0] not in found:
            found.append(info[4][0])
    if not found or not all(is_public_address(a) for a in found):
        raise NotPublicError(f"'{host}' is not a public address")
    return found


def _connect(host: str, port: int, timeout, source_address):
    problem: OSError = NotPublicError(f"'{host}' has no address")
    for address in public_addresses(host, port):
        try:
            return socket.create_connection((address, port), timeout, source_address)
        except OSError as exc:
            problem = exc
    raise problem


class _Http(http.client.HTTPConnection):
    def connect(self) -> None:
        self.sock = _connect(self.host, self.port, self.timeout, self.source_address)


class _Https(http.client.HTTPSConnection):
    def connect(self) -> None:
        plain = _connect(self.host, self.port, self.timeout, self.source_address)
        self.sock = self._context.wrap_socket(plain, server_hostname=self.host)


class _HttpHandler(urllib.request.HTTPHandler):
    def http_open(self, req):
        return self.do_open(_Http, req)


class _HttpsHandler(urllib.request.HTTPSHandler):
    def __init__(self) -> None:
        self._tls = ssl.create_default_context()
        super().__init__(context=self._tls)

    def https_open(self, req):
        return self.do_open(_Https, req, context=self._tls)


def _build_opener() -> urllib.request.OpenerDirector:
    opener = urllib.request.OpenerDirector()
    for handler in (_HttpHandler(), _HttpsHandler(), urllib.request.HTTPDefaultErrorHandler(),
                    urllib.request.HTTPRedirectHandler(), urllib.request.HTTPErrorProcessor(),
                    urllib.request.UnknownHandler()):
        opener.add_handler(handler)
    return opener


_opener = _build_opener()


def open_public(request: Union[str, urllib.request.Request], timeout: float):
    """`urllib.request.urlopen` for public http(s) addresses only."""
    return _opener.open(request, timeout=timeout)


def save_all(response, out, chunk: int = 1 << 16) -> None:
    """Writes the whole answer to `out`. Raises when the connection ended before all of it
    arrived: reading in pieces would otherwise just stop there, and leave a shorter file."""
    while part := response.read(chunk):
        out.write(part)
    if response.length:
        raise http.client.IncompleteRead(b"", response.length)


def callback_headers(url: str, key: str) -> Dict[str, str]:
    """The worker's key, but only for our own render callback: others get no key."""
    parts = urlsplit(url)
    ours = (parts.scheme == "https" and (parts.hostname or "").lower() == CALLBACK_KEY_HOST
            and parts.port in (None, 443) and CALLBACK_KEY_PATH in parts.path)
    return {"X-Render-Key": key} if key and ours else {}


def check_callback(url: str) -> None:
    """Raises unless the callback address is a public http(s) one."""
    parts = urlsplit(url)
    if parts.scheme not in ("http", "https") or not parts.hostname:
        raise NotPublicError("not an http(s) address")
    public_addresses(parts.hostname, parts.port or (443 if parts.scheme == "https" else 80))


def without_query(url: str) -> str:
    """The address for a log line: a query string can carry a caller's token."""
    return url.split("?", 1)[0]
