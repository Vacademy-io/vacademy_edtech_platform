"""The enquiry date and source in the prompt (call 6313b454, 2026-10-10).

The parent asked "कब inquiry किए थे?", "कब?", "किस महीने में?" and the bot could only
repeat "आपने Example Academy में live classes के लिए inquiry की थी" — three times — before
"Not interested madam." admin_core now sends a leadEnquiry block; the bot turns it into
one prompt line. The date is stated ONLY when admin_core marked it genuine: most leads
called that week came from a bulk import whose stamp is the import day.
"""
from datetime import datetime, timedelta, timezone
from zoneinfo import ZoneInfo

import app.bot as b

IST = ZoneInfo("Asia/Kolkata")


def _iso(days_ago: int) -> str:
    return (datetime.now(timezone.utc) - timedelta(days=days_ago)).isoformat().replace("+00:00", "Z")


def test_genuine_date_is_named_with_source_and_age():
    ctx = {"instituteName": "Example Academy",
           "leadEnquiry": {"sourceType": "META_LEAD_ADS", "dateKnown": True, "submittedAt": _iso(13)}}
    line = b._lead_enquiry_line(ctx)
    day = (datetime.now(timezone.utc) - timedelta(days=13)).astimezone(IST).date()
    assert day.strftime("%A %-d %B %Y") in line, line
    assert "13 days ago" in line or "12 days ago" in line or "14 days ago" in line
    assert "Example Academy's ads on Facebook or Instagram" in line
    # Which of the two apps is not on record; the probe heard "Facebook पर" alone.
    assert "always name both: 'Facebook या Instagram'" in line
    assert "ONLY if they ask" in line
    assert "do not repeat it word for word" in line


def test_imported_lead_never_gets_a_date():
    recorded = datetime.now(timezone.utc) - timedelta(days=96)
    ctx = {"instituteName": "Example Academy",
           "leadEnquiry": {"sourceType": "AUDIENCE_CAMPAIGN", "dateKnown": False,
                           "recordedAt": recorded.isoformat()}}
    line = b._lead_enquiry_line(ctx)
    assert "some months ago" in line
    assert "NOT on record" in line
    # The import day must not leak in any form.
    assert recorded.astimezone(IST).strftime("%B") not in line, line
    assert recorded.astimezone(IST).strftime("%-d %B") not in line
    assert "an enquiry form for Example Academy" in line


def test_recent_import_says_some_time_ago():
    ctx = {"leadEnquiry": {"sourceType": "WEBSITE", "dateKnown": False, "recordedAt": _iso(10)}}
    line = b._lead_enquiry_line(ctx)
    assert "some time ago" in line and "some months ago" not in line
    assert "the enquiry form on the institute's website" in line


def test_date_known_flag_must_be_true_to_name_a_date():
    """A missing or malformed flag is treated as unknown, never as genuine."""
    ctx = {"leadEnquiry": {"sourceType": "META_LEAD_ADS", "submittedAt": _iso(5)}}
    line = b._lead_enquiry_line(ctx)
    assert "NOT on record" in line
    ctx["leadEnquiry"]["dateKnown"] = "true"
    assert "NOT on record" in b._lead_enquiry_line(ctx)


def test_bad_timestamp_falls_back_to_unknown():
    ctx = {"leadEnquiry": {"sourceType": "META_LEAD_ADS", "dateKnown": True, "submittedAt": "garbage"}}
    assert "NOT on record" in b._lead_enquiry_line(ctx)


def test_no_block_adds_nothing():
    assert b._lead_enquiry_line({}) == ""
    assert b._lead_enquiry_line({"leadEnquiry": None}) == ""
    assert b._lead_enquiry_line({"leadEnquiry": {}}) == ""


def test_ago_wording():
    assert b._ago(0) == "today"
    assert b._ago(1) == "yesterday"
    assert b._ago(9) == "9 days ago"
    assert b._ago(21) == "about 3 weeks ago"
    assert b._ago(96) == "about 3 months ago"


def _agent(prompt: str) -> dict:
    return {"name": "Shreya", "systemPrompt": prompt, "direction": "OUTBOUND", "openingLine": "Hi!"}


