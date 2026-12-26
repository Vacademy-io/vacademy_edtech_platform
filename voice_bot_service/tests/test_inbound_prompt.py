"""An inbound call is told it is inbound (2026-12-25).

Every call with a phone number was told "You dialled this call to <number>",
inbound ones too; and a script of 600+ characters — every real agent — got no
sentence saying the person had called US. Kashi's inbound line (one number,
an IVR step, the outbound agent) answered callers with the outbound pitch.
"""
import app.bot as b
from app.agent_domain import EDUCATION, GENERAL, agent_domain

PHONE = "919800000000"
LONG = "You are Asha from Test Academy. Ask whether they want admission. " * 20
SHORT = "You are Asha from Test Academy."


def _prompt(direction, script=LONG, phone=PHONE, opening="नमस्ते! मैं Test Academy से Asha बोल रही हूँ।"):
    ctx = {"instituteName": "Test Academy", "leadPhone": phone,
           "agent": {"name": "Asha", "systemPrompt": script, "openingLine": opening}}
    if direction is not None:
        ctx["direction"] = direction
    return b.build_system_prompt(ctx)


def test_an_outbound_prompt_is_byte_for_byte_what_it_was():
    out = _prompt("OUTBOUND")
    assert f"- You dialled this call to {PHONE}. If they want something sent to" in out
    assert "INCOMING call" not in out and "called you from" not in out
    assert _prompt(None) == out, "no direction means outbound, as before"
    assert _prompt("outbound") == out


def test_an_inbound_call_with_an_authored_script_is_told_who_called_whom():
    p = _prompt("INBOUND")
    assert "You dialled this call" not in p
    assert f"- This person called you from {PHONE}. If they want something sent to" in p
    assert "This is an INCOMING call" in p and "you did not place this call" in p
    assert "returning a missed call" in p
    # the script still leads; the sentence sits right after the authoritative line
    assert p.index(LONG.strip()[:40]) < p.index("This is an INCOMING call")
    assert p.index("AUTHORITATIVE") < p.index("This is an INCOMING call")
    assert _prompt("inbound") == p


def test_a_thin_script_keeps_its_own_inbound_sentence_and_gets_the_true_number_line():
    p = _prompt("INBOUND", script=SHORT)
    assert "This person has CALLED your organisation" in p
    assert "This is an INCOMING call" not in p, "one sentence about the direction, not two"
    assert "You dialled this call" not in p and f"called you from {PHONE}" in p
    out = _prompt("OUTBOUND", script=SHORT)
    assert "You are PROACTIVELY CALLING this person" in out and "You dialled this call" in out


def test_without_a_number_there_is_no_number_line_either_way():
    for d in ("INBOUND", "OUTBOUND"):
        p = _prompt(d, phone="")
        assert "You dialled this call" not in p and "called you from" not in p


def test_the_agents_domain_does_not_change_with_the_direction_of_the_call():
    """admin_core replaces openingLine with the incoming-call line and sends the
    normal one as outboundOpeningLine: an agent whose only education word is in
    its normal opening must stay an education agent on inbound calls."""
    base = {"name": "Riya", "systemPrompt": "Be brief and polite. Help the caller. " * 20,
            "dispositions": ["Done"], "extractionQuestions": []}
    outbound = {**base, "openingLine": "You asked about admission for your child."}
    assert agent_domain(outbound) == EDUCATION
    inbound_before = {**base, "openingLine": "Thank you for calling Bright Path, Riya here."}
    assert agent_domain(inbound_before) == GENERAL, "the case the reviewer found"
    inbound = {**inbound_before, "outboundOpeningLine": outbound["openingLine"]}
    assert agent_domain(inbound) == EDUCATION


def test_an_incoming_calls_line_alone_does_not_make_an_education_agent():
    """The other way round: an agent that is not about education, whose line for
    incoming calls happens to hold an education word. With its normal line sent
    alongside, incoming calls are judged as its outgoing calls are."""
    base = {"name": "Riya", "systemPrompt": "Be brief and polite. Help the caller. " * 20,
            "dispositions": ["Done"], "extractionQuestions": []}
    outbound = {**base, "openingLine": "Hello, this is Riya from Bright Path Clinic."}
    assert agent_domain(outbound) == GENERAL
    inbound = {**base, "openingLine": "Bright Path Clinic, admission desk, Riya here.",
               "outboundOpeningLine": outbound["openingLine"]}
    assert agent_domain(inbound) == GENERAL
    # an older server sends no normal line: the only opening there is still read
    assert agent_domain({**base, "openingLine": inbound["openingLine"]}) == EDUCATION
