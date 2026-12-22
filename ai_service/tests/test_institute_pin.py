"""The institute a signed-in caller names must be one they belong to."""
from __future__ import annotations

import asyncio
from types import SimpleNamespace

import pytest
from fastapi import HTTPException

from app.core import security
from app.routers import credits, knowledge_base
from app.schemas.auth import CustomUserDetails, PinnedPrincipal

SETTINGS = SimpleNamespace()


@pytest.fixture
def token(monkeypatch):
    """What the caller's token says; is_root_user is on, as it is for ordinary accounts."""
    claims = {"user": "u-1", "fullname": "Asha", "authorities": {"inst-1": {"roles": ["STUDENT"], "permissions": []}}}

    async def verified(_header, client_id, _settings, **_options):
        return CustomUserDetails(username="asha", user_id="u-1", institute_id=client_id, is_root_user=True)

    monkeypatch.setattr(security, "_verify_and_fetch_user", verified)
    monkeypatch.setattr(security, "_decode_jwt_token", lambda _token, _settings: claims)
    monkeypatch.setattr(security, "is_platform_staff", lambda user: user["user_id"] == "u-platform")
    monkeypatch.setattr(security, "_is_enrolled_in", lambda _user, _institute: False)
    return claims


def _pin(institute):
    return asyncio.run(security.resolve_pinned_principal("t", institute, SETTINGS))


def test_the_root_flag_does_not_open_another_institute(token):
    assert _pin("inst-1").roles == ["STUDENT"]
    with pytest.raises(HTTPException) as refused:
        _pin("inst-2")
    assert refused.value.status_code == 403


def test_platform_staff_pass_with_no_roles(token, monkeypatch):
    monkeypatch.setattr(security, "is_platform_staff", lambda user: user["user_id"] == "u-1")
    principal = _pin("inst-2")
    assert principal.institute_id == "inst-2" and principal.roles == [] and principal.permissions == []


def test_a_learner_enrolled_after_signing_in_passes_with_no_roles(token, monkeypatch):
    monkeypatch.setattr(security, "_is_enrolled_in", lambda user, institute: (user, institute) == ("u-1", "inst-2"))
    principal = _pin("inst-2")
    assert principal.institute_id == "inst-2" and principal.roles == [] and principal.permissions == []
    with pytest.raises(HTTPException) as refused:
        _pin("inst-3")
    assert refused.value.status_code == 403


def test_an_enrolment_that_cannot_be_read_is_no_enrolment(monkeypatch):
    import app.db as database

    def broken():
        raise RuntimeError("no database")

    monkeypatch.setattr(database, "db_session", broken)
    assert security._is_enrolled_in("u-1", "inst-1") is False


# ── knowledge base ───────────────────────────────────────────────────────────

@pytest.mark.parametrize("roles, allowed", [
    (["STUDENT"], False), (["PARENT"], False), ([], False),
    (["TEACHER"], True), (["ADMIN"], True), (["Academic Coordinator"], True), (["STUDENT", "TEACHER"], True),
    (["STUDENT", "COUNSELLOR"], True), (["STUDENT", "PARENT"], False)])
def test_the_knowledge_base_is_for_staff(monkeypatch, roles, allowed):
    async def pinned(_request, _authorization, _settings):
        return PinnedPrincipal(user_id="u-1", institute_id="inst-1", roles=roles, permissions=[], is_root_user=True)

    monkeypatch.setattr(knowledge_base, "get_pinned_principal", pinned)
    monkeypatch.setattr(knowledge_base, "is_platform_staff", lambda _user: False)

    def caller():
        return asyncio.run(knowledge_base.get_caller(
            request=SimpleNamespace(headers={}, url=SimpleNamespace(path="/x"), method="GET"),
            x_institute_key=None, x_internal_service_token=None, authorization="Bearer t", settings=SETTINGS))

    if allowed:
        assert caller().institute_id == "inst-1"
    else:
        with pytest.raises(HTTPException) as refused:
            caller()
        assert refused.value.status_code == 403


# ── credit usage ─────────────────────────────────────────────────────────────

@pytest.mark.parametrize("roles, allowed", [({"STUDENT"}, False), (None, False), ({"ADMIN"}, True), ({"TEACHER"}, True),
                                            ({"STUDENT", "EVALUATOR"}, True)])
def test_everyones_usage_is_for_staff_of_that_institute(monkeypatch, roles, allowed):
    monkeypatch.setattr(credits, "jwt_institute_roles", lambda _authorization, institute: roles if institute == "inst-1" else None)
    monkeypatch.setattr(credits, "is_platform_staff", lambda _user: False)
    user = SimpleNamespace(user_id="u-1", is_root_user=True, institute_id="inst-1")
    assert credits._may_see_everyones_usage(user, "Bearer t", "inst-1") is allowed
    assert credits._may_see_everyones_usage(user, "Bearer t", "inst-2") is False
