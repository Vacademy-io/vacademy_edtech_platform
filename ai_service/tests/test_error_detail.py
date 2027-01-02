"""HTTPException answers keep messages for people and drop internals (app/core/error_detail.py)."""
import sys
from pathlib import Path

from fastapi import FastAPI, HTTPException
from fastapi.testclient import TestClient
from starlette.exceptions import HTTPException as StarletteHTTPException

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from app.core.error_detail import GENERIC, client_detail, sanitized_http_exception_handler  # noqa: E402


def _app():
    app = FastAPI()
    app.add_exception_handler(StarletteHTTPException, sanitized_http_exception_handler)

    @app.get("/bad")
    def bad():
        raise HTTPException(400, detail="Topic is required")

    @app.get("/path")
    def path():
        raise HTTPException(400, detail="Could not read /app/uploads/x.pdf: [Errno 2] No such file or directory")

    @app.get("/boom")
    def boom():
        raise HTTPException(500, detail="(psycopg2.errors.UndefinedColumn) column x does not exist [SQL: SELECT x FROM y]")

    @app.get("/structured")
    def structured():
        raise HTTPException(429, detail={"error": "AI_USAGE_LIMIT", "limit": 5})

    return app


def test_messages_for_people_pass_and_internals_do_not(monkeypatch):
    monkeypatch.delenv("ERROR_DETAIL_SANITIZE", raising=False)
    c = TestClient(_app())
    assert c.get("/bad").json() == {"detail": "Topic is required"}
    assert c.get("/path").json() == {"detail": GENERIC}
    boom = c.get("/boom")
    assert boom.status_code == 500
    assert boom.json()["detail"].startswith(GENERIC + " (ref ")
    assert "SQL" not in boom.text and "psycopg" not in boom.text
    assert c.get("/structured").json() == {"detail": {"error": "AI_USAGE_LIMIT", "limit": 5}}
    assert c.get("/nowhere").status_code == 404


def test_switch_off_restores_raw_details(monkeypatch):
    monkeypatch.setenv("ERROR_DETAIL_SANITIZE", "false")
    c = TestClient(_app())
    assert "psycopg2" in c.get("/boom").json()["detail"]


def test_client_detail_rules():
    assert client_detail(422, "Invalid file type") == ("Invalid file type", None)
    assert client_detail(400, 'Traceback (most recent call last):\n  File "/app/x.py", line 3') == (GENERIC, None)
    detail, ref = client_detail(503, "provider down")
    assert detail is None and len(ref) == 8
    assert client_detail(500, ["a"]) == (["a"], None)
