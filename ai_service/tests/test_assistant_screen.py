"""The portal beside the chat (assistant_actions.screen): answers by the browser, context trimming, gating."""
import json

from app.services.assistant_actions import screen


def test_old_screens_are_shortened_keeping_the_newest_two():
    msgs = [{"role": "user", "content": "q"}]
    for i in range(4):
        msgs.append({"role": "tool", "name": "screen_look", "content": f"screen {i}"})
    msgs.append({"role": "tool", "name": "learners", "content": "data"})
    screen.shorten_old_screens(msgs)
    contents = [m["content"] for m in msgs[1:]]
    assert contents == [screen.SHORTENED, screen.SHORTENED, "screen 2", "screen 3", "data"]


def test_every_screen_tool_asks_why_and_clicks_wait_longest():
    for name in screen.SCREEN_TOOLS:
        params = screen.SCHEMAS[name]["function"]["parameters"]
        assert "why" in params["required"], name
    assert screen.wait_seconds("screen_click") > screen.wait_seconds("screen_look")
    assert json.loads(screen.no_answer("screen_look"))["ok"] is False


def test_screen_tools_are_opt_in_and_assistant_only():
    from app.services.assistant_tool_registry import ASSISTANT_TOOLS
    import app.services.assistant_actions.tools  # noqa: F401

    for name in screen.SCREEN_TOOLS:
        spec = ASSISTANT_TOOLS[name]
        assert spec.setting_key == "portal_agent" and spec.opt_in and not spec.default_enabled and not spec.default_roles


def test_results_round_trip_through_the_database():
    class Db:
        def __init__(self):
            self.rows = {}

        def execute(self, stmt, params=None):
            sql = str(stmt)
            import types
            if sql.startswith("INSERT"):
                self.rows.setdefault(params["a"], (params["s"], params["r"]))
            if sql.startswith("DELETE FROM assistant_ui_results WHERE action_id"):
                row = self.rows.get(params["a"])
                if row and row[0] == params["s"]:
                    del self.rows[params["a"]]
                    return types.SimpleNamespace(first=lambda: (row[1],))
                return types.SimpleNamespace(first=lambda: None)
            return types.SimpleNamespace(first=lambda: None)

        def commit(self):
            pass

    screen._ready = True
    db = Db()
    screen.save_result(db, session_id="s1", user_id="u", action_id="a1", result="Page: /x")
    assert screen.take_result(db, session_id="other", action_id="a1") is None  # another chat cannot take it
    assert screen.take_result(db, session_id="s1", action_id="a1") == "Page: /x"
    assert screen.take_result(db, session_id="s1", action_id="a1") is None


def test_a_request_to_see_something_gets_the_screen_reminder():
    usable = {"screen_look", "screen_go"}
    assert screen.nudge_for("Which Kota students haven't paid? Show me", {"mode": "do"}, usable)
    assert "screen_point" in screen.nudge_for("where is attendance", {"mode": "show"}, usable)
    assert screen.nudge_for("where is attendance", {"mode": "tell"}, usable) is None
    assert screen.nudge_for("thanks, that's all", {"mode": "do"}, usable) is None
    assert screen.nudge_for("show me attendance", {"mode": "do"}, {"learners"}) is None


def test_page_notes_keep_headings_tabs_filters_and_buttons():
    from app.services.assistant_actions import portal_map

    screen_text = "\n".join([
        "Page: /study-library/live-session?x=1", "Title: Live",
        '[1] button "Running normally. Server 21 ms"', '[2] heading "Live Sessions"', '[3] tab "Upcoming (11)"',
        '[4] textbox "Search sessions..." value=""', '[5] button "Schedule"', '[6] row: Physics | Tue',
        '[7] button "Open" in row "Physics | Tue"',
    ])
    path, notes = portal_map.notes_from_screen(screen_text)
    assert path == "/study-library/live-session"
    assert "tabs: Upcoming" in notes and "fields: Search sessions..." in notes and "buttons: Schedule" in notes
    assert "Running normally" not in notes and "Open" not in notes.split("buttons:")[1]


def test_find_page_ranks_sidebar_titles_first(monkeypatch):
    from app.services.assistant_actions import portal_map

    monkeypatch.setattr(portal_map, "pages", lambda: [
        {"path": "/manage-payments", "title": "Manage Payments", "sidebar": "Membership > Manage Payments", "about": []},
        {"path": "/x/fee-report", "title": "Fee Report", "sidebar": "", "about": ["fees"]},
        {"path": "/study-library/live-session", "title": "Scheduled Live Session", "sidebar": "Live Sessions > Scheduled", "about": []},
    ])
    monkeypatch.setattr(portal_map, "_notes", lambda db: {"/manage-payments": "tabs: Due, Paid"})
    found = portal_map.find(None, "which students have payment dues")
    assert found[0]["path"] == "/manage-payments" and found[0]["seen_on_page"] == "tabs: Due, Paid"
    assert portal_map.find(None, "where") == []


def test_dues_questions_go_to_manage_payments_first(monkeypatch):
    from app.services.assistant_actions import portal_map

    monkeypatch.setattr(portal_map, "pages", lambda: [
        {"path": "/financial-management/manage-finances", "title": "Manage Finances", "sidebar": "Fee Management > Manage Finances", "about": ["fees"]},
        {"path": "/manage-payments", "title": "Manage Payments", "sidebar": "Membership > Manage Payments", "about": []},
    ])
    monkeypatch.setattr(portal_map, "_notes", lambda db: {})
    found = portal_map.find(None, "which Kota JEE students haven't paid their fees")
    assert found[0]["path"] == "/manage-payments" and "Source of truth" in found[0]["source_of_truth"]
    assert [p["path"] for p in found].count("/manage-payments") == 1
    assert portal_map.find(None, "fee structure settings")[0].get("source_of_truth") is None
