"""Stage 1 of the engagement plan, the Lead Agent: A1 (bar), A5 (fresh supply), A7 is admin_core, A8 (rounds),
A9 (phone country), A10 (opt-outs on the do-not-contact list), P6b (Maps listings with no website), P9 (credit
back unreachable leads)."""
from __future__ import annotations

import asyncio
from decimal import Decimal

from sqlalchemy import text

from conftest import INSTITUTE, AUDIENCE, make_candidate, make_world
from app.services.lead_agent import billing, discovery, fetcher, research, scheduler, store
from app.services.lead_agent.engine import scoring


# ------------------------------------------------------------------------------------ A1

def test_the_default_bar_lets_a_typical_small_institute_through():
    assert scoring.DEFAULT_GATE["send_score"] == 40
    assert scoring.send_bar({}) == 40
    assert scoring.send_bar({"send_score": 55}) == 55  # an agent's own bar stays


# ------------------------------------------------------------------------------------ A8

def test_rounds_that_find_organisations_earn_more_rounds():
    assert discovery.round_limit(10) == 8
    assert discovery.round_limit(10, 5) == 13
    assert discovery.round_limit(100, 0) == 50
    assert discovery.round_limit(100, 30) == 60  # never past the ceiling
    assert discovery.round_limit(None, "x") == 8


def test_a_new_day_starts_the_earned_rounds_again():
    c = discovery._fresh_cursor({"day": "2026-12-23", "rounds": 9, "productive": 4}, "2026-12-24")
    assert c["rounds"] == 0 and c["productive"] == 0


# ------------------------------------------------------------------------------------ A9

def test_phones_are_read_in_the_organisations_own_market():
    markets = [{"country": "India"}, {"country": "United Arab Emirates"}]
    assert research._market_country({"country": "United Arab Emirates"}, markets) == "United Arab Emirates"
    assert research._market_country({"country": "Nepal"}, markets) == "India"  # not one of the agent's
    assert research._market_country({}, markets) == "India"
    assert research._market_country({"country": "India"}, []) is None


# ------------------------------------------------------------------------------------ P6b

def test_a_listing_without_a_website_gets_a_key_that_never_resolves():
    assert store.listing_key("12345678901234567", "+91 98765 43210") == "maps-12345678901234567.invalid"
    assert store.listing_key(None, "+91 98765 43210") == "maps-p919876543210.invalid"
    assert store.listing_key(None, "123") is None
    assert store.is_listing_only("maps-1.invalid")
    assert not store.is_listing_only("coaching.in")
    assert not store.is_listing_only(None)


def test_a_maps_listing_with_a_phone_and_no_website_is_kept_and_not_fetched(la_db):
    agent = make_world(la_db)
    listings = [
        {"title": "Sharma Coaching Classes", "website": None, "phone": "+91 98765 43210", "cid": "777",
         "address": "Vijay Nagar, Indore", "type": "Coaching center", "rating": 4.6, "reviews": 120},
        {"title": "No Phone Tuition", "website": None, "phone": None, "cid": "778", "type": "Coaching center"},
    ]
    industries = [{"name": "Coaching institutes", "search_term": "coaching institute"}]
    ids, _unfit = asyncio.run(discovery.take_listings(
        agent, listings, query="coaching institute Indore", place="Indore", skip=set(), exclude=[],
        industries=industries, market={"country": "India"}, room=5, known_orgs={}))
    assert len(ids) == 1
    with la_db() as db:
        cand = store.get_candidate(db, ids[0])
    assert cand["org_domain"] == "maps-777.invalid"
    assert not cand.get("org_website")
    assert cand["status"] == "READY"  # nothing to read: research judges it from the listing
    assert (cand["discovery_json"] or {}).get("listing_only") is True
    assert cand["discovery_json"]["url"] == "https://maps.google.com/?cid=777"
    with la_db() as db:
        tasks = db.execute(text("SELECT count(*) FROM lead_fetch_task WHERE candidate_id = :c"), {"c": ids[0]}).scalar()
    assert tasks == 0


def test_delivery_sends_no_fake_domain_to_the_customer_check():
    from app.services.lead_agent import delivery
    by_id = {"c1": {"org_domain": "maps-777.invalid"}, "c2": {"org_domain": "www.coaching.in"}}
    assert delivery._row_domain({"external_id": "c1"}, by_id) is None
    assert delivery._row_domain({"external_id": "c2"}, by_id) == "coaching.in"


# ------------------------------------------------------------------------------------ A5

