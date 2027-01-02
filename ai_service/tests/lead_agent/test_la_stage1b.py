"""Stage 1b of the engagement plan, the Lead Agent: A3 (competitor users are prospects to switch), J1 (audiences
under one agent: an angle and a list each), J2 / J5 (new places inside the markets when the rings run out)."""
from __future__ import annotations

import asyncio
import json

import pytest
from sqlalchemy import text

from conftest import AUDIENCE, INSTITUTE, PLAN, make_candidate, make_world
from app.services.lead_agent import admin_core, audiences, delivery, frontier, llm, models, research, store
from app.services.lead_agent.engine import scoring
from app.services.lead_agent.engine.profiles import parse_profile
from app.services.lead_agent.engine.schemas import ProductProfile

SCHOOLS = {"name": "K-12 schools", "search_term": "school", "angle": "Parent updates and fee reminders in one app",
           "audience_id": "aud-schools"}
COACHING = {"name": "Coaching institutes", "search_term": "coaching institute",
            "angle": "Every enquiry followed up before a rival calls back"}
BRIEF2 = {"industries": [COACHING, SCHOOLS]}


# ------------------------------------------------------------------------------------ A3

def test_competitor_users_are_taken_by_default_and_judged_without_the_penalty():
    assert scoring.DEFAULT_GATE["auto_competitor_users"] is True
    assert models.Gate().auto_competitor_users is True
    scored = {"score": 32, "base_score": 52, "risk": scoring.RISK_COMPETITOR,
              "flags": ["competitor_platform:classplus"], "reach_level": "likely"}
    lead = {"contact_quality": {"level": "likely"}}
    decision, reasons = scoring.gate(scored, lead, {})
    assert decision == "AUTO" and any("competitor" in r for r in reasons)
    # an agent that saved it off keeps the penalty
    assert scoring.gate(scored, lead, {"auto_competitor_users": False})[0] == "REJECT"


def test_a_lead_on_a_competitor_says_what_it_would_switch_from():
    lead = {"platforms": [{"key": "classplus", "name": "Classplus", "kind": "lms"},
                          {"key": "razorpay", "name": "Razorpay", "kind": "payments"}]}
    assert audiences.switch_from(lead, {"flags": ["competitor_platform:classplus", "micro"]}) == "Classplus"
    assert audiences.switch_from(lead, {"flags": ["micro"]}) is None
    assert audiences.switch_from({}, {"flags": ["competitor_platform:appx"]}) == "appx"


# ------------------------------------------------------------------------------------ J1

def _cand(**disc):
    return {"discovery_json": disc, "org_name": "Bright Future"}


def test_a_lead_is_tagged_with_the_audience_it_was_found_as():
    assert audiences.find(_cand(term="school"), {}, BRIEF2) is SCHOOLS
    # a frontier kind the brief does not name: the Maps category shows the audience
    assert audiences.find(_cand(term="cbse school", maps={"type": "School"}), {}, BRIEF2) is SCHOOLS
    # a web lead: what its site says it is
    lead = {"organisation": {"name": "Apex Classes", "what_they_do": "JEE and NEET coaching institute"}}
    assert audiences.find(_cand(query="x"), lead, BRIEF2) is COACHING
    # nothing shows it and the brief has two: no audience (the agent's list, the general pitch)
    assert audiences.find(_cand(query="x"), {"organisation": {"name": "Acme"}}, BRIEF2) is None
    # one industry: every lead is that audience
    assert audiences.find(_cand(query="x"), {}, {"industries": [COACHING]}) is COACHING


def test_the_tag_carries_the_angle_and_the_list():
    out = audiences.tag(_cand(term="school"), {"platforms": []}, BRIEF2, {"flags": []})
    assert out["audience"] == {"name": "K-12 schools", "angle": SCHOOLS["angle"], "audience_id": "aud-schools"}
    assert "switch_from" not in out
    out = audiences.tag(_cand(term="coaching institute"), {}, BRIEF2, None)
    assert out["audience"]["audience_id"] is None


def test_delivery_goes_to_the_audiences_list_as_the_brief_says_now():
    agent = {"audience_id": "aud-main", "brief_json": BRIEF2}
    cand = {"lead_json": {"audience": {"name": "K-12 schools", "audience_id": "aud-old"}}}
    assert audiences.list_for(cand, agent) == "aud-schools"
    cand = {"lead_json": {"audience": {"name": "Coaching institutes"}}}
    assert audiences.list_for(cand, agent) == "aud-main"
    assert audiences.list_for({"lead_json": {}}, agent) == "aud-main"
    cand = {"lead_json": {"audience": {"name": "An audience since removed"}}}
    assert audiences.list_for(cand, agent) == "aud-main"


def test_the_brief_keeps_an_angle_and_a_list_per_industry():
    i = models.Industry(name="Schools", search_term="school", angle="x" * 300, audience_id="aud-2")
    assert i.angle and i.audience_id == "aud-2"
    with pytest.raises(ValueError):
        models.Industry(name="Schools", search_term="school", angle="x" * 301)
    assert models.Industry(name="Schools", search_term="school").audience_id is None


