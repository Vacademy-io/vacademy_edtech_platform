"""A connection renews with a login of its own, not the browser's."""
import base64
import json
import os
from types import SimpleNamespace

import httpx
import pytest

os.environ.setdefault("DATABASE_URL", "sqlite://")

from app.mcp import principal, server  # noqa: E402

pytestmark = pytest.mark.asyncio  # also runs without asyncio_mode=auto


def jwt(**claims):
    body = base64.urlsafe_b64encode(json.dumps({"exp": 4_000_000_000, **claims}).encode()).decode().rstrip("=")
    return f"h.{body}.s"


SHARED, OWN = jwt(), jwt(own=True)


class Repo:
    def __init__(self):
        self.calls = []

    def update_platform_login(self, *a):
        self.calls.append(("login", *a))

    def update_platform_access_token(self, *a):
        self.calls.append(("access", *a))


@pytest.fixture
def auth(monkeypatch):
    sent = SimpleNamespace(bodies=[], answer=httpx.Response(200, json={"accessToken": "A", "refreshToken": OWN}))

    class Client:
        def __init__(self, **_):
            pass

        async def __aenter__(self):
            return self

        async def __aexit__(self, *_):
            return False

        async def post(self, url, json):
            sent.bodies.append(json)
            return sent.answer

    monkeypatch.setattr(principal.httpx, "AsyncClient", Client)
    return sent


def grant(refresh):
    return SimpleNamespace(token_hash="hash", pair_id="pair", platform_refresh_token=refresh)


SETTINGS = SimpleNamespace(auth_service_base_url="http://auth")


async def test_which_tokens_are_shared():
    assert principal.shares_a_login(SHARED) is True
    assert principal.shares_a_login(OWN) is False
    for odd in (None, "", "opaque", "a.%%%.c", "a.W10.c"):
        assert principal.shares_a_login(odd) is False


async def test_a_shared_login_is_swapped_for_an_own_one_once(auth):
    repo = Repo()
    assert await server._renew_platform_token(grant(SHARED), repo, SETTINGS) == "A"
    assert auth.bodies == [{"token": SHARED, "separate": True}]
    assert repo.calls == [("login", "pair", "A", OWN)]


async def test_an_own_login_is_renewed_in_place(auth):
    repo = Repo()
    assert await server._renew_platform_token(grant(OWN), repo, SETTINGS) == "A"
    assert auth.bodies == [{"token": OWN}]
    assert repo.calls == [("access", "hash", "A")]


async def test_a_refused_login_is_over(auth):
    auth.answer = httpx.Response(403)
    for refresh in (SHARED, OWN):
        repo = Repo()
        assert await server._renew_platform_token(grant(refresh), repo, SETTINGS) is None
        assert repo.calls == []


async def test_without_a_separate_login_the_given_token_stays(auth):
    auth.answer = httpx.Response(200, json={"accessToken": "A"})
    assert await principal.own_platform_login(SHARED, SETTINGS) == ("A", SHARED)
