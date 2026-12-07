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