def test_the_ai_suggestion_proposes_an_angle_per_industry():
    reply = {"summary": "s", "industries": [{"name": "Schools", "search_term": "school", "fit": "high", "why": "w",
                                             "products": [], "buyer_roles": [], "hiring_phrases": [],
                                             "need_phrases": [], "angle": "  Parent   updates  "}],
             "keywords": []}
    data = parse_profile(ProductProfile.model_validate(reply))
    assert data["industries"][0]["angle"] == "Parent updates"


class Intake:
    def __init__(self, monkeypatch, missing=(), why="HTTP 400 Lead list not found in this institute"):
        self.calls, self.missing, self.why = [], set(missing), why

        async def existing(institute_id, phones, emails, domains=None):
            return {"phones": [], "emails": []}
        monkeypatch.setattr(admin_core, "existing_contacts", existing)
        monkeypatch.setattr(admin_core, "bulk_intake", self.intake)

    async def intake(self, institute_id, audience_id, rows):
        if audience_id in self.missing:
            raise admin_core.AdminCoreError("/bulk-intake: " + self.why)
        self.calls.append((audience_id, sorted(r["external_id"] for r in rows), rows))
        return [{"external_id": r["external_id"], "status": "CREATED", "response_id": "r-" + r["external_id"][:6]}
                for r in rows]


def _lead(name, audience=None, switch=None):
    lead = {"organisation": {"name": name, "website": f"https://{name}.in/", "city": "Indore"},
            "contacts": [{"kind": "institute_phone", "value": "+91 98765 1" + str(abs(hash(name)) % 10000).zfill(4),
                          "quality": "likely", "person": None}],
            "contact_quality": {"level": "likely", "label": "Desk"}, "phone_region": "IN"}
    if audience:
        lead["audience"] = {"name": audience}
    if switch:
        lead["switch_from"] = switch
    return lead


@pytest.fixture
def free(monkeypatch):
    from app.services.lead_agent import billing
    monkeypatch.setattr(billing, "charge", lambda cand, agent: None)
    monkeypatch.setattr(billing, "wallet_room", lambda agent: (None, None))
    monkeypatch.setattr(billing, "cap_room", lambda agent: None)


def _two_audience_agent(la_db):
    agent = make_world(la_db, plan=PLAN, quota=10)
    with la_db() as db:
        db.execute(text("INSERT INTO audience (id, institute_id, campaign_name) VALUES ('aud-schools', :i, 'Schools') "
                        "ON CONFLICT DO NOTHING"), {"i": INSTITUTE})
        brief = {**agent["brief_json"], "industries": [COACHING, SCHOOLS]}
        db.execute(text("UPDATE lead_agent SET brief_json = CAST(:b AS jsonb) WHERE id = :a"),
                   {"b": json.dumps(brief), "a": agent["id"]})
        db.commit()
        return store.get_agent(db, agent["id"])


def test_each_audiences_leads_go_to_its_own_list(la_db, monkeypatch, free):
    agent = _two_audience_agent(la_db)
    a = make_candidate(la_db, agent, "apex.in", status="APPROVED", score=70, decision="AUTO",
                       lead_json=_lead("apex", "Coaching institutes", "Classplus"), score_json={"score": 70})
    b = make_candidate(la_db, agent, "dps.in", status="APPROVED", score=65, decision="AUTO",
                       lead_json=_lead("dps", "K-12 schools"), score_json={"score": 65})
    intake = Intake(monkeypatch)
    out = asyncio.run(delivery.deliver(agent, ignore_window=True))
    assert out["delivered"] == 2
    lists = {lst: ids for lst, ids, _rows in intake.calls}
    assert lists == {AUDIENCE: [a["id"]], "aud-schools": [b["id"]]}
    rows = {r["external_id"]: r for _l, _i, rs in intake.calls for r in rs}
    assert rows[a["id"]]["custom_fields"]["la_audience"] == "Coaching institutes"
    assert rows[a["id"]]["custom_fields"]["la_switch_from"] == "Classplus"
    assert rows[b["id"]]["custom_fields"]["la_switch_from"] == ""


@pytest.mark.parametrize("why", ["HTTP 400 Lead list not found in this institute", "HTTP 409 Lead list is not active"])
def test_an_audience_list_that_is_gone_falls_back_to_the_agents_list(la_db, monkeypatch, free, why):
    agent = _two_audience_agent(la_db)
    b = make_candidate(la_db, agent, "dps.in", status="APPROVED", score=65, decision="AUTO",
                       lead_json=_lead("dps", "K-12 schools"), score_json={"score": 65})
    intake = Intake(monkeypatch, missing={"aud-schools"}, why=why)
    out = asyncio.run(delivery.deliver(agent, ignore_window=True))
    assert out["delivered"] == 1 and [c[0] for c in intake.calls] == [AUDIENCE]
    assert b["id"] in intake.calls[0][1]


