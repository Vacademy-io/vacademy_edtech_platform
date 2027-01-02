"""2026-12-11: two opening lines on trial in one agent ("A || B")."""
import inspect
import uuid

from app import bot, diagnostics
from app.opening_test import choose, variants

A, B = "नमस्ते! मैं आरुषि बोल रही हूँ। क्या आप admission लेना चाहते हैं?", "नमस्ते, आरुषि। Admission लेना है?"


def test_a_single_opening_is_untouched_and_not_a_test():
    for text in (A, f"{A} ||", f"|| {A} ||  "):
        assert choose(text, "c") == (A, None), text
    assert choose(None, "c") == ("", None) and choose("", "c") == ("", None)


def test_the_choice_is_stable_per_call_and_even_across_calls():
    text = f"{A} || {B}"
    assert variants(text) == [A, B]
    picks = {}
    for _ in range(4000):
        c = str(uuid.uuid4())
        line, letter = choose(text, c)
        assert choose(text, c) == (line, letter) and line == {"A": A, "B": B}[letter]
        picks[letter] = picks.get(letter, 0) + 1
    assert 1800 < picks["A"] < 2200, picks


def test_it_is_settled_before_anything_reads_the_opening():
    src = inspect.getsource(bot.run_bot)
    assert src.index("choose_opening(") < min(src.index("build_system_prompt("), src.index("_opening_for_cache"),
                                              src.index("async def _greet_when_ready"))


def test_the_variant_travels_with_the_call_only_during_a_test():
    d = diagnostics.CallDiagnostics()
    assert "openingVariant" not in diagnostics.to_payload(d)
    d.opening_variant = "B"
    assert diagnostics.to_payload(d)["openingVariant"] == "B"
