"""AI video keys: shown once, stored as a fingerprint, refused once replaced."""
from __future__ import annotations

import json
from datetime import datetime, timezone
from types import SimpleNamespace

import pytest

from app.config import Settings
from app.services import institute_settings_service as service_module
from app.services.institute_settings_service import InstituteSettingsService

INSTITUTE = "inst-1"
OLD_KEY = "vac_live_" + "A1b2" * 8


class _Rows:
    def __init__(self, rows):
        self._rows = rows

    def fetchone(self):
        return self._rows[0] if self._rows else None

    def fetchall(self):
        return list(self._rows)


class _Db:
    """The institutes table, as far as the service uses it."""

    def __init__(self, settings=None):
        self.rows = {INSTITUTE: json.dumps(settings) if settings is not None else None}
        self.locked = []

    def execute(self, statement, params):
        sql = " ".join(str(statement).split())
        if sql.startswith("UPDATE"):
            self.rows[params["institute_id"]] = params["setting_json"]
            return _Rows([])
        if "WHERE id =" in sql:
            if sql.endswith("FOR UPDATE"):
                self.locked.append(params["institute_id"])
            found = params["institute_id"] in self.rows
            return _Rows([(self.rows[params["institute_id"]],)] if found else [])
        wanted = [value.strip("%") for value in params.values()]
        return _Rows([(i, s) for i, s in self.rows.items() if s and any(w in s for w in wanted)])

    def commit(self):
        pass

    def rollback(self):
        pass

    def stored(self):
        return json.loads(self.rows[INSTITUTE])["setting"]


def _old_entry(**changes):
    return {"id": "old", "name": "Old", "key": OLD_KEY, "created_at": "2026-05-01T10:00:00", "status": "active", **changes}


def _settings(*entries, wrap=lambda keys: {"key": "VIDEO_API_KEYS", "data": {"keys": keys}}):
    return {"institute_id": INSTITUTE, "setting": {"NAMING_SETTING": {"data": 1}, "VIDEO_API_KEYS": wrap(list(entries))}}


@pytest.fixture
def cut_off(monkeypatch):
    def set_to(moment):
        monkeypatch.setattr(service_module, "get_settings", lambda: SimpleNamespace(video_keys_valid_from=moment))

    set_to(None)
    return set_to


def test_a_new_key_works_and_is_not_stored(cut_off):
    db = _Db({"setting": {"NAMING_SETTING": {"data": 1}}})
    service = InstituteSettingsService(db)

    made = service.generate_api_key(INSTITUTE, "Studio")

    assert made["key"].startswith("vac_live_") and len(made["key"]) == 41
    assert made["key"] not in db.rows[INSTITUTE]
    assert db.stored()["NAMING_SETTING"] == {"data": 1}
    assert db.locked == [INSTITUTE]
    assert service.validate_api_key(made["key"]) == INSTITUTE
    assert service.validate_api_key(made["key"][:-1] + ("a" if made["key"][-1] != "a" else "b")) is None


def test_the_list_shows_a_hint_and_never_the_key_or_its_fingerprint(cut_off):
    service = InstituteSettingsService(_Db(_settings(_old_entry())))
    made = service.generate_api_key(INSTITUTE, "Studio")

    listed = service.get_api_keys(INSTITUTE)

    assert [k["key"] for k in listed] == [OLD_KEY[:12] + "..." + OLD_KEY[-4:], made["key"][:12] + "..." + made["key"][-4:]]
    assert all("key_hash" not in k for k in listed)


def test_an_older_entry_keeps_working_and_loses_the_key_at_the_next_change(cut_off):
    db = _Db(_settings(_old_entry()))
    service = InstituteSettingsService(db)
    assert service.validate_api_key(OLD_KEY) == INSTITUTE

    service.generate_api_key(INSTITUTE, "Studio")

    assert OLD_KEY not in db.rows[INSTITUTE]
    assert service.validate_api_key(OLD_KEY) == INSTITUTE
    assert service.get_api_keys(INSTITUTE)[0]["key"] == OLD_KEY[:12] + "..." + OLD_KEY[-4:]


@pytest.mark.parametrize("wrap", [
    lambda keys: {"key": "VIDEO_API_KEYS", "data": {"keys": keys}},
    lambda keys: {"key": "VIDEO_API_KEYS", "data": keys},
    lambda keys: {"keys": keys},
    lambda keys: keys,
])
def test_every_stored_shape_is_read(cut_off, wrap):
    service = InstituteSettingsService(_Db(_settings(_old_entry(), wrap=wrap)))
    assert service.validate_api_key(OLD_KEY) == INSTITUTE
    assert len(service.get_api_keys(INSTITUTE)) == 1


def test_keys_made_before_the_cut_off_are_refused_and_not_listed(cut_off):
    db = _Db(_settings(_old_entry(), _old_entry(id="undated", key="vac_live_" + "Z9y8" * 8, created_at=None)))
    service = InstituteSettingsService(db)
    made = service.generate_api_key(INSTITUTE, "Studio")

    cut_off(datetime(2026, 12, 22, tzinfo=timezone.utc))
    db.rows[INSTITUTE] = db.rows[INSTITUTE].replace(made["created_at"], "2026-12-22T00:00:01")

    assert service.validate_api_key(OLD_KEY) is None
    assert service.validate_api_key("vac_live_" + "Z9y8" * 8) is None
    assert service.validate_api_key(made["key"]) == INSTITUTE
    assert [k["id"] for k in service.get_api_keys(INSTITUTE)] == [made["id"]]


def test_a_removed_or_inactive_key_is_refused(cut_off):
    db = _Db(_settings(_old_entry(), _old_entry(id="off", key="vac_live_" + "Q7w6" * 8, status="revoked")))
    service = InstituteSettingsService(db)

    assert service.validate_api_key("vac_live_" + "Q7w6" * 8) is None
    assert service.revoke_api_key(INSTITUTE, "old") is True
    assert service.validate_api_key(OLD_KEY) is None
    assert service.revoke_api_key(INSTITUTE, "old") is False


@pytest.mark.parametrize("sent", ["", None, "vac_live_", "vac_live_%%%%%%%%%%%%%%%%%%%%", "other_" + "A1b2" * 8, OLD_KEY + "%"])
def test_anything_that_is_not_a_key_is_refused_before_the_search(cut_off, sent):
    class _NoSearch(_Db):
        def execute(self, statement, params):
            raise AssertionError("no search expected")

    assert InstituteSettingsService(_NoSearch()).validate_api_key(sent) is None


def test_an_institute_without_settings_or_unknown(cut_off):
    service = InstituteSettingsService(_Db())
    assert service.get_api_keys(INSTITUTE) == []
    assert service.get_api_keys("unknown") == []
    assert service.validate_api_key(service.generate_api_key(INSTITUTE)["key"]) == INSTITUTE
    with pytest.raises(ValueError):
        service.generate_api_key("unknown")


def test_the_cut_off_is_read_from_the_environment(monkeypatch):
    assert Settings().video_keys_valid_from is None
    monkeypatch.setenv("VIDEO_KEYS_VALID_FROM", "2026-12-22T08:00:00Z")
    assert Settings().video_keys_valid_from == datetime(2026, 12, 22, 8, tzinfo=timezone.utc)
