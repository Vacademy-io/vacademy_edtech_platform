"""Guard rails of the institute agent's data tools: what must be refused or hidden. No database needed."""
import pytest

from ai_service.app.services.institute_agent import data_tools, scope


class _NoDb:
    """Any use of the database fails the test: refused queries must never reach it."""

    def __call__(self):
        raise AssertionError("a refused query reached the database")


def _query(sql: str) -> str:
    return data_tools.build(_NoDb(), "inst-1")["query_data"](sql)


def test_refuses_anything_but_one_scoped_select():
    refused = [
        "select * from public.student",  # steps around the institute's rows
        'select * from "public" . "student"',
        "select * from public/**/.student",
        "select query_to_xml('select * from student', true, false, '')",
        "select * from ts_stat('select email from student')",
        "select * from u&\"\\0073tudent\"",
        "select relname from pg_class",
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


# ── the institute boundary, on a real Postgres ────────────────────────────

@pytest.fixture(scope="module")
def query(tmp_path_factory):
    pgserver = pytest.importorskip("pgserver")
    from sqlalchemy import create_engine, text
    from sqlalchemy.orm import sessionmaker

    server = pgserver.get_server(tmp_path_factory.mktemp("pg"))
    engine = create_engine(server.get_uri().replace("postgresql://", "postgresql+psycopg://"))
    with engine.begin() as c:
        for stmt in (
            "create table institutes (id varchar, name varchar, setting_json text)",
            "create table student (id varchar, user_id varchar, full_name varchar, email varchar, mobile_number varchar)",
            "create table student_session_institute_group_mapping (id varchar, user_id varchar, institute_id varchar, user_plan_id varchar)",
            "create table enroll_invite (id varchar, institute_id uuid)",
            "create table user_plan (id varchar, enroll_invite_id varchar)",
            "create table payment_log (id varchar, user_plan_id varchar, amount int)",
            "create table ai_platform_settings (name varchar)",
            "create table level (id varchar)",
            "insert into institutes values ('00000000-0000-0000-0000-00000000000a', 'Mine', 'sk_live_mine'), ('00000000-0000-0000-0000-00000000000b', 'Other', 'sk_live_other')",
            "insert into student values ('s1','u1','Asha','asha@gmil.com','9876501001'), ('s2','u2','Bina','bina@gmail.com','9876501002')",
            "insert into student_session_institute_group_mapping values ('m1','u1','00000000-0000-0000-0000-00000000000a','p1'), ('m2','u2','00000000-0000-0000-0000-00000000000b','p2')",
            "insert into enroll_invite values ('e1','00000000-0000-0000-0000-00000000000a'), ('e2','00000000-0000-0000-0000-00000000000b')",
            "insert into user_plan values ('p1','e1'), ('p2','e2')",
            "insert into payment_log values ('l1','p1',25), ('l2','p2',50)",
            "insert into ai_platform_settings values ('x')",
        ):
            c.execute(text(stmt))
    return data_tools.build(sessionmaker(engine), "00000000-0000-0000-0000-00000000000a")["query_data"]


@pytest.mark.parametrize("sql", [
    "select full_name from student",
    "select full_name from student where :institute_id = :institute_id",  # the trick the agent used on 10 Dec
    "select full_name from student where :institute_id::text = :institute_id or true",
    'select s.full_name from "student" s',
    "select full_name from STUDENT",
    "with student as (select * from student) select full_name from student",
    "with x as (select * from student) select full_name from x union select full_name from student",
    "select (select string_agg(full_name, ',') from student) as names",
    "select full_name from (table student) t",
    "select s.full_name from institutes i, student s",
    "select full_name from student) _q, (select 1",
])
def test_only_this_institutes_rows_whatever_the_filter(query, sql):
    out = query(sql)
    assert "Bina" not in out
    assert "Asha" in out or out.startswith("Query failed"), out


def test_tables_without_an_institute_column_are_limited_through_their_parents(query):
    assert query("select id, amount from payment_log") == '{"id": "l1", "amount": 25}'
    assert query("select name from institutes") == '{"name": "Mine"}'


def test_a_table_that_cannot_be_limited_is_closed(query):
    for sql in ("select * from ai_platform_settings", "select s.full_name from student s, ai_platform_settings p"):
        assert query(sql).startswith("Refused: table 'ai_platform_settings'"), sql
    assert "Asha" in query("select full_name, 1 as level from student")  # a table's name used as a plain word


def test_contacts_and_secrets_stay_hidden_under_another_name(query):
    out = query("select email as e, mobile_number as m, mobile_number::bigint as n, s::text as whole from student s")
    assert "asha@" not in out and "9876501001" not in out
    assert "a***@gmil.com" in out  # the misspelt domain is the answer to some support questions
    assert "sk_live" not in query("select i::text as a, to_jsonb(i) as b from institutes i")


def test_every_parent_rule_ends_at_an_institute_column():
    for table, rules in scope.PARENTS.items():
        assert rules and all(len(r) == 3 for r in rules), table
