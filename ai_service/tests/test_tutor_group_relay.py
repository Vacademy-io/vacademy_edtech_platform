"""The relay's credentials: shared, short on patience, and never in the way of joining."""
import asyncio

import httpx
import pytest

from app.services.tutor.group import relay

GOOD = {"iceServers": [{"urls": ["stun:stun.cloudflare.com:3478", "stun:stun.cloudflare.com:53"]},
                       {"urls": ["turn:turn.cloudflare.com:3478?transport=udp", "turn:turn.cloudflare.com:53?transport=udp",
                                 "turns:turn.cloudflare.com:5349?transport=tcp", "turns:turn.cloudflare.com:443?transport=tcp"],
                        "username": "u", "credential": "c"}]}


@pytest.fixture
def cloud(monkeypatch):
    monkeypatch.setenv("TURN_KEY_ID", "k")
    monkeypatch.setenv("TURN_KEY_SECRET", "s")
    monkeypatch.setattr(relay, "_ask_again_at", 0.0)
    monkeypatch.setattr(relay, "_good_until", 0.0)
    monkeypatch.setattr(relay, "_servers", [])
    monkeypatch.setattr(relay, "_asking", None)
    asked = []
    answer = {"status": 201, "json": GOOD}

    async def handle(request):
        asked.append(request)
        await asyncio.sleep(answer.get("takes", 0.01))
        if answer.get("raise"):
            raise httpx.ConnectTimeout("slow")
        return httpx.Response(answer["status"], json=answer["json"])

    real = httpx.AsyncClient
    monkeypatch.setattr(relay.httpx, "AsyncClient", lambda **kw: real(transport=httpx.MockTransport(handle), **kw))
    return asked, answer


def test_a_class_that_comes_in_together_asks_once(cloud):
    asked, _ = cloud

    async def go():
        return await asyncio.gather(*(relay.ice_servers() for _ in range(50)))
    got = asyncio.run(go())
    assert len(asked) == 1 and asked[0].headers["authorization"] == "Bearer s" and "/keys/k/" in str(asked[0].url)
    assert all(g == got[0] for g in got)
    # Browsers wait long on port 53: those are left out, the rest is kept.
    assert got[0][1]["urls"] == ["turn:turn.cloudflare.com:3478?transport=udp", "turns:turn.cloudflare.com:5349?transport=tcp",
                                 "turns:turn.cloudflare.com:443?transport=tcp"]
    assert got[0][0] == {"urls": ["stun:stun.cloudflare.com:3478"]} and got[0][1]["credential"] == "c"


@pytest.mark.parametrize("bad", [{"raise": True}, {"status": 401, "json": {}}, {"status": 201, "json": {"iceServers": "x"}},
                                 {"status": 201, "json": {"iceServers": [{"urls": "turn:a"}]}}, {"status": 201, "json": []}])
def test_no_answer_is_no_relay_and_is_not_asked_for_again_at_once(cloud, bad):
    asked, answer = cloud
    answer.update(bad)

    async def go():
        return [await relay.ice_servers(), await relay.ice_servers()]
    assert asyncio.run(go()) == [[], []] and len(asked) == 1


def test_without_a_key_nothing_is_asked(cloud, monkeypatch):
    monkeypatch.delenv("TURN_KEY_SECRET")
    assert asyncio.run(relay.ice_servers()) == [] and cloud[0] == []


def test_a_slow_answer_holds_nobody_up_and_is_there_for_the_next(cloud, monkeypatch):
    asked, answer = cloud
    answer["takes"] = 0.2
    monkeypatch.setattr(relay, "WAIT_SECONDS", 0.05)

    async def go():
        first = await relay.ice_servers()
        await asyncio.sleep(0.25)
        return first, await relay.ice_servers()
    first, second = asyncio.run(go())
    assert first == [] and second and len(asked) == 1


def test_asked_for_at_the_door_and_kept_when_a_later_question_fails(cloud, monkeypatch):
    asked, answer = cloud

    async def go():
        relay.warm()
        relay.warm()
        await asyncio.sleep(0.05)
        first = await relay.ice_servers()
        answer["raise"] = True
        monkeypatch.setattr(relay, "_ask_again_at", 0.0)
        at_once = await relay.ice_servers()            # given the ones there are, while new ones are asked for
        await asyncio.sleep(0.05)
        kept = await relay.ice_servers()
        monkeypatch.setattr(relay, "_good_until", 0.0)
        return first, at_once, kept, await relay.ice_servers()
    first, at_once, kept, old = asyncio.run(go())
    assert first and first == at_once == kept and old == [] and len(asked) == 2