def test_prompt_carries_the_line_in_both_branches_and_only_when_sent():
    enq = {"sourceType": "META_LEAD_ADS", "dateKnown": True, "submittedAt": _iso(20)}
    for prompt in ("Bot: Hi! " * 80, "short"):          # authored script, thin prompt
        with_it = b.build_system_prompt({"agent": _agent(prompt), "instituteName": "Example Academy",
                                         "leadFields": {"Class": "9"}, "leadEnquiry": enq})
        assert "WHEN AND WHERE THEY ENQUIRED" in with_it
        # Sits right after what we already know about the lead.
        assert with_it.index("What you ALREADY KNOW") < with_it.index("WHEN AND WHERE THEY ENQUIRED")
        without = b.build_system_prompt({"agent": _agent(prompt), "instituteName": "Example Academy",
                                         "leadFields": {"Class": "9"}})
        assert "WHEN AND WHERE THEY ENQUIRED" not in without


# ── Lead Agent prospects (cold, found by research; never enquired) ─────────────

def _prospect_ctx(**kw):
    c = {"instituteName": "Example Academy",
         # Delivered 10 at a time, so admin_core marks the date genuine.
         "leadEnquiry": {"sourceType": "LEAD_AGENT", "dateKnown": True, "submittedAt": _iso(2)},
         "leadFields": {"Organisation": "Sunrise Coaching", "City": "Jaipur",
                        "Why this lead": "Admissions open; enquiry form on site",
                        "Lead score": "57", "How to reach": "front desk",
                        "Other contacts": "+91 98xxxxxxx (owner)", "Source page": "https://x.example"}}
    c.update(kw)
    return c


def test_prospect_is_never_told_it_enquired():
    line = b._lead_enquiry_line(_prospect_ctx())
    assert "NEVER contacted Example Academy" in line
    assert "public sources" in line
    assert "They enquired through" not in line
    assert "an enquiry form for" not in line
    # No date at all: it is the delivery day, not an enquiry day.
    day = (datetime.now(timezone.utc) - timedelta(days=2)).astimezone(IST).date()
    assert day.strftime("%B") not in line


def test_prospect_fields_are_research_not_form_answers():
    line = b._lead_fields_line(_prospect_ctx())
    assert "RESEARCH" in line and "NOT their words" in line
    assert "from the form they filled" not in line
    assert "Organisation: Sunrise Coaching" in line and "Why this lead" in line
    # Bookkeeping stays out of the prompt.
    for internal in ("Lead score", "How to reach", "Other contacts", "Source page", "98xxxxxxx"):
        assert internal not in line, internal


def test_prospect_detected_from_fields_when_enquiry_block_missing():
    ctx = _prospect_ctx()
    del ctx["leadEnquiry"]
    assert b._is_cold_prospect(ctx)
    assert "RESEARCH" in b._lead_fields_line(ctx)
    # One marker label alone is not enough: an institute may have its own "Lead score" field.
    assert not b._is_cold_prospect({"leadFields": {"Lead score": "80", "Class": "9"}})


def test_real_enquirer_unchanged():
    ctx = {"instituteName": "Example Academy",
           "leadEnquiry": {"sourceType": "WEBSITE", "dateKnown": True, "submittedAt": _iso(3)},
           "leadFields": {"Class": "9", "Lead score": "80"}}
    assert not b._is_cold_prospect(ctx)
    assert "They enquired through the enquiry form on Example Academy's website" in b._lead_enquiry_line(ctx)
    assert b._lead_fields_line(ctx).startswith("What you ALREADY KNOW about this person (from the form")
    assert "Lead score: 80" in b._lead_fields_line(ctx)


def test_prospect_prompt_never_makes_the_enquiry_the_reason():
    for prompt in ("Bot: Hi! " * 80, "short"):
        p = b.build_system_prompt({**_prospect_ctx(), "agent": _agent(prompt)})
        assert "HOW YOU GOT THEIR NUMBER" in p
        assert "WHEN AND WHERE THEY ENQUIRED" not in p
        assert "from the form they filled" not in p
        assert "that this person enquired, exactly as the enquiry details" not in p


def test_lead_source_placeholder_is_neutral_for_a_prospect():
    assert b._fill_placeholders("{{lead_source}}", _prospect_ctx()) == "aapki online listing"
    assert b._fill_placeholders("{{lead_source}}", {"leadFields": {"Class": "9"}}) == "apni enquiry"
