"""2026-12-11: a plain yes counts only for the question the agent's own script names
("YES COUNTS WHEN ASKED: ..."). Without that line nothing changes."""
import asyncio
from types import SimpleNamespace

import pytest

from app import report

LABELS = ["Interested_Course_Named", "Interested_No_Course", "Callback", "Not_Interested", "Incomplete"]
NAMED = "क्या आप Bihar Student Credit Card Scheme से college में admission लेना चाहते हैं?"
SCRIPT = f"You are Aarushi.\nOUTCOME\n- Incomplete: never answered.\nYES COUNTS WHEN ASKED: {NAMED}\nBe warm."
ASK = "नमस्ते! " + NAMED
COURSE = "बहुत अच्छा। आप कौन सा course करना चाहते हैं — BBA, BCA?"


def _call(*turns, **agent):
    return SimpleNamespace(
        context={"agent": {**dict(systemPrompt=SCRIPT, dispositions=list(LABELS)), **agent}}, corr="c",
        transcript=[{"role": "assistant" if i % 2 == 0 else "user", "text": t} for i, t in enumerate(turns)])


def _settle(monkeypatch, outcome, label="Incomplete", answer=None):
    asked = []

    async def fake(s, base_url, api_key, model, prompt, corr):
        asked.append(prompt)
        if isinstance(answer, Exception):
            raise answer
        return {"disposition": answer}
    monkeypatch.setattr(report, "_analysis_request", fake)
    a = {"disposition": label, "summary": "s", "callbackRequested": False}
    asyncio.run(report._settle_named_yes(a, outcome))
    return a, asked


@pytest.mark.parametrize("ask", [
    ASK, "तो क्या आपको college में admission लेना है?",
    "मैं यहीं हूँ। क्या आपको Bihar Student Credit Card से admission लेना है?",
    "क्या आप college में admission लेना चाहेंगे — हाँ या नहीं?"])
@pytest.mark.parametrize("yes", ["हाँ।", "जी।", "Yes."])
def test_yes_to_the_named_question_counts_in_any_wording(monkeypatch, ask, yes):
    a, asked = _settle(monkeypatch, _call(ask, yes, COURSE))
    assert a["disposition"] == "Interested_No_Course" and a["followUp"] == "CALL" and asked == []


@pytest.mark.parametrize("script, ask, other", [
    ("YES COUNTS WHEN ASKED: क्या आप loan लेना चाहते हैं?", "तो आपको loan लेना है?", "क्या आप insurance लेना चाहते हैं?"),
    ("- YES COUNTS WHEN ASKED: क्या आप demo देखना चाहेंगे?", "क्या आप हमारा demo देखना चाहते हैं?", "क्या आप teacher हैं?"),
    ("**Yes counts when asked:** Would you like to join a trial class?", "So would you like to join the trial class?",
     "Are you a teacher?"),
    ("YES COUNTS WHEN ASKED: क्या आप course करना चाहेंगे? | क्या आप इसमें interested हैं?",
     "क्या आप इसमें interested हैं?", "आप कौन सा course करना चाहेंगे?"),
    ("YES COUNTS WHEN ASKED: क्या आप हमारे कॉलेज में किसी कोर्स में एडमिशन लेना चाहेंगे?",
     "काशी Institute एक ए ग्रेड college है। क्या आप हमारे कॉलेज में किसी कोर्स में एडमिशन लेना चाहेंगे??",
     "आप कौन सा कोर्स करना चाहेंगे??")])
def test_any_agent_names_its_own_question(monkeypatch, script, ask, other):
    agent = dict(systemPrompt="Hi.\n" + script + "\nBye.", dispositions=["Interested", "Not_Interested", "Incomplete"])
    assert _settle(monkeypatch, _call(ask, "हाँ।", "ठीक है।", **agent))[0]["disposition"] == "Interested"
    assert _settle(monkeypatch, _call(other, "हाँ।", "ठीक है।", **agent))[0]["disposition"] == "Incomplete"


@pytest.mark.parametrize("turns", [
    (ASK + " हेलो? क्या आप मुझे सुन पा रहे हैं?", "हाँ।", COURSE),
    (COURSE, "हाँ।", "course बता दीजिए।"),
    ("मैं आरुषि बोल रही हूँ।", "हाँ।", COURSE),
    ("क्या आपका admission हो गया?", "हाँ।", "ठीक है।"),
    ("क्या आप college में admission नहीं लेना चाहते?", "हाँ।", "ठीक है।"),
    (ASK, "Hello.", COURSE, "हाँ।", "जी।"),
    (ASK, "हाँ?", COURSE), (ASK, "अच्छा।", COURSE),
    (ASK, "नहीं।", COURSE), (ASK, "जी ना।", COURSE), (ASK, "हाँ नहीं", COURSE)])
def test_every_other_yes_is_unchanged(monkeypatch, turns):
    a, asked = _settle(monkeypatch, _call(*turns), answer="Interested_No_Course")
    assert a == {"disposition": "Incomplete", "summary": "s", "callbackRequested": False} and asked == []


def test_more_words_after_the_yes_are_checked(monkeypatch):
    call = _call(ASK, "हाँ।", COURSE, "हम तो 60 साल के हैं", "धन्यवाद")
    a, asked = _settle(monkeypatch, call, answer="Incomplete")
    assert a["disposition"] == "Incomplete" and a["summary"] == "s" and len(asked) == 1 and NAMED in asked[0]
    assert _settle(monkeypatch, call, answer="Interested_No_Course")[0]["disposition"] == "Interested_No_Course"


@pytest.mark.parametrize("answer", [RuntimeError("429"), "Interested_Course_Named", "Not_Interested", ""])
def test_a_failed_or_foreign_answer_keeps_incomplete(monkeypatch, answer):
    a, _ = _settle(monkeypatch, _call(ASK, "हाँ।", COURSE, "दुकान पर हूँ", "ठीक है"), answer=answer)
    assert a["disposition"] == "Incomplete"


@pytest.mark.parametrize("label", LABELS[:-1])
def test_only_incomplete_is_ever_touched(monkeypatch, label):
    a, asked = _settle(monkeypatch, _call(ASK, "हाँ।", COURSE), label, "Interested_No_Course")
    assert a == {"disposition": label, "summary": "s", "callbackRequested": False} and asked == []


@pytest.mark.parametrize("agent", [
    dict(systemPrompt=SCRIPT.replace("YES COUNTS", "Yes never counts")), dict(systemPrompt=None),
    dict(systemPrompt="YES COUNTS WHEN ASKED:\nBe warm."), dict(systemPrompt="YES COUNTS WHEN ASKED: क्या आप हैं?"),
    dict(dispositions=["Not_Interested", "Incomplete"]), dict(dispositions=None),
    dict(dispositions=["Interested_Now", "Interested_Later", "Incomplete"])])
def test_without_the_line_or_one_clear_label_nothing_changes(monkeypatch, agent):
    a, asked = _settle(monkeypatch, _call(ASK, "हाँ।", COURSE, **agent), answer="Interested_No_Course")
    assert a["disposition"] == "Incomplete" and asked == []
