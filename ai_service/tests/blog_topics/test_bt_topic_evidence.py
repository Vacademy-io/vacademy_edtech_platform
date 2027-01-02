"""The real words behind a topic, as the Blog engine page shows them."""
from __future__ import annotations

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))

from app.services.blog_topics import engine, finder  # noqa: E402


def test_signals_are_grouped_into_what_buyers_type_ask_and_read():
    signals = [
        {"source": "autocomplete", "text": "ca test series paper checking", "url": None, "meta_json": {}},
        {"source": "autocomplete", "text": "CA  test series paper checking", "url": None, "meta_json": {}},  # a repeat
        {"source": "paa", "text": "How long does checking take?", "url": "https://x.com/a", "meta_json": {}},
        {"source": "forum", "text": "Is paid checking worth it?", "url": "https://www.reddit.com/r/CAIndia/1",
         "meta_json": {}},
        {"source": "news", "text": "ICAI changes exam pattern", "url": "https://news.example/1", "meta_json": {}},
        {"source": "competitor_gap", "text": "best ai copy checking", "url": None,
         "meta_json": {"competitors": ["rival-a.com", "rival-b.com"]}},
        {"source": "search_console", "text": "ai copy checking", "url": None, "meta_json": {"impressions": 1200}},
        {"source": "site_gap", "text": "Pricing page", "url": "https://yourdomain.com/pricing/", "meta_json": {}},
    ]
    ev = engine.evidence(signals)
    assert [s["text"] for s in ev["searches"]] == ["ca test series paper checking", "ai copy checking"]
    assert ev["searches"][1]["where"] == "your site shown 1,200 times on Google"
    assert ev["questions"] == [
        {"text": "How long does checking take?", "url": "https://x.com/a", "where": "Google People also ask"},
        {"text": "Is paid checking worth it?", "url": "https://www.reddit.com/r/CAIndia/1", "where": "reddit.com"}]
    assert ev["news"][0]["where"] == "news.example"
    assert ev["competitors"][0]["where"] == "rival-a.com, rival-b.com"
    assert "site_gap" not in str(ev)  # shown as the page it leads to, not as evidence


def test_google_suggestions_join_the_searches_only_when_about_the_topic():
    assert finder.related("eklavvya pricing", "eklavvya price list")
    assert not finder.related("eklavvya pricing", "redoxfat price")
    assert not finder.related("ca test series paper checking", "rules in multiple choice test")
    ev = engine.with_suggestions({"searches": [{"text": "ai copy checking"}]}, ["AI copy checking", "ai copy checker free"])
    assert [s["text"] for s in ev["searches"]] == ["ai copy checking", "ai copy checker free"]
    assert ev["searches"][1]["where"] == "Google suggests"
    assert engine.with_suggestions({}, []) == {}


def test_the_trail_carries_the_evidence_and_one_summary_line():
    top = {"id": "t1", "primary_keyword": "k", "metrics_json": {"suggestions": ["k price"]}, "score_json": {}}
    trail = engine.research_trail({"found": {"autocomplete": 12, "forums": 20, "news": 20, "new": 0}, "considered": 11},
                                  top, 28, {"questions": [{"text": "Q?"}]})
    assert trail["evidence"] == {"questions": [{"text": "Q?"}], "searches": [{"text": "k price", "where": "Google suggests"}]}
    assert trail["summary"] == ("Read 52 searches, questions and news; compared 11 topics; "
                                "checked 28 existing posts so it is not a repeat.")