def test_research_saves_the_audience_on_the_lead(la_db):
    agent = _two_audience_agent(la_db)
    cand = make_candidate(la_db, agent, "dps.in", status="RESEARCHING")
    with la_db() as db:
        db.execute(text("UPDATE lead_candidate SET discovery_json = CAST(:d AS jsonb) WHERE id = :c"),
                   {"d": json.dumps({"term": "school"}), "c": cand["id"]})
        db.commit()
        cand = store.get_candidate(db, cand["id"])
    result = {"status": "APPROVED", "decision": "AUTO", "score": 66,
              "score_json": {"score": 66, "flags": ["competitor_platform:teachmint"]},
              "lead_json": {"organisation": {"name": "DPS"},
                            "platforms": [{"key": "teachmint", "name": "Teachmint"}]}, "stage": None}
    assert research._save(cand, agent, result) == "APPROVED"
    with la_db() as db:
        lead = store.get_candidate(db, cand["id"])["lead_json"]
    assert lead["audience"]["name"] == "K-12 schools" and lead["audience"]["angle"] == SCHOOLS["angle"]
    assert lead["switch_from"] == "Teachmint"


# ------------------------------------------------------------------------------------ J2 / J5

def test_a_place_must_look_like_a_place_and_be_new():
    used = {"indore"}
    assert frontier.valid_place("Alwar, Rajasthan", used) == "Alwar, Rajasthan"
    assert frontier.valid_place("  Kothrud,  Pune ", used) == "Kothrud, Pune"
    assert frontier.valid_place("Indore", used) is None
    assert frontier.valid_place("", used) is None
    assert frontier.valid_place("https://evil.example", used) is None
    assert frontier.valid_place("1234", used) is None
    assert frontier.market_lines([{"country": "India", "state": "Rajasthan"}, {"country": "UAE"}]) == \
        ["Rajasthan, India", "UAE"]


def _city_agent(la_db):
    agent = make_world(la_db, plan=PLAN, quota=10)  # Indore: no rings
    with la_db() as db:
        db.execute(text("UPDATE lead_agent SET cursor_json = '{\"maps_page\": 2}' WHERE id = :a"), {"a": agent["id"]})
        db.commit()
        return store.get_agent(db, agent["id"])


def test_a_market_with_no_rings_gets_new_places_inside_it_once_a_day(la_db, monkeypatch):
    agent = _city_agent(la_db)
    asked = []

    async def ask(system, user, output, **kw):
        asked.append(user)
        if output is frontier.FrontierPlaces:
            return frontier.FrontierPlaces(places=["Vijay Nagar, Indore", "Palasia, Indore", "Indore", "??"])
        raise llm.LLMUnavailable("no kinds in this test")
    monkeypatch.setattr(llm, "ask", ask)
    out = asyncio.run(frontier.maintain(agent, agent["plan_json"]))
    assert out["new_places"] == ["Vijay Nagar, Indore", "Palasia, Indore"]
    with la_db() as db:
        cells = sorted(r[0] for r in db.execute(text("SELECT place FROM lead_search_cell")).fetchall())
    assert cells == ["Palasia, Indore", "Vijay Nagar, Indore"]
    assert "MARKETS (stay inside these)" in asked[0] and "Indore" in asked[0]
    # once a day
    n = len(asked)
    assert "new_places" not in asyncio.run(frontier.maintain(agent, agent["plan_json"]))
    assert not [u for u in asked[n:] if "MARKETS" in u]


def test_another_market_forgets_the_old_markets_places(la_db, monkeypatch):
    agent = _city_agent(la_db)
    frontier.save_state(agent["id"], {"active": True, "key": "old-plan", "rings": 3,
                                      "ai_places": ["Alwar, Rajasthan"], "places_day": "2099-01-01"})

    async def ask(system, user, output, **kw):
        raise llm.LLMUnavailable("none")
    monkeypatch.setattr(llm, "ask", ask)
    asyncio.run(frontier.maintain(agent, agent["plan_json"]))
    state = frontier.load_state(agent["id"])
    assert state["ai_places"] == [] and state["rings"] == 0


def test_a_server_error_on_an_audience_list_is_not_redirected(la_db, monkeypatch, free):
    agent = _two_audience_agent(la_db)
    make_candidate(la_db, agent, "dps.in", status="APPROVED", score=65, decision="AUTO",
                   lead_json=_lead("dps", "K-12 schools"), score_json={"score": 65})
    intake = Intake(monkeypatch, missing={"aud-schools"}, why="HTTP 500 boom")
    out = asyncio.run(delivery.deliver(agent, ignore_window=True))
    assert out["failed"] == 1 and intake.calls == []  # retried later, to the same list


def test_new_kinds_are_searched_in_the_ais_places_too():
    state = {"ai_places": ["Palasia, Indore"], "rings": 0}
    assert frontier.opened_places([{"country": "India", "city": "Indore"}], ["Indore"], state) == \
        ["Indore", "Palasia, Indore"]
