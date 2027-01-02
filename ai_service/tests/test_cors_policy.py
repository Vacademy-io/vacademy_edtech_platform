"""Staged origin check in front of the app-wide CORS (app/core/cors_policy.py)."""
import asyncio
import logging
import sys
from pathlib import Path

from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware
from fastapi.testclient import TestClient

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from app.core import cors_policy  # noqa: E402
from app.core.cors_policy import OriginPolicy, StagedCorsMiddleware  # noqa: E402

CUSTOM = "student.example-institute.com"


class FakePolicy(OriginPolicy):
    def __init__(self, allow_localhost=False):
        super().__init__("http://admin-core.test", allow_localhost=allow_localhost)
        self.lookups = 0

    async def row_exists(self, domain, subdomain):
        self.lookups += 1
        return f"{subdomain}.{domain}" == CUSTOM or (subdomain == "*" and domain == CUSTOM)


def _app(mode, policy=None):
    app = FastAPI()

    @app.get("/ai-service/ping")
    def ping():
        return {"ok": True}

    app.add_middleware(CORSMiddleware, allow_origin_regex=".*", allow_credentials=True,
                       allow_methods=["*"], allow_headers=["*"])
    app.add_middleware(StagedCorsMiddleware, policy=policy or FakePolicy(), mode=mode)
    return app


def test_platform_brand_app_and_junk_origins():
    p = FakePolicy()
    assert p.quick_decision("https://dash.vacademy.io") is True
    assert p.quick_decision("https://vacademy.io") is True
    assert p.quick_decision("https://app.voomsales.com") is True
    assert p.quick_decision("https://DASH.vacademy.io.") is True
    assert p.quick_decision("capacitor://localhost") is True
    assert p.quick_decision("https://localhost") is True
    assert p.quick_decision("http://dash.vacademy.io") is False
    assert p.quick_decision("http://localhost:5173") is False
    assert p.quick_decision("null") is False
    assert p.quick_decision("https://user@dash.vacademy.io") is False
    assert p.quick_decision("https://evilvacademy.io") is None
    assert FakePolicy(allow_localhost=True).quick_decision("http://localhost:5173") is True


def test_custom_domains_come_from_the_lookup_and_are_cached():
    p = FakePolicy()
    assert asyncio.run(p.is_allowed(f"https://{CUSTOM}")) is True
    first = p.lookups
    assert asyncio.run(p.is_allowed(f"https://{CUSTOM}")) is True
    assert p.lookups == first
    assert p.quick_decision(f"https://{CUSTOM}") is True
    assert asyncio.run(p.is_allowed("https://vacademy.io.evil.com")) is False


def test_lookup_failure_is_not_read_as_unknown_but_not_trusted_either():
    class Broken(FakePolicy):
        async def row_exists(self, domain, subdomain):
            raise RuntimeError("down")

    assert asyncio.run(Broken().is_allowed(f"https://{CUSTOM}")) is False


def test_log_mode_changes_nothing_and_logs_once(caplog):
    client = TestClient(_app("log"))
    with caplog.at_level(logging.INFO, logger=cors_policy.__name__):
        for _ in range(3):
            r = client.get("/ai-service/ping", headers={"Origin": "https://attacker.example"})
            assert r.status_code == 200
            assert r.headers["access-control-allow-origin"] == "https://attacker.example"
        pre = client.options("/ai-service/ping", headers={
            "Origin": "https://attacker.example", "Access-Control-Request-Method": "POST"})
        assert pre.status_code == 200
    lines = [r.getMessage() for r in caplog.records if "CORS_WOULD_REFUSE" in r.getMessage()]
    assert lines == ["CORS_WOULD_REFUSE origin=https://attacker.example path=/ai-service/ping"]


def test_enforce_mode_refuses_unknown_origins_only():
    client = TestClient(_app("enforce"))
    refused = client.get("/ai-service/ping", headers={"Origin": "https://attacker.example"})
    assert refused.status_code == 403
    assert "access-control-allow-origin" not in refused.headers
    pre = client.options("/ai-service/ping", headers={
        "Origin": "https://attacker.example", "Access-Control-Request-Method": "POST"})
    assert pre.status_code == 403
    ok = client.get("/ai-service/ping", headers={"Origin": "https://dash.vacademy.io"})
    assert ok.status_code == 200 and ok.headers["access-control-allow-origin"] == "https://dash.vacademy.io"
    custom = client.get("/ai-service/ping", headers={"Origin": f"https://{CUSTOM}"})
    assert custom.status_code == 200
    assert client.get("/ai-service/ping").status_code == 200


def test_mode_defaults_to_enforce(monkeypatch):
    monkeypatch.delenv("CORS_STRICT_MODE", raising=False)
    assert StagedCorsMiddleware(lambda *a: None, policy=FakePolicy()).enforce is True
    monkeypatch.setenv("CORS_STRICT_MODE", "enforce")
    assert StagedCorsMiddleware(lambda *a: None, policy=FakePolicy()).enforce is True
    for mode in ("log", ""):
        monkeypatch.setenv("CORS_STRICT_MODE", mode)
        assert StagedCorsMiddleware(lambda *a: None, policy=FakePolicy()).enforce is False


def test_logged_values_are_one_bounded_line():
    assert cors_policy.clean("a\r\nb") == "a_b"
    assert len(cors_policy.clean("x" * 500)) == 200


def _ext_app(mode):
    app = _app(mode)

    @app.post("/ai-service/lead-agent/v1/ext/claim")
    def claim():
        return {"ok": True}

    return app


