"""Existing customers are never prospected (gaps addendum P2).

A paying institute is not a lead in the platform seller's own CRM, so the existing-contacts check never
found it and the platform's Lead Agent could cold-pitch a customer. admin_core now also answers, for a
platform seller institute only, which phones, emails and domains belong to an institute already on the
platform. Research skips such an organisation before any AI spend, and delivery checks again.

No database: these cover the pieces around the one existing-contacts call.
"""
from __future__ import annotations

import asyncio

from app.services.lead_agent import admin_core, delivery, research


def test_existing_contacts_sends_domains_and_reads_the_customer_answer(monkeypatch):
    sent = {}

    async def fake_post(path, body, timeout):
        sent.update(path=path, body=body)
        return {"phones": ["9876512345"], "emails": ["INFO@X.IN"], "customer_domains": ["Winners.in"],
                "customers": ["WiNNERS Institute"]}
    monkeypatch.setattr(admin_core, "_post", fake_post)
    got = asyncio.run(admin_core.existing_contacts("inst", ["9876512345"], ["info@x.in"], domains=["winners.in"]))
    assert sent["path"] == "/existing-contacts"
    assert sent["body"] == {"institute_id": "inst", "phones": ["9876512345"], "emails": ["info@x.in"],
                            "domains": ["winners.in"]}
    assert got["emails"] == ["info@x.in"]
    assert got["customer_domains"] == ["winners.in"] and got["customers"] == ["WiNNERS Institute"]
    assert got["customer_phones"] == [] and got["customer_emails"] == []


def test_an_older_admin_core_answer_has_no_customers(monkeypatch):
    async def fake_post(path, body, timeout):
        return {"phones": [], "emails": []}
    monkeypatch.setattr(admin_core, "_post", fake_post)
    got = asyncio.run(admin_core.existing_contacts("inst", [], [], domains=["x.in"]))
    assert research._customer_match(got) is None


def test_no_domains_keeps_the_old_body(monkeypatch):
    sent = {}

    async def fake_post(path, body, timeout):
        sent.update(body)
        return {}
    monkeypatch.setattr(admin_core, "_post", fake_post)
    asyncio.run(admin_core.existing_contacts("inst", ["9876512345"], []))
    assert "domains" not in sent
    # Nothing at all to ask: no call.
    sent.clear()
    assert asyncio.run(admin_core.existing_contacts("inst", [], [], domains=[])) == {"phones": [], "emails": []}
    assert sent == {}


def test_research_looks_up_the_domain_even_without_a_usable_contact():
    asked = []

    def known(phones, emails, domains):
        asked.append((phones, emails, domains))
        return {"customer_domains": ["winners.in"], "customers": ["WiNNERS Institute"]}
    found = research._known_lookup(known, set(), set(), "winners.in")
    assert asked == [([], [], ["winners.in"])]
    match = research._customer_match(found)
    skipped = research._skipped_as_customer(match)
    assert skipped["status"] == "SKIPPED" and skipped["lead_json"] is None and skipped["decision"] is None
    assert skipped["delivery_note"] == "Already a customer on the platform (WiNNERS Institute)"
    assert skipped["score_json"]["already_a_customer"]["customer_domains"] == ["winners.in"]


def test_a_customer_name_is_optional_and_leads_still_count():
    found = {"phones": ["9876512345"], "emails": [], "customer_phones": ["9876512345"], "customers": []}
    assert research._skipped_as_customer(research._customer_match(found))["delivery_note"] == \
        research.ALREADY_A_CUSTOMER
    # Not a customer: the leads check answers as before.
    found = {"phones": ["9876512345"], "emails": []}
    assert research._customer_match(found) is None
    assert research._shared_with_leads(found, {"9876512345"}, set()) == (["9876512345"], [])


def test_a_failed_lookup_lets_research_carry_on():
    def known(*a):
        raise RuntimeError("admin_core down")
    assert research._known_lookup(known, {"9876512345"}, set(), "x.in") is None
    assert research._customer_match(None) is None and research._shared_with_leads(None, set(), set()) is None


def test_old_helper_still_answers_leads_only():
    asked = []

    def known(phones, emails, domains):
        asked.append(domains)
        return {"phones": ["9876512345"]}
    assert research._already_in_leads(known, {"9876512345"}, set()) == (["9876512345"], [])
    assert asked == [[]]


def test_delivery_row_domain():
    by_id = {"c1": {"org_domain": "WWW.Winners.in"}, "c2": {"org_domain": None}}
    assert delivery._row_domain({"external_id": "c1"}, by_id) == "winners.in"
    assert delivery._row_domain({"external_id": "c2"}, by_id) is None
    assert delivery._row_domain({"external_id": "c3"}, by_id) is None
