"""The set-up guide (assistant_actions.setup_guide): gating, the checks' rules, what a card carries."""
import asyncio
import types

from app.services.assistant_actions import setup_guide as sg


class Ctx:
    """A tool context whose database answers the batches query with `rows` and settings with `setting`."""

    def __init__(self, rows=(), setting=None, inst_type="School"):
        self.principal = types.SimpleNamespace(institute_id="inst-1", roles=["ADMIN"])
        rows, setting, self.inst_type = list(rows), setting, inst_type
        outer = self

        class Db:
            def execute(self, stmt, params=None):
                sql = str(stmt)
                if "FROM package_session" in sql:
                    return types.SimpleNamespace(mappings=lambda: types.SimpleNamespace(all=lambda: rows))
                if "setting_json" in sql:
                    import json
                    raw = json.dumps({"setting": {"ADMISSION_SETUP": {"data": setting}}}) if setting else None
                    return types.SimpleNamespace(scalar=lambda: raw)
                if "SELECT type" in sql:
                    return types.SimpleNamespace(scalar=lambda: outer.inst_type)
                return types.SimpleNamespace(scalar=lambda: None)

            def rollback(self):
                pass

        self.db = Db()


def batch(course, level="Section A", session="2027-28"):
    return {"batch_id": f"b-{course}-{level}", "course_id": f"c-{course}", "course": course, "level_id": f"l-{level}",
            "level": level, "session_id": f"s-{session}", "session": session}


def run(coro):
    return asyncio.new_event_loop().run_until_complete(coro)


def test_the_tools_are_opt_in_in_the_assistant_and_the_change_is_a_write():
    from app.services.assistant_tool_registry import ASSISTANT_TOOLS, WRITE_PERFORMERS
    import app.services.assistant_actions.tools  # noqa: F401

    for name in ("setup_status", "setup_apply"):
        spec = ASSISTANT_TOOLS[name]
        assert spec.setting_key == sg.GROUP and spec.opt_in and not spec.default_enabled and not spec.default_roles
    assert ASSISTANT_TOOLS["setup_apply"].mode == "WRITE" and "setup_apply" in WRITE_PERFORMERS
    assert sg.prompt_for([ASSISTANT_TOOLS["setup_status"]]) and sg.prompt_for([]) == ""


def test_the_kind_must_be_one_of_three_and_asking_is_kept_when_not_said():
    res = run(sg.check_set_kind({"kind": "hospital"}, Ctx()))
    assert not res.ready() and res.problems
    res = run(sg.check_set_kind({"kind": "college"}, Ctx(setting={"kind": "SCHOOL", "ask_every_lead": True, "collapsed": True})))
    assert res.ready() and res.prepared == {"kind": "UNIVERSITY", "ask_every_lead": True, "collapsed": True}
    assert any("was School" in line for line in res.details)


def test_new_classes_skip_the_ones_that_exist_and_short_sections_get_a_name():
    ctx = Ctx(rows=[batch("Class 6")])
    res = run(sg.check_add_classes({"classes": [{"name": "class 6"}, {"name": "Class 7", "sections": ["a", "B", "b"]}, "Class 8"]}, ctx))
    assert res.ready()
    assert [c["name"] for c in res.prepared["classes"]] == ["Class 7", "Class 8"]
    assert res.prepared["classes"][0]["groups"] == ["Section A", "Section B"]
    assert res.prepared["classes"][1]["groups"] == ["Section A"]            # a school's default
    assert res.prepared["session_id"] == "s-2027-28" and res.prepared["levels"] == {"Section A": "l-Section A"}
    assert any("Already there" in line for line in res.details)


def test_classes_need_a_session_when_none_is_in_use_and_names():
    res = run(sg.check_add_classes({"classes": []}, Ctx()))
    assert not res.ready() and len(res.problems) == 2
    res = run(sg.check_add_classes({"session": "2027-28", "classes": ["BBA"]}, Ctx(inst_type="University")))
    assert res.ready() and res.prepared["session_id"] is None and res.prepared["classes"][0]["groups"] == ["Year 1"]


def test_an_intake_takes_every_class_of_the_session_or_only_those_named():
    rows = [batch("Class 6"), batch("Class 7", "Section A"), batch("Class 7", "Section B"), batch("Old", session="2026-27")]
    res = run(sg.check_create_intake({"seats": 30}, Ctx(rows=rows)))
    assert res.ready() and len(res.prepared["programmes"]) == 3
    assert all(p["seats"] == 30 for p in res.prepared["programmes"]) and res.prepared["session_id"] == "s-2027-28"
    assert res.prepared["closes_on"] > res.prepared["opens_on"]
    res = run(sg.check_create_intake({"courses": [{"name": "class 6", "seats": 55}]}, Ctx(rows=rows)))
    assert [(p["package_id"], p["seats"]) for p in res.prepared["programmes"]] == [("c-Class 6", 55)]
    res = run(sg.check_create_intake({"courses": ["Class 9"]}, Ctx(rows=rows)))
    assert not res.ready() and "Class 9" in res.problems[0]


def test_an_intake_needs_classes_first():
    res = run(sg.check_create_intake({}, Ctx()))
    assert not res.ready() and "add_classes" in res.problems[0]


def test_a_set_up_conversation_is_reminded_every_turn_and_other_chats_are_not():
    names = {"setup_status", "setup_apply"}
    assert sg.nudge("I run a school, help me set up admissions", [], names)
    assert sg.nudge("What am I missing?", [], names)
    assert sg.nudge("next", ["setup_status"], names)
    assert sg.nudge("next", [], names) is None
    assert sg.nudge("How many fees are pending?", ["crm_leads"], names) is None
    assert sg.nudge("help me set up admissions", [], {"crm_leads"}) is None


def test_classes_are_listed_in_counting_order():
    rows = [batch("Class 10"), batch("Class 6"), batch("Class 9", "Section B"), batch("Class 9", "Section A")]
    res = run(sg.check_create_intake({}, Ctx(rows=rows)))
    assert [p["package_id"] for p in res.prepared["programmes"]] == ["c-Class 6", "c-Class 9", "c-Class 9", "c-Class 10"]
    assert [p["level_id"] for p in res.prepared["programmes"]][1:3] == ["l-Section A", "l-Section B"]
