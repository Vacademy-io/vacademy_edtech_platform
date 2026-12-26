"""Search failures are shown, and never close a lane as "used up" (A4).

An out-of-credit or refused search key made every search come back empty: the engine skipped each
failed search quietly, the lanes counted dry rounds and closed for the day as "used up", and the agent
card said nothing. No database here.
"""
from __future__ import annotations

import asyncio

import pytest

from app.services.lead_agent import discovery


def _cursor():
    return {"lane_dry": {}, "lane_done": {}}


def test_a_lane_whose_searches_failed_is_not_dry():
    cursor = _cursor()
    ran = {lane: True for lane in discovery.LANES}
    made = {lane: 0 for lane in discovery.LANES}
    for _ in range(discovery.DRY_ROUNDS + 2):
        discovery._count_dry(cursor, ran, made, filled=False, failed={lane: 3 for lane in discovery.LANES})
    assert cursor["lane_done"] == {} and all(not v for v in cursor["lane_dry"].values())


def test_a_lane_that_really_found_nothing_still_runs_dry():
    cursor = _cursor()
    ran = {lane: True for lane in discovery.LANES}
    made = {lane: 0 for lane in discovery.LANES}
    for _ in range(discovery.DRY_ROUNDS):
        discovery._count_dry(cursor, ran, made, filled=False)
    assert set(cursor["lane_done"]) == set(discovery.LANES)


def test_a_partly_failed_lane_that_found_something_resets():
    cursor = _cursor()
    cursor["lane_dry"]["org"] = 1
    discovery._count_dry(cursor, {"org": True, "maps": False, "sig": False}, {"org": 2, "maps": 0, "sig": 0},
                         filled=False, failed={"org": 1})
    assert cursor["lane_dry"]["org"] == 0


def _router():
    return discovery._Router(None, org_queries={"coaching in jaipur"}, signal_queries={"hiring telecaller"},
                             gl="in", location=None, page=1, counter=None, country="in")


def test_the_router_records_a_failure_per_lane_and_reraises():
    router = _router()

    async def boom(query):
        raise discovery.SearchFailed("HTTP 403: key refused")
    router._search = boom
    with pytest.raises(discovery.SearchFailed):
        asyncio.run(router._one("coaching in jaipur"))
    with pytest.raises(discovery.SearchFailed):
        asyncio.run(router._one("hiring telecaller"))
    assert router.failures == {"org": 1, "sig": 1}
    assert router.last_failure == "SearchFailed: HTTP 403: key refused"


def test_a_working_search_records_nothing():
    router = _router()

    async def ok(query):
        return ["r"]
    router._search = ok
    assert asyncio.run(router._one("coaching in jaipur")) == ["r"]
    assert router.failures == {} and router.last_failure is None