def test_sister_deployment_domain_is_a_platform_domain():
    assert FakePolicy().quick_decision("https://admin.letstalkvet.com") is True


def test_enforce_allows_the_extension_on_its_own_paths_only(caplog):
    client = TestClient(_ext_app("enforce"))
    ext = "chrome-extension://oljfnhnlimbljbmcekngaebnjojcjpkm"
    assert client.post("/ai-service/lead-agent/v1/ext/claim", headers={"Origin": ext}).status_code == 200
    assert client.get("/ai-service/ping", headers={"Origin": ext}).status_code == 403
    with caplog.at_level(logging.INFO, logger=cors_policy.__name__):
        TestClient(_ext_app("log")).post("/ai-service/lead-agent/v1/ext/claim", headers={"Origin": ext})
    assert not [r for r in caplog.records if "CORS_WOULD_REFUSE" in r.getMessage()]


def test_local_dev_server_gets_answers_without_credentials_when_enforcing(caplog):
    client = TestClient(_app("enforce"))
    r = client.get("/ai-service/ping", headers={"Origin": "http://localhost:5173"})
    assert r.status_code == 200
    assert r.headers["access-control-allow-origin"] == "http://localhost:5173"
    assert "access-control-allow-credentials" not in r.headers
    pre = client.options("/ai-service/ping", headers={
        "Origin": "http://localhost:5173", "Access-Control-Request-Method": "POST"})
    assert pre.status_code == 200 and "access-control-allow-credentials" not in pre.headers
    # The installed apps' exact origins keep credentials.
    app_origin = client.get("/ai-service/ping", headers={"Origin": "capacitor://localhost"})
    assert app_origin.headers["access-control-allow-credentials"] == "true"
    # With the development flag on, local dev keeps credentials too.
    dev = TestClient(_app("enforce", FakePolicy(allow_localhost=True)))
    r = dev.get("/ai-service/ping", headers={"Origin": "http://localhost:5173"})
    assert r.headers["access-control-allow-credentials"] == "true"
    with caplog.at_level(logging.INFO, logger=cors_policy.__name__):
        TestClient(_app("log")).get("/ai-service/ping", headers={"Origin": "http://localhost:5173"})
    assert not [r for r in caplog.records if "CORS_WOULD_REFUSE" in r.getMessage()]


WIDGET = "/ai-service/site-assistant/v1/sessions"
SCHOOL_SITE = "https://www.school-website.example"
LOOK = "/ai-service/site-assistant/v1/look"


def _widget_app(mode):
    app = _app(mode)

    @app.post(WIDGET)
    def open_chat():
        return {"id": "s1"}

    @app.post(WIDGET + "/{session_id}/messages")
    def ask(session_id: str):
        return {"id": session_id}

    @app.get("/ai-service/site-assistant/v1/admin/conversations")
    def conversations():
        return []

    @app.get(LOOK)
    def look():
        return {"name": "Ask us"}

    return app


def test_enforce_lets_the_site_assistant_work_on_any_website_without_credentials(caplog):
    client = TestClient(_widget_app("enforce"))
    with caplog.at_level(logging.INFO, logger=cors_policy.__name__):
        for path in (WIDGET, WIDGET + "/s1/messages"):
            pre = client.options(path, headers={
                "Origin": SCHOOL_SITE, "Access-Control-Request-Method": "POST",
                "Access-Control-Request-Headers": "content-type"})
            assert pre.status_code == 200
            assert pre.headers["access-control-allow-origin"] == SCHOOL_SITE
            assert "access-control-allow-credentials" not in pre.headers
            r = client.post(path, headers={"Origin": SCHOOL_SITE})
            assert r.status_code == 200
            assert r.headers["access-control-allow-origin"] == SCHOOL_SITE
            assert "access-control-allow-credentials" not in r.headers
    assert "CORS_REFUSED" not in caplog.text


def test_enforce_lets_the_launcher_look_be_read_from_any_website_without_credentials():
    client = TestClient(_widget_app("enforce"))
    pre = client.options(LOOK, headers={"Origin": SCHOOL_SITE, "Access-Control-Request-Method": "GET",
                                        "Access-Control-Request-Headers": "x-api-key"})
    assert pre.status_code == 200 and pre.headers["access-control-allow-origin"] == SCHOOL_SITE
    r = client.get(LOOK, headers={"Origin": SCHOOL_SITE})
    assert r.status_code == 200 and r.headers["access-control-allow-origin"] == SCHOOL_SITE
    assert "access-control-allow-credentials" not in r.headers


def test_known_portals_keep_credentials_on_the_site_assistant():
    client = TestClient(_widget_app("enforce"))
    r = client.post(WIDGET, headers={"Origin": "https://dash.vacademy.io"})
    assert r.headers["access-control-allow-credentials"] == "true"


def test_enforce_still_refuses_other_site_assistant_paths():
    client = TestClient(_widget_app("enforce"))
    for path in ("/ai-service/site-assistant/v1/admin/conversations", WIDGET + "-export",
                 LOOK + "/x", "/ai-service/other/site-assistant/v1/sessions"):
        r = client.get(path, headers={"Origin": SCHOOL_SITE})
        assert r.status_code == 403, path
        assert "access-control-allow-origin" not in r.headers


def test_log_mode_does_not_report_the_site_assistant(caplog):
    client = TestClient(_widget_app("log"))
    with caplog.at_level(logging.INFO, logger=cors_policy.__name__):
        # an origin known to be refused without a lookup
        r = client.post(WIDGET, headers={"Origin": "http://school-website.example"})
    assert r.status_code == 200
    assert "CORS_WOULD_REFUSE" not in caplog.text
