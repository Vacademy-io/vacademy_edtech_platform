"""GET /super-admin/v1/credits/all: the ORDER BY comes from a fixed set of
columns and directions, whatever the query string says."""
import pytest

from app.routers import super_admin


class _Res:
    def __init__(self, scalar=0):
        self._scalar = scalar

    def scalar(self):
        return self._scalar

    def fetchall(self):
        return []


class _DB:
    def __init__(self):
        self.statements = []

    def execute(self, stmt, params=None):
        self.statements.append(str(stmt))
        return _Res()


def _list(monkeypatch, sort_by, sort_direction):
    monkeypatch.setattr(super_admin, "_require_super_admin", lambda user: None)
    db = _DB()
    super_admin.get_all_credits(page=1, page_size=20, sort_by=sort_by, sort_direction=sort_direction,
                                search=None, db=db, current_user=None)
    return db.statements[-1]


@pytest.mark.parametrize("sort_by", ["current_balance", "total_credits", "used_credits"])
@pytest.mark.parametrize("direction", ["ASC", "DESC"])
def test_listed_sorts_are_used_as_given(monkeypatch, sort_by, direction):
    assert f"ORDER BY {sort_by} {direction}" in _list(monkeypatch, sort_by, direction)


def test_lower_case_direction_still_works(monkeypatch):
    assert "ORDER BY used_credits DESC" in _list(monkeypatch, "used_credits", "desc")


@pytest.mark.parametrize("sort_by, direction", [
    ("institute_id; DROP TABLE institute_credits", "ASC"),
    ("(SELECT 1)", "DESC"),
    ("current_balance", "ASC, (SELECT 1)"),
])
def test_anything_else_falls_back_to_the_default(monkeypatch, sort_by, direction):
    sql = _list(monkeypatch, sort_by, direction)
    assert "SELECT 1" not in sql and "DROP" not in sql
    assert "ORDER BY current_balance " in sql
