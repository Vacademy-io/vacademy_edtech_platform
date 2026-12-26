"""Group AI class: the room server's own API (`group/room_admin.py`), used to
shut a class's room once the class is over. The room server is stood in for
by a handler; nothing goes over the network."""
import json
import time

import httpx
import jwt
import pytest

from app.services.tutor.group import room_admin, tokens

SERVER = tokens.RoomServer(url="wss://rtc.example", api_key="key", api_secret="s" * 40)


def _client(handler):
    return httpx.AsyncClient(transport=httpx.MockTransport(handler))


def test_the_api_is_asked_where_the_rooms_are():
    assert room_admin.api_base("wss://rtc.example") == "https://rtc.example"
    assert room_admin.api_base("wss://rtc.example:7443/") == "https://rtc.example:7443"
    assert room_admin.api_base("ws://127.0.0.1:7880") == "http://127.0.0.1:7880"
    assert room_admin.api_base(" https://rtc.example/ ") == "https://rtc.example"


@pytest.mark.asyncio
async def test_closing_a_room_asks_the_room_server_with_a_pass_that_opens_no_room():
    seen = []

    def handler(request):
        seen.append(request)
        return httpx.Response(200, json={})
    async with _client(handler) as c:
        assert await room_admin.delete_room(SERVER, "cls_abc", client=c) is True
    (req,) = seen
    assert req.method == "POST" and str(req.url) == "https://rtc.example/twirp/livekit.RoomService/DeleteRoom"
    assert json.loads(req.content) == {"room": "cls_abc"} and req.headers["content-type"] == "application/json"
    kind, _, token = req.headers["authorization"].partition(" ")
    claims = jwt.decode(token, SERVER.api_secret, algorithms=["HS256"])
    assert kind == "Bearer" and claims["iss"] == "key"
    # it may close rooms; it is nobody's seat, joins nothing, and is good for a minute
    assert claims["video"] == {"roomCreate": True} and "sub" not in claims
    assert 0 < claims["exp"] - time.time() <= room_admin.API_TOKEN_TTL_SECONDS
    assert claims["nbf"] <= time.time()


@pytest.mark.asyncio
async def test_a_room_that_is_already_gone_counts_as_closed_and_anything_else_is_reported_not_raised(caplog):
    answers = [
        (httpx.Response(404, json={"code": "not_found", "msg": "requested room does not exist"}), True),
        (httpx.Response(401, json={"code": "unauthenticated", "msg": "invalid token"}), False),
        (httpx.Response(403, json={"code": "permission_denied", "msg": "missing roomCreate"}), False),
        (httpx.Response(500, text="boom"), False),
        (httpx.Response(404, text="<html>no such page</html>"), False),       # a proxy's 404 is not the room server's
        (httpx.Response(404, json=["not", "an", "object"]), False),
        (httpx.Response(500, json={"code": "not_found", "msg": "?"}), False),  # only a plain "no such room" counts
        (httpx.Response(200, json={"code": "internal"}), True),
    ]
    for response, expected in answers:
        async with _client(lambda request, response=response: response) as c:
            assert await room_admin.delete_room(SERVER, "cls_abc", client=c) is expected, response

    def unreachable(request):
        raise httpx.ConnectError("no route to host")
    async with _client(unreachable) as c:
        assert await room_admin.delete_room(SERVER, "cls_abc", client=c) is False
    # the key that signs passes is never written to the log
    assert SERVER.api_secret not in caplog.text and "Bearer" not in caplog.text


@pytest.mark.asyncio
async def test_without_a_client_of_its_own_it_makes_one(monkeypatch):
    made, seen = [], []
    real = httpx.AsyncClient

    def handler(request):
        seen.append(request)
        return httpx.Response(200, json={})

    def client(**kw):
        made.append(real(transport=httpx.MockTransport(handler), **kw))
        return made[-1]
    monkeypatch.setattr(room_admin.httpx, "AsyncClient", client)
    assert await room_admin.delete_room(SERVER, "cls_abc") is True
    # the same request as with a client that was handed in, and the client it made is closed again
    (req,), (own,) = seen, made
    assert str(req.url) == "https://rtc.example/twirp/livekit.RoomService/DeleteRoom"
    assert json.loads(req.content) == {"room": "cls_abc"} and req.headers["authorization"].startswith("Bearer ")
    assert req.extensions["timeout"]["read"] == room_admin.API_TIMEOUT_SECONDS and own.is_closed


@pytest.mark.asyncio
async def test_a_seat_may_send_its_microphone_and_nothing_else_and_only_in_its_own_room():
    seen, status = [], [200]

    def handler(request):
        seen.append(request)
        return httpx.Response(status[0], json={})
    async with _client(handler) as c:
        assert await room_admin.allow_voice(SERVER, "cls_abc", "u_1", True, client=c) is True
        assert await room_admin.allow_voice(SERVER, "cls_abc", "u_1", False, client=c) is True
        status[0] = 403
        assert await room_admin.allow_voice(SERVER, "cls_abc", "u_1", True, client=c) is False
    assert str(seen[0].url) == "https://rtc.example/twirp/livekit.RoomService/UpdateParticipant"
    opened, closed = json.loads(seen[0].content), json.loads(seen[1].content)
    assert (opened["room"], opened["identity"]) == ("cls_abc", "u_1")
    assert opened["permission"] == {"canSubscribe": True, "canPublishData": True, "canPublish": True,
                                    "canPublishSources": ["MICROPHONE"]}
    assert closed["permission"] == {"canSubscribe": True, "canPublishData": True, "canPublish": False}
    claims = jwt.decode(seen[0].headers["authorization"].split(" ")[1], SERVER.api_secret, algorithms=["HS256"])
    assert claims["video"] == {"roomAdmin": True, "room": "cls_abc"} and "sub" not in claims

    def broken(_request):
        raise httpx.ConnectError("down")
    async with _client(broken) as c:
        assert await room_admin.allow_voice(SERVER, "cls_abc", "u_1", True, client=c) is False