def test_a_lane_on_its_list_again_skips_the_cache(monkeypatch):
    seen = {}

    class FakeSerper:
        async def search(self, query, **kw):
            seen[query] = kw.get("fresh")
            return []

    monkeypatch.setattr(discovery.search_mod, "serper", lambda: FakeSerper())
    loop = asyncio.new_event_loop()
    try:
        router = discovery._Router(loop, org_queries={"org q"}, signal_queries=set(), gl="in", location=None,
                                   page=1, counter=None, country="in", fresh=True)
        loop.run_until_complete(router._search("org q"))
        loop.run_until_complete(router._search("signal q"))
    finally:
        loop.close()
    assert seen == {"org q": True, "signal q": None}


# ------------------------------------------------------------------------------------ A10

def _delivered_lead(la_db, agent, domain, *, response_id, mobile, email, opted_out):
    cand = make_candidate(la_db, agent, domain, status="DELIVERED")
    with la_db() as db:
        db.execute(text("INSERT INTO audience_response (id, parent_mobile, parent_email, overall_status) "
                        "VALUES (:r, :m, :e, :s)"),
                   {"r": response_id, "m": mobile, "e": email, "s": "OPTED_OUT" if opted_out else None})
        db.execute(text("INSERT INTO lead_agent_intake (institute_id, external_id, audience_id, response_id) "
                        "VALUES (:i, :c, :a, :r)"),
                   {"i": INSTITUTE, "c": cand["id"], "a": AUDIENCE, "r": response_id})
        db.execute(text("UPDATE lead_candidate SET delivered_response_id = :r, delivered_at = now() WHERE id = :c"),
                   {"r": response_id, "c": cand["id"]})
        db.commit()
    return cand


def test_an_opt_out_in_the_crm_puts_the_organisation_on_the_do_not_contact_list(la_db):
    agent = make_world(la_db)
    _delivered_lead(la_db, agent, "gone.in", response_id="r-out", mobile="+91 98765 43210",
                    email=" Owner@Gone.in ", opted_out=True)
    _delivered_lead(la_db, agent, "maps-9.invalid", response_id="r-out2", mobile="9123456780", email=None,
                    opted_out=True)
    _delivered_lead(la_db, agent, "stays.in", response_id="r-in", mobile="9000000001", email="a@stays.in",
                    opted_out=False)
    with la_db() as db:
        added = store.sync_opt_outs(db, INSTITUTE)
        db.commit()
        supp = store.suppressed(db, INSTITUTE)
    assert supp["DOMAIN"] == {"gone.in"}  # never the reserved key of a listing
    assert supp["PHONE"] == {"9876543210", "9123456780"}
    assert supp["EMAIL"] == {"owner@gone.in"}
    assert added == 4
    with la_db() as db:
        assert store.sync_opt_outs(db, INSTITUTE) == 0  # once
        reasons = {r["reason"] for r in store.list_suppressions(db, INSTITUTE)}
    assert reasons == {"OPTED_OUT"}


def test_the_opt_out_sync_runs_at_most_every_half_hour(la_db, monkeypatch):
    calls = []
    monkeypatch.setattr(scheduler.store, "sync_opt_outs", lambda db, i: calls.append(i) or 0)
    scheduler._opt_out_synced.clear()
    scheduler.sync_opt_outs("inst-x", now=1000.0)
    scheduler.sync_opt_outs("inst-x", now=1500.0)
    scheduler.sync_opt_outs("inst-x", now=1000.0 + scheduler.OPT_OUT_SYNC_EVERY_S)
    assert calls == ["inst-x", "inst-x"]


# ------------------------------------------------------------------------------------ P9

def _charged(la_db, cand_id, credits="5.00"):
    with la_db() as db:
        db.execute(text("UPDATE lead_candidate SET credits_charged = :c, charged_at = now() WHERE id = :i"),
                   {"c": Decimal(credits), "i": cand_id})
        db.commit()


