"""A plan's page pool counts as money in the tool estimate (the copy-check credit gate reads it)."""

from decimal import Decimal
from types import SimpleNamespace

from app.services import tool_cost_estimator as tce
from app.services.metering import plan_wiring as W


def _estimate(balance, estimated=140.0, **extra):
    return {"estimated_credits": estimated, "current_balance": balance,
            "balance_after": balance - estimated, "sufficient": balance >= estimated, **extra}


def _estimator():
    return tce.ToolCostEstimator(db=SimpleNamespace())


def test_pages_left_in_the_plan_are_added_to_the_balance(monkeypatch):
    monkeypatch.setattr(W, "allowance_remaining_for", lambda db, **k: Decimal("30000"))
    out = _estimator().add_plan_allowance(_estimate(10.0), "copy_check_evaluation", "inst-1")
    assert out["wallet_balance"] == 10.0
    assert out["plan_allowance_remaining"] == 30000.0
    assert out["current_balance"] == 30010.0
    assert out["balance_after"] == 30010.0 - 140.0
    assert out["sufficient"] is True


def test_pool_and_balance_together_can_still_be_short(monkeypatch):
    monkeypatch.setattr(W, "allowance_remaining_for", lambda db, **k: Decimal("100"))
    out = _estimator().add_plan_allowance(_estimate(10.0), "copy_check_evaluation", "inst-1")
    assert out["current_balance"] == 110.0 and out["sufficient"] is False


def test_nothing_changes_without_a_plan_that_pays_for_the_tool(monkeypatch):
    monkeypatch.setattr(W, "allowance_remaining_for", lambda db, **k: None)
    before = _estimate(10.0)
    out = _estimator().add_plan_allowance(dict(before), "copy_check_evaluation", "inst-1")
    assert out == before


def test_a_lapsed_trial_or_an_unknown_balance_is_left_alone(monkeypatch):
    def boom(db, **k):
        raise AssertionError("the plan must not be looked up")

    monkeypatch.setattr(W, "allowance_remaining_for", boom)
    est = _estimator()
    lapsed = _estimate(0.0, trial_expired=True)
    assert est.add_plan_allowance(dict(lapsed), "copy_check_evaluation", "inst-1") == lapsed
    unknown = {"estimated_credits": 5.0, "current_balance": None, "balance_after": None, "sufficient": None}
    assert est.add_plan_allowance(dict(unknown), "copy_check_evaluation", "inst-1") == unknown
    assert est.add_plan_allowance(_estimate(10.0), "copy_check_evaluation", None)["current_balance"] == 10.0


def test_a_failed_plan_lookup_keeps_the_balance_check(monkeypatch):
    def broken(db, **k):
        raise RuntimeError("plans tables unavailable")

    monkeypatch.setattr(W, "allowance_remaining_for", broken)
    before = _estimate(10.0)
    assert _estimator().add_plan_allowance(dict(before), "copy_check_evaluation", "inst-1") == before


def _wire(monkeypatch, result):
    att = {k: None for k in ("use_case", "tool_key", "request_type", "model", "actor_user_id", "actor_role_class",
                             "user_role", "actor_roles", "subject_user_id", "preferred_model_explicit")}
    monkeypatch.setattr(W, "live", lambda institute_id: True)
    monkeypatch.setattr(W, "_attribution", lambda db, obj, **k: dict(att, tool_key=k.get("tool_key")))
    monkeypatch.setattr(W, "plans", lambda: SimpleNamespace(precheck=lambda db, **k: result))


def test_only_an_allowance_with_credits_left_is_reported(monkeypatch):
    _wire(monkeypatch, {"covered": True, "mode": "ALLOWANCE", "allowance_remaining": 34860.0})
    assert W.allowance_remaining_for(None, institute_id="i", tool_key="copy_check_evaluation") == Decimal("34860.0")
    # Included features have no pool to add; a used-up pool adds nothing.
    _wire(monkeypatch, {"covered": True, "mode": "INCLUDED", "allowance_remaining": None})
    assert W.allowance_remaining_for(None, institute_id="i", tool_key="x") is None
    _wire(monkeypatch, {"covered": False, "mode": "CHARGED", "allowance_remaining": 0.0})
    assert W.allowance_remaining_for(None, institute_id="i", tool_key="copy_check_evaluation") is None


def test_no_live_plan_means_no_lookup(monkeypatch):
    monkeypatch.setattr(W, "live", lambda institute_id: False)
    monkeypatch.setattr(W, "plans", lambda: (_ for _ in ()).throw(AssertionError("not reached")))
    assert W.allowance_remaining_for(None, institute_id="i", tool_key="copy_check_evaluation") is None
