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


def test_mode_defaults_to_log(monkeypatch):
    monkeypatch.delenv("CORS_STRICT_MODE", raising=False)
    assert StagedCorsMiddleware(lambda *a: None, policy=FakePolicy()).enforce is False
    monkeypatch.setenv("CORS_STRICT_MODE", "enforce")
    assert StagedCorsMiddleware(lambda *a: None, policy=FakePolicy()).enforce is True


def test_logged_values_are_one_bounded_line():
    assert cors_policy.clean("a\r\nb") == "a_b"
    assert len(cors_policy.clean("x" * 500)) == 200
