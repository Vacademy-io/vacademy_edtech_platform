"""The maths close-ups must not eat the budget the grading calls need.

A partner's "Circles" paper (2026-12-15): 8 pages, 17 questions, ~110 close-up calls
(~330k tokens) used the whole 478k cap before grading, so Q9-17 (one copy) and
Q15-17 (the other) came back "needs manual review"."""
import asyncio

import pytest

from app.services.copy_check import grader as g
from app.services.copy_check import orchestrator


def _grader():
    return g.CopyCheckGrader(llm=None, token_budget=g.token_budget_for(17))


def test_tokens_spent_by_a_capped_step_are_added_to_the_budget():
    grader = _grader()
    before = grader.token_budget
    start = 20_000
    grader._tokens_used = start
    grader._tokens_used += 330_000          # the close-ups
    orchestrator._extend_budget_for_spent(grader, start)
    assert grader.token_budget == before + 330_000


def test_grading_still_runs_after_a_heavy_maths_step():
    grader = _grader()
    grader._tokens_used = grader.token_budget - 1_000   # almost at the cap after the close-ups
    start = 0
    orchestrator._extend_budget_for_spent(grader, start)
    assert grader._tokens_used < grader.token_budget     # the guard in _call does not fire


def test_without_the_top_up_the_same_copy_is_refused():
    grader = _grader()
    grader._tokens_used = grader.token_budget + 7_000
    with pytest.raises(RuntimeError, match="token budget exhausted"):
        asyncio.run(grader._call({}, {}, {}, "m"))


def test_a_step_that_spent_nothing_changes_nothing():
    grader = _grader()
    before = grader.token_budget
    grader._tokens_used = 5_000
    orchestrator._extend_budget_for_spent(grader, 5_000)
    assert grader.token_budget == before


def test_graders_without_a_budget_are_left_alone():
    class Plain:
        tokens_used = 10

    orchestrator._extend_budget_for_spent(Plain(), 0)   # no token_budget: no error