def test_a_wrong_number_with_no_other_phone_is_credited_back(la_db, monkeypatch):
    agent = make_world(la_db)
    bad = _delivered_lead(la_db, agent, "bad.in", response_id="r-bad", mobile="+91 98765 43210", email=None,
                          opted_out=False)
    good = _delivered_lead(la_db, agent, "good.in", response_id="r-good", mobile="9000000002", email=None,
                           opted_out=False)
    _charged(la_db, bad["id"])
    _charged(la_db, good["id"])
    with la_db() as db:
        db.execute(text("INSERT INTO ai_call_result (institute_id, phone_number, disposition, created_at) "
                        "VALUES (:i, '919876543210', 'Wrong_Number', now()), (:i, '919000000002', 'Interested', now())"),
                   {"i": INSTITUTE})
        db.commit()

    refunds = []

    class FakeCredits:
        def __init__(self, db):
            pass

        def refund_usage_charge(self, institute_id, key, credits, description):
            refunds.append((institute_id, key, credits, description))
            return type("R", (), {"credits_deducted": credits})()

    import app.services.credit_service as cs
    monkeypatch.setattr(cs, "CreditService", FakeCredits)

    assert billing.credit_back_bad_leads(agent) == 1
    assert refunds == [(INSTITUTE, billing.idempotency_key(bad["id"]), Decimal("5.00"),
                        "Lead Agent: credited back, the number we delivered was a wrong number")]
    with la_db() as db:
        row = db.execute(text("SELECT credits_charged, lead_json -> 'refund' ->> 'reason' FROM lead_candidate "
                              "WHERE id = :i"), {"i": bad["id"]}).first()
    assert row[0] == 0 and row[1] == "wrong_number"
    # Once: a second run finds nothing to credit back.
    assert billing.credit_back_bad_leads(agent) == 0
    assert len(refunds) == 1


def test_a_bounced_email_is_credited_back_only_when_the_lead_has_no_phone(la_db):
    agent = make_world(la_db)
    email_only = _delivered_lead(la_db, agent, "mailonly.in", response_id="r-mail", mobile=None,
                                 email="x@mailonly.in", opted_out=False)
    with_phone = _delivered_lead(la_db, agent, "both.in", response_id="r-both", mobile="9000000003",
                                 email="x@both.in", opted_out=False)
    _charged(la_db, email_only["id"])
    _charged(la_db, with_phone["id"])
    with la_db() as db:
        for i, r in enumerate(("r-mail", "r-both")):
            db.execute(text("INSERT INTO engagement_member (id, audience_response_id) VALUES (:m, :r)"),
                       {"m": f"m{i}", "r": r})
            db.execute(text("INSERT INTO engagement_action (id, member_id, error_message) VALUES (:a, :m, :e)"),
                       {"a": f"a{i}", "m": f"m{i}", "e": store.ENGINE_BOUNCED_REASON})
        db.commit()
        due = store.refundable_leads(db, agent["id"])
    assert [(d["id"], d["reason"]) for d in due] == [(email_only["id"], "bounced")]


def test_the_credit_back_window_is_fourteen_days(la_db):
    agent = make_world(la_db)
    old = _delivered_lead(la_db, agent, "old.in", response_id="r-old", mobile="9876500000", email=None,
                          opted_out=False)
    _charged(la_db, old["id"])
    with la_db() as db:
        db.execute(text("UPDATE lead_candidate SET delivered_at = now() - interval '20 days' WHERE id = :i"),
                   {"i": old["id"]})
        db.execute(text("INSERT INTO ai_call_result (institute_id, phone_number, disposition, created_at) "
                        "VALUES (:i, '9876500000', 'Wrong number', now())"), {"i": INSTITUTE})
        db.commit()
        assert store.refundable_leads(db, agent["id"]) == []


def test_a_listing_only_lead_is_judged_from_its_listing_with_no_invented_website(la_db):
    agent = make_world(la_db)
    org = {"domain": "maps-777.invalid", "website": None, "name": "Sharma Coaching Classes", "city": "Indore",
           "country": "India"}
    discovery_json = {"listing_only": True, "url": "https://maps.google.com/?cid=777",
                      "maps": {"phone": "+91 98765 43210", "type": "Coaching center", "rating": 4.6, "reviews": 120,
                               "address": "Vijay Nagar, Indore", "cid": "777"}}
    data = {"cand": {"id": "c1"}, "agent": agent, "org": org, "supp": {}, "own_extension_pages": 0}
    from app.services.lead_agent import engine_api
    out = research._judged_from_maps(
        data, name=org["name"], discovery=discovery_json, offer=engine_api.resolve_offer(agent["brief_json"]),
        brief=agent["brief_json"], plan={}, markets=agent["markets_json"], country="India",
        buyer_roles=[], hiring_roles=None, exclude=[], gate_cfg=research.gate_settings(agent))
    lead = out["lead_json"]
    assert lead["maps_only"] is True
    assert lead["organisation"]["website"] is None and lead["organisation"]["domain"] is None
    assert "no website" in lead["organisation"]["identity"]
    assert "invalid" not in str(lead.get("website") or "")
    assert out["status"] in ("REVIEW", "APPROVED", "REJECTED")
