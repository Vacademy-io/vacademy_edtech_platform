"""Guard rails of the institute agent's data tools: what must be refused or hidden. No database needed."""
from ai_service.app.services.institute_agent import data_tools


class _NoDb:
    """Any use of the database fails the test: refused queries must never reach it."""

    def __call__(self):
        raise AssertionError("a refused query reached the database")


def _query(sql: str) -> str:
    return data_tools.build(_NoDb(), "inst-1")["query_data"](sql)


def test_refuses_anything_but_one_scoped_select():
    refused = [
        "select * from enrolment_break",  # no institute filter
        "update enrolment_break set status = 'X' where institute_id = :institute_id",
        "select 1 where 'a' = :institute_id; select 2",
        "with d as (delete from t where institute_id = :institute_id returning 1) select * from d",
        "select setting_json from institutes where id = :institute_id",
        "select password from users where institute_id = :institute_id",
        "select api_key from x where institute_id = :institute_id",
        "select * from pg_catalog.pg_authid where 'a' = :institute_id",
        "select set_config('transaction_read_only', 'off', true) where 'a' = :institute_id",
        "select pg_sleep(30) where 'a' = :institute_id",
        "select * into t2 from t where institute_id = :institute_id",
    ]
    for sql in refused:
        assert _query(sql).startswith("Refused"), sql


def test_redact_hides_secret_values_but_keeps_structure():
    out = data_tools.redact({
        "gateway": "razorpay",
        "api_key": "rzp_live_x",
        "nested": {"webhook_secret": "whsec", "enabled": True, "token_enabled": False},
        "list": [{"password": "p", "name": "n"}],
    })
    assert out["gateway"] == "razorpay"
    assert out["api_key"] == "[hidden]"
    assert out["nested"] == {"webhook_secret": "[hidden]", "enabled": True, "token_enabled": False}
    assert out["list"] == [{"password": "[hidden]", "name": "n"}]
