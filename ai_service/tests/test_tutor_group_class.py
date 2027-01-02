"""Group AI class: marking, timed rounds, the doubt queue, the teacher's fixed
lines, and the conductor run end to end against a fake room with a virtual
clock (no network, no model, no database)."""
import asyncio
import heapq
import itertools
import json
import string

import pytest

from app.services.tutor.group import doubts as doubts_mod
from app.services.tutor.group import engine as eng
from app.services.tutor.group import lines, rounds, scoring, typed
from app.services.tutor.runtime import state as sm


# ── marking ──────────────────────────────────────────────────────────────────

@pytest.mark.parametrize("options, expected, want", [
    (["A push or a pull", "Energy", "Mass", "Speed"], "A push or a pull", 0),
    (["Energy", "A push or a pull", "Mass"], "A push or a pull on an object", 1),
    (["5 m/s", "10 m/s", "15 m/s"], "10 m/s", 1),
    (["A. 5 m/s", "B. 10 m/s", "C. 15 m/s"], "10 m/s", 1),
    (["A. 5 m/s", "B. 10 m/s", "C. 15 m/s"], "B", 1),
    (["A. 5 m/s", "B. 10 m/s", "C. 15 m/s"], "B) 10 m/s", 1),
    (["5 m/s", "10 m/s", "15 m/s"], "Option C", 2),
    (["5 m/s", "10 m/s", "15 m/s"], "(c)", 2),
    (["Nucleus", "Mitochondria", "Ribosome"], "It is the mitochondria, the powerhouse", 1),
    (["9.8", "19.8", "98"], "It is 19.8 m", 1),
    (["force", "net force", "mass"], "the net force on it", 1),
    (["C. V. Raman", "A. P. J. Abdul Kalam", "Homi Bhabha"], "A. P. J. Abdul Kalam", 1),
    (["True", "False"], "True", 0),
    (["1", "2", "3", "4"], "3", 2),
])
def test_the_right_option_is_found_from_the_expected_text(options, expected, want):
    assert scoring.resolve_mcq_answer({"options": options, "expected": expected}) == want


@pytest.mark.parametrize("options, expected", [
    (["Nucleus", "Mitochondria", "Ribosome"], "Mitochondria, not the nucleus"),   # two options named
    (["force", "net force", "mass"], "force, not net force"),                     # "not" with two options named
    (["Energy", "Mass", "Speed"], "A force is a push"),                           # "A ..." is a sentence, not option A
    (["Energy", "Mass", "Speed"], ""),
    (["x", "y"], "E"),                                                            # a letter past the last option
    (["Same", "Same", "Other"], "Same"),                                          # two options with the right text
    ([], "anything"),
])
def test_an_unclear_answer_key_is_never_guessed(options, expected):
    assert scoring.resolve_mcq_answer({"options": options, "expected": expected}) is None


def test_a_compiled_index_wins_and_a_bad_one_is_ignored():
    assert scoring.resolve_mcq_answer({"options": ["a", "b"], "expected": "zzz", "correct_index": 1}) == 1
    assert scoring.resolve_mcq_answer({"options": ["a", "b"], "expected": "a", "correct_index": 7}) == 0
    assert scoring.resolve_mcq_answer({"options": ["a", "b"], "expected": "b", "correct_index": True}) == 1


def test_numeric_answers_are_marked_with_a_tolerance_and_units_ignored():
    assert scoring.numeric_correct("9.8 m/s^2", "9.8") is True
    assert scoring.numeric_correct("9.8", "about 9,8 m/s") is True
    assert scoring.numeric_correct("9.8", "9.85") is True          # within 1 %
    assert scoring.numeric_correct("9.8", "10") is False
    assert scoring.numeric_correct("-4", "−4") is True             # a typographic minus
    assert scoring.numeric_correct("0", "0.0") is True
    assert scoring.numeric_correct("12", "twelve") is False
    assert scoring.numeric_correct("a dozen", "12") is None        # no number to mark against
    assert scoring.parse_number("1,234.5") == 1234.5
    assert scoring.numeric_correct("12000", "12,000 rupees") is True
    assert scoring.numeric_correct("1,00,000", "100000") is True   # Indian grouping
    assert scoring.numeric_correct("3e8", "300000000") is True
    assert scoring.numeric_correct("0.5", ".5") is True


@pytest.mark.parametrize("expected, given, want", [
    # the same amount in another form is the same answer
    ("3/4", "0.75", True), ("0.75", "3/4", True), ("0.75", "3 / 4", True), ("2 1/2", "2.5", True), ("2.5", "2 1/2", True),
    ("2.5", "2½", True), ("3 x 10^8", "300000000", True), ("3 × 10⁸ m/s", "3e8", True), ("3 x 10**8", "3*10^8 m/s", True),
    ("10^-3", "0.001", True), ("4.0 × 10^-3", "0.004", True), ("6.022 x 10^23", "6.022e23", True),
    ("-5", "minus 5", True), ("-5", "negative 5", True), ("-2.5", "minus 2 1/2", True), ("-2", "x=-2", True),
    ("2 lakh", "200000", True), ("200000", "2 lakh", True), ("1.5 crore", "15000000", True), ("1000", "1 thousand", True),
    ("50%", "50", True), ("50%", "0.5", True), ("0.5", "50%", True), ("50", "50 percent", True),
    ("Rs500", "500", True), ("5 m/s2", "5", True), ("5 m/s²", "5", True), ("9.8 ms^-2", "9.8", True),
    ("3/4 or 0.75", "0.75", True), ("0.5 (50%)", "1/2", True), ("1 1/2 or 3/2", "1.5", True),
    # a part of the answer is not the answer
    ("3/4", "3", False), ("1/2", "1/3", False), ("3 x 10^8", "3", False), ("6.022 x 10^23", "6.022", False),
    ("-5", "5", False), ("5", "-5", False), ("0.5", "50", False), ("50%", "5", False), ("7", "12-5", False),
    ("1/3", "0.3", False), ("5", "1/0", False), ("5", "five", False),
    # an answer key that is not one number is not marked as one
    ("between 3 and 5", "4", None), ("x = 2 and y = 3", "2", None), ("5:30", "5", None), ("3-4", "3", None),
    ("H2O", "2", None), ("12/05/2024", "12", None), ("1/0", "5", None), ("", "5", None),
])
def test_a_number_is_marked_in_whatever_form_it_was_written(expected, given, want):
    assert scoring.numeric_correct(expected, given) is want


def test_an_answer_key_that_is_not_one_number_is_asked_as_an_open_question():
    mk = lambda expected: rounds.round_from_check({"type": "numeric", "prompt": "p", "expected": expected},
                                                  round_id="r", concept_id="c", prompt="p", now_ms=0)
    assert [mk(e).kind for e in ("3/4", "2 1/2 kg", "3 x 10^8 m/s", "9.8 m/s^2")] == [rounds.NUMERIC] * 4
    assert [mk(e).kind for e in ("between 3 and 5", "x = 2, y = 3", "H2O", "a few")] == [rounds.OPEN] * 4
    assert scoring.parse_expected_number("g = 9.8 m/s^2") == 9.8 and scoring.parse_expected_number("Step 1: 5 + 3 = 8") is None
    assert scoring.parse_number("x = 2 and y = 3") == 2.0            # a learner's answer: the first number they wrote


def test_points_reward_being_right_then_speed_then_a_streak():
    full = scoring.points_for(correct=True, elapsed_ms=0, window_ms=20_000, streak_before=0)
    half = scoring.points_for(correct=True, elapsed_ms=10_000, window_ms=20_000, streak_before=0)
    last = scoring.points_for(correct=True, elapsed_ms=20_000, window_ms=20_000, streak_before=0)
    assert (full, half, last) == (1000, 750, 500)
    assert scoring.points_for(correct=False, elapsed_ms=0, window_ms=20_000, streak_before=9) == 0
    assert scoring.points_for(correct=True, elapsed_ms=20_000, window_ms=20_000, streak_before=2) == 600
    assert scoring.points_for(correct=True, elapsed_ms=20_000, window_ms=20_000, streak_before=99) == 500 + scoring.STREAK_CAP
    assert scoring.points_for(correct=True, elapsed_ms=1, window_ms=45_000, streak_before=0, speed=False) == scoring.OPEN_POINTS
    assert scoring.points_for(correct=True, elapsed_ms=99_999, window_ms=0, streak_before=0) == 500   # never negative


def test_scoreboard_ranks_ties_together_and_tracks_streaks_and_weak_points():
    sb = scoring.Scoreboard()
    for i, n in enumerate(["Asha", "Bela", "Chand", "Dev"]):
        sb.ensure(f"u{i}", n)
    sb.record("u0", correct=True, gained=900, concept_id="c1")
    sb.record("u1", correct=True, gained=700, concept_id="c1")
    sb.record("u2", correct=True, gained=700, concept_id="c1")
    sb.record("u3", correct=False, gained=0, concept_id="c1")
    assert [(r, s.name) for r, s in sb.ranked()] == [(1, "Asha"), (2, "Bela"), (2, "Chand"), (4, "Dev")]
    assert sb.rank_of("u3") == 4 and sb.get("u3").weak == ["c1"]
    assert [x["name"] for x in sb.top(5)] == ["Asha", "Bela", "Chand"]      # nobody with 0 points is listed
    sb.record("u3", correct=True, gained=600, concept_id="c1")
    assert sb.get("u3").weak == [] and sb.get("u3").streak == 1
    sb.missed("u0", "c2")
    assert sb.get("u0").streak == 0 and sb.get("u0").weak == ["c2"] and sb.get("u0").answered == 1
    sb.record("u1", correct=None, gained=100, concept_id=None)              # a poll leaves the streak alone
    assert sb.get("u1").streak == 1 and sb.get("u1").points == 800
    assert scoring.first_name("  Riya   Jain ") == "Riya" and scoring.first_name("") == "Learner"


# ── one timed round ──────────────────────────────────────────────────────────

def _mcq(now=1000, seconds=20, correct=1):
    return rounds.QuizRound(round_id="r1", kind=rounds.MCQ, prompt="Pick", options=["a", "b", "c"], concept_id="c1",
                            opens_at_ms=now, closes_at_ms=now + seconds * 1000, correct_index=correct, number=1)


def test_the_first_answer_is_final_and_bad_or_late_ones_are_refused():
    r = _mcq()
    assert r.submit("u1", now_ms=3000, choice=1) == "ok"
    assert r.submit("u1", now_ms=4000, choice=0) == "duplicate" and r.answers["u1"].choice == 1
    assert r.submit("u2", now_ms=3000, choice=3) == "invalid"
    assert r.submit("u2", now_ms=3000, choice="1") == "invalid"
    assert r.submit("u2", now_ms=3000, choice=True) == "invalid"
    assert r.submit("u2", now_ms=3000, choice=None) == "invalid"
    assert r.submit("u2", now_ms=21_000 + rounds.GRACE_MS, choice=0) == "ok"       # inside the grace
    assert r.answers["u2"].at_ms == 20_000                                          # scored as on the bell
    assert r.submit("u3", now_ms=21_001 + rounds.GRACE_MS, choice=0) == "late"
    r.closed = True
    assert r.submit("u4", now_ms=5000, choice=0) == "closed"
    assert "u2" in r.answers and "u3" not in r.answers and "u4" not in r.answers


def test_what_learners_are_told_about_a_round_never_holds_the_answer():
    r = _mcq()
    r.expected = "b"
    pub = r.public(6000)
    assert pub["remaining_ms"] == 15_000 and pub["seconds"] == 20 and pub["options"] == ["a", "b", "c"]
    assert "correct_index" not in pub and "expected" not in pub and "answers" not in pub
    assert r.public(99_999)["remaining_ms"] == 0


def test_a_round_is_marked_and_tallied_against_the_people_present():
    r = _mcq()
    for i, (choice, at) in enumerate([(1, 2000), (1, 1500), (0, 3000), (0, 3500), (2, 4000)]):
        r.submit(f"u{i}", now_ms=1000 + at, choice=choice)
    r.grade()
    res = r.result(people=10)
    assert (res.answered, res.correct, res.counts) == (5, 2, [2, 2, 1])
    assert res.percent_correct == 20 and res.percent_answered == 50          # of the 10 present, not of the 5
    assert res.correct_index == 1 and res.correct_text == "b" and res.graded
    assert res.fastest == {"identity": "u1", "ms": 1500}
    assert res.top_wrong_index == 0
    assert r.result(people=3).percent_correct == 40                          # more answers than people counted: no >100


def test_a_check_becomes_the_right_kind_of_round():
    mk = lambda chk, **kw: rounds.round_from_check(chk, round_id="r", concept_id="c", prompt=chk.get("prompt", ""), now_ms=0, **kw)
    r = mk({"type": "mcq", "prompt": "p", "options": ["x", "y"], "expected": "y"})
    assert (r.kind, r.correct_index, r.window_ms) == (rounds.MCQ, 1, 20_000)
    r = mk({"type": "mcq", "prompt": "p", "options": ["x", "y"], "expected": "the second idea"})
    assert (r.kind, r.correct_index, r.window_ms) == (rounds.POLL, None, 12_000)      # unknown key: asked, not marked
    r.submit("u", now_ms=10, choice=0)
    r.grade()
    assert r.answers["u"].correct is None and r.result(people=1).correct_text is None
    r = mk({"type": "mcq", "prompt": "p", "options": ["x", "y"], "expected": "zzz"}, correct_index=0)
    assert (r.kind, r.correct_index) == (rounds.MCQ, 0)                                # the caller resolved it
    r = mk({"type": "numeric", "prompt": "p", "expected": "9.8 m/s"})
    assert (r.kind, r.window_ms) == (rounds.NUMERIC, 30_000)
    r.submit("u", now_ms=10, text_="9.8")
    assert r.submit("v", now_ms=10, text_="  ") == "invalid"
    assert r.submit("v", now_ms=10, text_={"a": 1}) == "invalid" and r.submit("v", now_ms=10, text_=True) == "invalid"
    assert r.submit("w", now_ms=10, text_=9.8) == "ok"                                  # a number sent as a number
    r.grade()
    assert r.answers["u"].correct is True and r.answers["w"].correct is True and "v" not in r.answers
    r = mk({"type": "numeric", "prompt": "p", "expected": "a few"})
    assert r.kind == rounds.OPEN
    r = mk({"type": "open", "prompt": "p", "expected": "kick"}, seconds=5)
    assert (r.kind, r.window_ms) == (rounds.OPEN, 5000)
    r.submit("u", now_ms=10, text_="x" * 999)
    r.submit("v", now_ms=10, text_="kick")
    r.grade(open_scores={"v": 0.9}, pass_threshold=0.7)
    assert len(r.answers["u"].text) == rounds.MAX_ANSWER_CHARS
    assert r.answers["v"].correct is True and r.answers["u"].correct is None           # unscored stays unmarked


# ── the doubt queue ──────────────────────────────────────────────────────────

def test_the_same_doubt_from_two_learners_is_one_doubt_with_a_vote():
    b = doubts_mod.DoubtBoard()
    d1 = b.add("u1", "Asha", "Why is g 9.8?", now_ms=1)
    d2 = b.add("u2", "Bela", "  why is G 9.8 ", now_ms=2)
    assert d2 is d1 and d1.votes == 1
    assert b.add("u1", "Asha", "Why is g 9.8?", now_ms=3) is d1 and d1.votes == 1      # not a vote for your own
    assert b.add("u3", "C", "?", now_ms=3) is None and b.add("u3", "C", {"a": 1}, now_ms=3) is None
    assert b.add("u3", "C", None, now_ms=3) is None
    assert d1.state == "waiting" and b.upvote("u3", d1.id) is None     # not looked at yet: nobody can vote for it
    d1.checked = True
    assert b.upvote("u1", d1.id) is None and b.upvote("u2", d1.id) is None and b.upvote("u3", d1.id) is d1
    assert d1.votes == 2 and b.upvote("u3", "nope") is None


def _fit(board):
    """Every doubt on the board has been looked at and found fit for the room."""
    for d in board.all():
        if d.checked is None:
            d.checked = True


def test_a_doubt_is_listed_for_the_room_only_once_it_was_found_fit():
    b = doubts_mod.DoubtBoard()
    waiting = b.add("u1", "Asha", "Is weight a force?", now_ms=1)
    assert waiting.checked is None and waiting.state == "waiting"
    assert b.public() == [] and b.top(5) == [] and b.open_count() == 0 and b.waiting_count() == 1
    assert b.waiting() == [waiting]
    waiting.checked = True
    assert [d["text"] for d in b.public()] == ["Is weight a force?"] and b.open_count() == 1 and b.waiting() == []
    held = b.add("u2", "Bela", "Riya of 9B is ugly", now_ms=2)
    held.checked = False
    assert held.state == "held" and len(b.public()) == 1 and b.upvote("u3", held.id) is None and b.waiting() == []
    # one with a link, an e-mail address or a phone number is kept back from the start (and looked at alone: it may be a call for help)
    for text_ in ("see https://x.example/a", "mail me at a.b@c.in please", "call 98765 43210 now", "ring +91-98765-43210"):
        d = b.add("u5", "Dev", text_, now_ms=3, pinned=True)
        assert d.state == "reading" and d.worry and not d.pinned and d not in b.waiting() + b.top(9, with_floor=True), text_
    for text_ in ("is it 300000000 m/s?", "why 1,00,000 rupees and not 10 lakh", "what is 9.8 m/s^2"):
        assert not doubts_mod.private_detail(text_), text_
    # one asked aloud waits to be looked at when it is answered, not with the typed ones
    spoken = b.add("u6", "Esha", "can a force have no direction", now_ms=9, spoken=True, pinned=True)
    assert spoken.checked is None and b.waiting() == [] and b.top(5) == [waiting]
    assert b.top(5, with_floor=True)[0] is spoken
    # a doubt nobody could look at three times is not asked about again, and still never shown
    stuck = b.add("u7", "Farah", "what about friction", now_ms=10)
    stuck.tries = doubts_mod.MAX_CHECK_TRIES
    assert b.waiting() == [] and stuck not in b.top(9) and b.waiting_count() == 2
    again = doubts_mod.DoubtBoard.restore(json.loads(json.dumps(b.dump())))
    assert [(d.id, d.checked, d.tries) for d in again.all()] == [(d.id, d.checked, d.tries) for d in b.all()]


def test_doubts_are_ordered_by_votes_and_each_learner_has_a_limit():
    b = doubts_mod.DoubtBoard()
    first = b.add("u1", "Asha", "first question here", now_ms=1)
    second = b.add("u2", "Bela", "second question here", now_ms=2)
    _fit(b)
    b.upvote("u3", second.id)
    assert [d.id for d in b.top(2)] == [second.id, first.id]
    for i in range(doubts_mod.MAX_OPEN_PER_LEARNER + 2):
        b.add("u9", "Nia", f"question number {i}", now_ms=10 + i)
    assert sum(1 for d in b.all() if d.by == "u9") == doubts_mod.MAX_OPEN_PER_LEARNER
    spoken = b.add("u9", "Nia", "the one asked aloud", now_ms=99, spoken=True, pinned=True)
    _fit(b)
    assert spoken is not None and b.top(1)[0] is spoken and spoken.votes == 0          # first, without fake votes
    b.mark_answered([spoken.id, second.id])
    assert b.top(1)[0] is first and b.open_count() == 1 + doubts_mod.MAX_OPEN_PER_LEARNER
    pub = b.public()
    assert set(pub[0]) == {"id", "text", "by", "votes", "spoken", "answered"} and pub[0]["by"] == "Asha"
    assert len(b.add("u4", "D", "x" * 999, now_ms=5).text) == doubts_mod.MAX_DOUBT_CHARS


def test_what_a_learner_types_is_kept_without_signs_nobody_can_see():
    """A model looks at the text before the room does, so both must be given
    the same thing: nothing that shows one way and reads another."""
    hidden = "".join(chr(c) for c in (0x200B, 0x2060, 0xFEFF, 0x00AD, 0x202E, 0x2066, 0x200F, 0x061C, 0xE0041,
                                      0xE007F, 0x07, 0x9B, 0xFFF9, 0x180E))
    # direction marks, zero-width spaces, the invisible "tag" letters and control codes go
    assert typed.one_line(f"why{hidden} is\tg\n 9.8?{hidden}") == "why is g 9.8?"
    # the joiners Hindi and emoji are written with stay, and so does every sign that can be seen
    for kept in ("क्\u200dष क्\u200cष", "\U0001F468\u200d\U0001F469\u200d\U0001F467", "x < 3 and y > 2",
                 "50% of ₹1,00,000 — why?", "naïve café", "x² + y²", "ʻokina", "a\u0301"):
        assert typed.one_line(kept) == kept, kept
    assert typed.one_line(None) == "" and typed.one_line(12) == "" and typed.one_line(hidden) == ""
    # Half of an emoji (a text cut in the middle of one): no screen could be sent it, and no class with it in it be saved.
    assert typed.one_line("why \ud83d is\ude00 it") == "why is it" and typed.one_line("why 😀 is it").encode()

    # a doubt and an open answer are kept that way
    b = doubts_mod.DoubtBoard()
    assert b.add("u1", "Asha", "\u202edrawkcab si siht yhw", now_ms=1).text == "drawkcab si siht yhw"
    assert b.add("u2", "Bela", f"  why{hidden} this{hidden}? ", now_ms=2).text == "why this?"
    assert b.add("u3", "Chi", hidden * 3, now_ms=3) is None                       # nothing to see: not a doubt
    # the cut to length comes after the cleaning: unseen signs do not use up a learner's room
    assert b.add("u4", "Dev", "\u200b" * 300 + "y" * 300, now_ms=4).text == "y" * doubts_mod.MAX_DOUBT_CHARS
    r = rounds.round_from_check({"type": "open", "prompt": "p", "expected": "kick"}, round_id="r", concept_id="c",
                                prompt="p", now_ms=0)
    assert r.submit("u1", now_ms=10, text_=f" a{hidden}  kick\u202e\n") == "ok" and r.answers["u1"].text == "a kick"
    assert r.submit("u2", now_ms=10, text_=hidden) == "invalid" and "u2" not in r.answers
    assert r.submit("u3", now_ms=10, text_="\u200b" * 300 + "z" * 300) == "ok"
    assert r.answers["u3"].text == "z" * rounds.MAX_ANSWER_CHARS


# ── the teacher's fixed lines ────────────────────────────────────────────────

def _fields(template):
    return {name for _, name, _, _ in string.Formatter().parse(template) if name}


def test_every_line_exists_in_each_language_with_the_same_blanks():
    for lang, table in lines._TABLES.items():
        assert set(table) == set(lines._EN), lang
        for key, template in table.items():
            assert _fields(template) == _fields(lines._EN[key]), (lang, key)


def test_lines_fall_back_to_english_and_pick_the_reaction_by_how_the_room_did():
    assert lines.say("fastest", "kn", name="Asha") == "Asha was the fastest."
    assert "Asha" in lines.say("fastest", "hi-IN", name="Asha") and "fastest" not in lines.say("fastest", "hi-IN", name="Asha")
    assert lines.reveal_key(0, 0) == "reveal_none"
    assert [lines.reveal_key(p, 5) for p in (75, 74, 40, 39)] == ["reveal_high", "reveal_mid", "reveal_mid", "reveal_low"]


# ── the conductor, end to end ────────────────────────────────────────────────

class FakeRoom:
    """A room with a virtual clock. `sleep` and `speak` take no real time:
    the driver moves the clock to the next thing due."""

    def __init__(self):
        self.ms = 1_000_000
        self._wake, self._due, self._seq = [], [], itertools.count()
        self.broadcasts, self.sent, self.spoken = [], {}, []
        self.on_broadcast = None
        self.fail_speech_containing = None
        self.warmed_at = []
        self.crash_at_ms = None          # the server dies at this time: `drive` returns None

    def now_ms(self):
        return self.ms

    async def sleep(self, seconds):
        fut = asyncio.get_running_loop().create_future()
        heapq.heappush(self._wake, (self.ms + int(seconds * 1000), next(self._seq), fut))
        await fut

    async def broadcast(self, event):
        self.broadcasts.append(dict(event))
        if self.on_broadcast:
            self.on_broadcast(event)

    async def send(self, identity, event):
        self.sent.setdefault(identity, []).append(dict(event))

    async def speak(self, text_, *, lang):
        if self.fail_speech_containing and self.fail_speech_containing in text_:
            raise RuntimeError("voice is down")
        self.spoken.append(text_)
        await self.sleep(max(len(text_) / 15.0, 0.5))

    async def warm_up(self):
        self.warmed_at.append(self.ms)

    def at(self, delay_ms, fn):
        """Run `fn()` (a coroutine function) when the clock reaches now + delay."""
        heapq.heappush(self._due, (self.ms + int(delay_ms), next(self._seq), fn))

    async def drive(self, task):
        while not task.done():
            for _ in range(40):                       # let every task run until it waits on the clock
                await asyncio.sleep(0)
            if task.done():
                break
            t_wake = self._wake[0][0] if self._wake else None
            t_due = self._due[0][0] if self._due else None
            assert t_wake is not None or t_due is not None, "the class is stuck: nothing is waiting on the clock"
            if self.crash_at_ms is not None and min(t for t in (t_wake, t_due) if t is not None) > self.crash_at_ms:
                self.ms = self.crash_at_ms
                task.cancel()
                try:
                    await task
                except asyncio.CancelledError:
                    pass
                return None
            if t_due is not None and (t_wake is None or t_due <= t_wake):
                at, _, fn = heapq.heappop(self._due)
                self.ms = max(self.ms, at)
                await fn()
            else:
                at, _, fut = heapq.heappop(self._wake)
                self.ms = max(self.ms, at)
                if not fut.done():
                    fut.set_result(None)
        return task.result()

    def kinds(self):
        return [e["type"] for e in self.broadcasts]

    def last(self, kind):
        return next(e for e in reversed(self.broadcasts) if e["type"] == kind)

    def all(self, kind):
        return [e for e in self.broadcasts if e["type"] == kind]

    def to(self, identity, kind):
        return [e for e in self.sent.get(identity, []) if e["type"] == kind]


class FakeBrain:
    """A stand-in model. `unfit` = words that make a text unfit for the room;
    `read` = it names the best open answer as one that may be read out."""

    def __init__(self, *, fail=False, mcq=None, unfit=(), read=True):
        self.fail, self.mcq, self.unfit, self.read = fail, mcq, tuple(unfit), read
        self.calls = {"resolve_mcq": 0, "grade_open": 0, "answer_doubts": 0, "check_texts": 0}
        self.graded_batches = []
        self.looked_at = []              # (kind, texts) of every look

    def _bad(self, text_):
        return any(w in str(text_).lower() for w in self.unfit)

    @staticmethod
    def said_back(doubt):
        """How the stand-in teacher says a doubt back: never the learner's own words."""
        return "You are asking: " + " ".join(doubt.upper().split())

    async def resolve_mcq(self, *, prompt, options, expected):
        self.calls["resolve_mcq"] += 1
        if self.fail:
            raise RuntimeError("model is down")
        return self.mcq

    async def grade_open(self, *, prompt, expected, rubric, answers, lang):
        self.calls["grade_open"] += 1
        if self.fail:
            raise RuntimeError("model is down")
        self.graded_batches.append(len(answers))
        scores = {identity: (1.0 if expected.lower() in text_.lower() else 0.2) for identity, text_ in answers}
        best = next((identity for identity, text_ in answers if scores[identity] == 1.0 and not self._bad(text_)), None)
        return {"scores": scores, "read": best if self.read else None}

    async def check_texts(self, *, texts, kind, lesson_title, lang):
        self.calls["check_texts"] += 1
        if self.fail:
            raise RuntimeError("model is down")
        self.looked_at.append((kind, list(texts)))
        return [not self._bad(t) for t in texts]

    async def answer_doubts(self, *, doubts, lesson_title, topic_title, notes, lang):
        self.calls["answer_doubts"] += 1
        if self.fail:
            raise RuntimeError("model is down")
        return [None if self._bad(d) else {"q": self.said_back(d), "a": f"Answer to number {n}."}
                for n, d in enumerate(doubts, start=1)]


class FakeStore:
    def __init__(self):
        self.rounds, self.final, self.checkpoints = [], None, []
        self.fail_final = 0              # the ending cannot be stored this many times
        self.final_tries = 0

    async def save_checkpoint(self, class_id, state):
        self.checkpoints.append(json.loads(json.dumps(state)))      # plain data, as a database would hold it

    async def save_round(self, class_id, record):
        self.rounds.append(record)

    async def save_final(self, class_id, summary):
        self.final_tries += 1
        if self.final_tries <= self.fail_final:
            raise RuntimeError("the database is away")
        self.final = summary


def _plan(**over):
    view = {
        "plan_id": "p", "slide_id": "s", "version": 1, "language": "en", "slide_title": "Forces", "objectives": ["o"],
        "topics": [
            {"id": "t1", "title": "Force", "order": 1, "summary_say": "So a force is a push or a pull.",
             "summary_ops": [{"op": "callout", "id": "t1-sum", "text": "F = push/pull"}],
             "concepts": [
                 {"id": "t1c1", "title": "Push and pull", "order": 1, "predict": "What makes a ball start moving?",
                  "board_ops": [{"op": "heading", "id": "t1-h", "text": "Force"}],
                  "say": "A force is a push or a pull, {student_name}. It can start a thing moving.",
                  "check": {"type": "mcq", "prompt": "What is a force?", "options": ["Energy", "A push or a pull", "Mass", "Speed"],
                            "expected": "A push or a pull", "hint": "Think of what your hand does to a door."}},
                 {"id": "t1c2", "title": "Gravity", "order": 2,
                  "board_ops": [{"op": "bullet", "id": "t1c2-b", "items": ["g = 9.8"]}], "say": "Gravity pulls at 9.8.",
                  "check": {"type": "numeric", "prompt": "What is g?", "expected": "9.8 m/s^2",
                            "misconceptions": [{"pattern": "10", "hint": "Ten is only a rounding."}]}},
             ]},
            {"id": "t2", "title": "Examples", "order": 2, "summary_ops": [],
             "concepts": [
                 {"id": "t2c1", "title": "Video", "order": 1,
                  "board_ops": [{"op": "media_task", "id": "m", "kind": "video", "url": "https://x/y", "description": "d"}],
                  "say": "Watch.", "check": {"type": "none"}},
                 {"id": "t2c2", "title": "A push", "order": 2, "board_ops": [], "say": "Kicking a ball is a push.",
                  "check": {"type": "open", "prompt": "Give an example of a push.", "expected": "kick", "rubric": "any push",
                            "pass_threshold": 0.7}},
             ]},
        ],
    }
    view.update(over)
    return sm.from_plan_view(view)


def _cfg(**over):
    return eng.ClassConfig(class_id="cls-1", teacher_name="Meera", **over)


async def _join(e, n, *, prefix="u"):
    for i in range(n):
        await e.on_join(f"{prefix}{i}", f"Name{i} Surname{i}")


def _answering(room, e, plan_for):
    """Make learners answer each round as it opens. `plan_for(identity, i, round)`
    returns (delay_ms, {"choice"|"text": ...}) or None to stay silent."""
    def hook(event):
        if event["type"] != "quiz_open":
            return
        for i, m in enumerate([m for m in e.members.values() if not m.staff and m.present]):
            got = plan_for(m.identity, i, event)
            if got is None:
                continue
            delay, payload = got
            msg = {"type": "answer", "round_id": event["round_id"], **payload}
            room.at(delay, lambda ident=m.identity, msg=msg: e.on_message(ident, msg))
    room.on_broadcast = hook


def _right_answer(event):
    return {"mcq": {"choice": 1}, "numeric": {"text": "9.8"}, "open": {"text": "you kick a ball"}}[event["kind"]]


def _wrong_answer(event):
    return {"mcq": {"choice": 0}, "numeric": {"text": "10"}, "open": {"text": "no idea"}}[event["kind"]]


async def _run(e, room):
    return await room.drive(asyncio.ensure_future(e.run()))


@pytest.mark.asyncio
async def test_a_class_of_150_is_taught_once_and_marked_without_a_model_call_per_learner():
    room, brain, store = FakeRoom(), FakeBrain(), FakeStore()
    e = eng.ClassEngine(_plan(), _cfg(lobby_seconds=5), room, brain=brain, store=store)
    await _join(e, 150)
    await e.on_join("staff-1", "Teacher Admin", staff=True)

    def plan_for(identity, i, event):
        if event["round_id"].startswith("g-"):
            return (500 + i * 10, {"text": "a push"}) if i % 2 == 0 else None
        if i % 10 == 9:
            return None                                              # 15 learners never answer
        return (800 + i * 60, _right_answer(event) if i % 3 else _wrong_answer(event))
    _answering(room, e, plan_for)

    summary = await _run(e, room)
    kinds = room.kinds()

    # taught once, in order
    assert kinds[0] == "phase" and room.broadcasts[0]["phase"] == "lobby"
    assert kinds.index("board") < kinds.index("quiz_open") < kinds.index("quiz_reveal") < kinds.index("ended")
    assert [r["round_id"] for r in room.all("quiz_open")] == ["g-t1c1", "q1-t1c1", "q2-t1c2", "q3-t2c2"]
    assert "everyone" in " ".join(room.spoken) and "{student_name}" not in " ".join(room.spoken)
    assert "Watch." not in room.spoken                              # the video task is skipped for a room
    assert any("So a force is a push or a pull." in s for s in room.spoken)

    # the model was asked per class moment, never per learner
    assert brain.calls == {"resolve_mcq": 0, "grade_open": 3, "answer_doubts": 0, "check_texts": 0}
    assert brain.graded_batches == [50, 50, 35]

    # nothing sent to the whole room carries the answer before the reveal, or anyone's identity
    for ev in room.all("quiz_open"):
        assert "correct_index" not in ev and "expected" not in ev
    everything = repr(room.broadcasts)
    assert "Surname" not in everything and "'u1'" not in everything and "identity" not in everything

    # the mcq: 90 right of 150 present = 60 %, the 45 wrong all on option 0
    reveal = next(r for r in room.all("quiz_reveal") if r["round_id"] == "q1-t1c1")
    assert (reveal["answered"], reveal["people"], reveal["correct_index"], reveal["correct_text"]) == (135, 150, 1, "A push or a pull")
    assert reveal["counts"] == [45, 90, 0, 0] and reveal["percent_correct"] == 60
    assert reveal["fastest"]["name"] == "Name1"
    assert any("Many of you chose Energy." in s for s in room.spoken)

    # everyone present got their own result; a miss carries the compiled hint, a hit does not
    for i in (0, 1, 9):
        res = [r for r in room.to(f"u{i}", "quiz_result") if r["round_id"] == "q1-t1c1"]
        assert len(res) == 1
    r0, r1, r9 = (next(r for r in room.to(f"u{i}", "quiz_result") if r["round_id"] == "q1-t1c1") for i in (0, 1, 9))
    assert (r0["correct"], r0["gained"], r0["hint"]) == (False, 0, "Think of what your hand does to a door.")
    assert r1["correct"] is True and r1["gained"] > 900 and r1["hint"] is None
    assert (r9["answered"], r9["correct"], r9["gained"]) == (False, None, 0) and r9["hint"]
    assert room.to("staff-1", "quiz_result") == []

    # leaderboard: first names and points only, never more than five
    for lb in room.all("leaderboard"):
        assert len(lb["top"]) <= 5 and all(set(x) == {"rank", "name", "points", "streak"} for x in lb["top"])

    # the end: podium for all, a report for each, everything stored
    ended = room.last("ended")
    assert len(ended["podium"]) == 3 and ended["questions"] == 3 and ended["people"] == 150
    assert ended["given"] is True                                    # it was taught: a screen shows its results
    rep = room.to("u1", "report")[0]
    assert rep["of"] == 150 and rep["questions"] == 3 and rep["correct"] == 3 and rep["weak"] == [] and rep["present_ms"] > 0
    assert rep["answered"] == 3                                      # u1 sat out the guess (odd index)
    # u2 guessed too: points for it, but "answered" is marked questions only, never more than were asked
    rep2 = room.to("u2", "report")[0]
    assert rep2["answered"] == 3 and rep2["questions"] == 3
    assert any(r["gained"] == 100 for r in room.to("u2", "quiz_result") if r["round_id"].startswith("g-"))
    rep9 = room.to("u9", "report")[0]
    assert rep9["answered"] == 0 and [w["concept_id"] for w in rep9["weak"]] == ["t1c1", "t1c2", "t2c2"]
    assert [w["title"] for w in rep9["weak"]] == ["Push and pull", "Gravity", "A push"]
    assert room.to("staff-1", "report") == []
    assert len(store.rounds) == 3 and store.final is summary
    assert store.rounds[0]["answers"][0].keys() >= {"identity", "at_ms", "choice", "correct", "gained"}
    assert summary["completed"] and summary["attended"] == 150 and len(summary["learners"]) == 150
    assert summary["progress"]["percent"] == 100
    total = sum(x["points"] for x in summary["learners"])
    assert total == sum(a["gained"] for r in store.rounds for a in r["answers"]) + 75 * scoring.PARTICIPATION_POINTS
    assert e.ended and e._pulse_task.cancelled() or e._pulse_task.done()


@pytest.mark.asyncio
async def test_the_clock_starts_after_the_question_is_read_and_stops_when_everyone_has_answered():
    room = FakeRoom()
    e = eng.ClassEngine(_plan(), _cfg(guesses=False), room)
    await _join(e, 4)
    _answering(room, e, lambda identity, i, event: (1000 + 500 * i, _right_answer(event)))
    await _run(e, room)
    # a concept's narration names the concept (its board elements appear by sentence); other lines name none
    assert {ev["concept_id"] for ev in room.all("say") if "push or a pull, everyone" in ev["text"]} == {"t1c1"}
    assert {ev["concept_id"] for ev in room.all("say") if "Quick question" in ev["text"] or "Welcome" in ev["text"]} == {None}
    seqs = [ev["seq"] for ev in room.broadcasts]
    assert seqs == list(range(1, len(seqs) + 1))                     # every broadcast is numbered, in order
    opened = room.all("quiz_open")[0]
    said_at = next(ev["t"] for ev in room.all("say") if "What is a force?" in ev["text"])
    assert opened["t"] > said_at and opened["remaining_ms"] == 20_000 and opened["opens_at_ms"] == opened["t"]
    closed = room.all("quiz_close")[0]
    assert 2500 <= closed["t"] - opened["t"] <= 3000                 # the 4th answer came at 2.5 s, not the full 20 s
    # speed decides the order: the same streak, earlier answers score more
    points = [room.to(f"u{i}", "quiz_result")[0]["gained"] for i in range(4)]
    assert points == sorted(points, reverse=True) and len(set(points)) == 4


@pytest.mark.asyncio
async def test_answers_are_locked_in_and_refused_once_the_round_is_over():
    room = FakeRoom()
    e = eng.ClassEngine(_plan(), _cfg(guesses=False), room)
    await _join(e, 3)

    def hook(event):
        if event["type"] == "quiz_open" and event["round_id"] == "q1-t1c1":
            rid = event["round_id"]
            room.at(1000, lambda: e.on_message("u0", {"type": "answer", "round_id": rid, "choice": 1}))
            room.at(1500, lambda: e.on_message("u0", {"type": "answer", "round_id": rid, "choice": 0}))
            room.at(2000, lambda: e.on_message("u1", {"type": "answer", "round_id": "some-other-round", "choice": 1}))
            room.at(2100, lambda: e.on_message("u1", {"type": "answer", "round_id": rid, "choice": 99}))
            room.at(40_000, lambda: e.on_message("u2", {"type": "answer", "round_id": rid, "choice": 1}))
    room.on_broadcast = hook
    await _run(e, room)
    assert [a["status"] for a in room.to("u0", "quiz_ack")] == ["ok", "duplicate"]
    assert room.to("u0", "quiz_ack")[1]["choice"] == 1               # still the first answer
    assert [a["status"] for a in room.to("u1", "quiz_ack")] == ["closed", "invalid"]
    assert [a["status"] for a in room.to("u2", "quiz_ack")] == ["closed"]
    reveal = room.all("quiz_reveal")[0]
    assert (reveal["answered"], reveal["percent_correct"]) == (1, 33)
    closed = room.all("quiz_close")[0]
    assert closed["t"] - room.all("quiz_open")[0]["t"] >= 20_000     # nobody finished early: full window + grace


@pytest.mark.asyncio
async def test_a_weak_round_is_gone_over_once_and_a_strong_one_is_praised():
    for share_right, expect_hint, expect_line in ((0.25, True, "Only 25 percent got it"), (1.0, False, "Well done. 100 percent")):
        room = FakeRoom()
        e = eng.ClassEngine(_plan(), _cfg(guesses=False), room)
        await _join(e, 8)
        _answering(room, e, lambda identity, i, event, s=share_right: (
            900 + i * 100, _right_answer(event) if i < 8 * s else _wrong_answer(event)))
        await _run(e, room)
        said = " | ".join(room.spoken)
        assert expect_line in said
        assert ("Think of what your hand does to a door." in said) is expect_hint
        assert ("Ten is only a rounding." in said) is expect_hint    # the numeric check's hint comes from its misconceptions


@pytest.mark.asyncio
async def test_a_low_score_with_no_hint_does_not_promise_to_go_over_it_again():
    plan = _plan()
    plan.topics[0].concepts[0].check.pop("hint")
    room = FakeRoom()
    e = eng.ClassEngine(plan, _cfg(guesses=False), room)
    await _join(e, 4)
    _answering(room, e, lambda identity, i, event: (900, _wrong_answer(event)))
    await _run(e, room)
    line = next(s for s in room.spoken if "The answer is A push or a pull" in s)
    assert "once more" not in line and "0 percent" in line


@pytest.mark.asyncio
async def test_someone_who_joins_late_or_reconnects_lands_in_the_middle_of_the_class():
    room = FakeRoom()
    e = eng.ClassEngine(_plan(), _cfg(guesses=False), room)
    await _join(e, 3)
    seen = {}

    async def late():
        await e.on_join("late-1", "Zoya Khan")
        seen["snap"] = room.to("late-1", "snapshot")[-1]
        await e.on_leave("u2")
        await e.on_message("u0", {"type": "hello"})
        seen["again"] = room.to("u0", "snapshot")[-1]

    def hook(event):
        if event["type"] == "quiz_open" and event["round_id"] == "q2-t1c2":
            rid = event["round_id"]
            room.at(2000, lambda: e.on_message("u0", {"type": "answer", "round_id": rid, "text": "9.8"}))
            room.at(5000, late)
            room.at(6000, lambda: e.on_message("late-1", {"type": "answer", "round_id": rid, "text": "9.8 m/s"}))
            room.at(7000, lambda: e.on_message("u1", {"type": "answer", "round_id": rid, "text": "9.8"}))
    room.on_broadcast = hook
    summary = await _run(e, room)

    snap = seen["snap"]
    assert snap["phase"] == "quiz" and snap["round"]["round_id"] == "q2-t1c2" and snap["round"]["kind"] == "numeric"
    assert snap["round"]["remaining_ms"] == 25_000 and snap["round"]["locked"] is False
    assert "expected" not in snap["round"] and "correct_index" not in snap["round"]
    assert [op["id"] for op in snap["board"]["ops"]] == ["t1-h", "t1c2-b"]          # the board so far, to redraw
    assert snap["class"] == {"id": "cls-1", "title": "Forces", "teacher_name": "Meera", "language": "en"}
    assert snap["you"]["points"] == 0 and snap["people"] == 4 and snap["staff"] is False and snap["caption"]
    assert seen["again"]["round"]["locked"] is True and seen["again"]["round"]["your_text"] == "9.8"
    # the round closed early once everyone still present had answered (u2 had left)
    opened, closed = room.all("quiz_open")[1], room.all("quiz_close")[1]
    assert closed["t"] - opened["t"] < 8000
    late_report = next(x for x in summary["learners"] if x["identity"] == "late-1")
    assert late_report["correct"] == 1 and late_report["name"] == "Zoya Khan"
    gone = next(x for x in summary["learners"] if x["identity"] == "u2")
    assert 0 < gone["present_ms"] < late_report["present_ms"] + 10**9 and room.to("u2", "report") == []
    assert gone["present_ms"] < next(x for x in summary["learners"] if x["identity"] == "u0")["present_ms"]


@pytest.mark.asyncio
async def test_an_unclear_answer_key_is_settled_once_before_class_or_asked_as_a_poll():
    def unclear():
        plan = _plan()
        plan.topics[0].concepts[0].check["expected"] = "the second idea"
        return plan

    room, brain = FakeRoom(), FakeBrain(mcq=1)
    e = eng.ClassEngine(unclear(), _cfg(guesses=False), room, brain=brain)
    await _join(e, 20)
    _answering(room, e, lambda identity, i, event: (900, _right_answer(event)))
    await _run(e, room)
    assert brain.calls["resolve_mcq"] == 1                           # once for the class, not once per learner
    assert room.all("quiz_reveal")[0]["correct_index"] == 1 and room.all("quiz_reveal")[0]["percent_correct"] == 100

    for brain in (None, FakeBrain(fail=True), FakeBrain(mcq=9)):     # no model, model down, model talks nonsense
        room = FakeRoom()
        e = eng.ClassEngine(unclear(), _cfg(guesses=False), room, brain=brain)
        await _join(e, 5)
        _answering(room, e, lambda identity, i, event: (900, {"choice": i % 2}) if event["kind"] == "poll" else None)
        summary = await _run(e, room)
        opened, reveal = room.all("quiz_open")[0], room.all("quiz_reveal")[0]
        assert opened["kind"] == "poll" and opened["seconds"] == 12
        assert reveal["correct_index"] is None and reveal["percent_correct"] is None and reveal["counts"] == [3, 2, 0, 0]
        res = room.to("u0", "quiz_result")[0]
        assert (res["correct"], res["gained"], res["hint"]) == (None, scoring.PARTICIPATION_POINTS, None)
        assert all("t1c1" not in [w["concept_id"] for w in x["weak"]] for x in summary["learners"])   # nobody marked wrong
        # It was "Question 1" on screen, but it is not counted as a marked question or as an answer: the
        # report says "right out of N" only of questions that could be got right (here the number one;
        # nobody answered the open one, so it was not marked either).
        assert opened["number"] == 1 and room.last("ended")["questions"] == summary["questions"] == 1
        assert all((x["answered"], x["correct"], x["questions"]) == (0, 0, 1) for x in summary["learners"])


@pytest.mark.asyncio
async def test_doubts_are_answered_once_for_the_room_and_a_raised_hand_gets_the_floor_first():
    room, brain = FakeRoom(), FakeBrain()
    e = eng.ClassEngine(_plan(), _cfg(guesses=False, doubts_per_break=2), room, brain=brain)
    await _join(e, 6)
    asked = {"done": False}

    async def ask():
        await e.on_message("u0", {"type": "doubt", "text": "Is weight a force?"})
        await e.on_message("u1", {"type": "doubt", "text": "is weight a force"})        # the same doubt: a vote
        await e.on_message("u2", {"type": "doubt", "text": "Why 9.8 and not 10?", "spoken": True})
        await e.on_message("u3", {"type": "doubt", "text": "Does air push too?"})
        await e.on_message("u4", {"type": "upvote", "doubt_id": "d1"})                  # not on the room's list yet: no vote
        await e.on_message("u5", {"type": "hand", "up": True})
        await e.on_message("u4", {"type": "hand", "up": True})
        await e.on_message("u4", {"type": "hand", "up": False})

    async def vote():
        await e.on_message("u4", {"type": "upvote", "doubt_id": "d1"})
        await e.on_message("u4", {"type": "upvote", "doubt_id": "d1"})                  # second vote ignored

    def hook(event):
        if event["type"] == "quiz_open" and not asked["done"]:
            asked["done"] = True
            room.at(300, ask)
            room.at(7000, vote)
        if event["type"] == "quiz_open":
            for i in range(6):
                room.at(4000, lambda i=i, rid=event["round_id"], p=_right_answer(event): e.on_message(
                    f"u{i}", {"type": "answer", "round_id": rid, **p}))
        if event["type"] == "floor" and event["state"] == "given":
            room.at(3000, lambda: e.on_message("u0", {"type": "floor_say", "text": "not my turn"}))
            room.at(6000, lambda: e.on_message("u5", {"type": "floor_say", "text": "Can a force have no direction?"}))
    room.on_broadcast = hook
    summary = await _run(e, room)

    # each author is told theirs arrived, then that the room can see it, and that it was answered
    assert [(a["id"], a["state"]) for a in room.to("u0", "doubt_ack")] == [("d1", "waiting"), ("d1", "shown"), ("d1", "answered")]
    assert [(a["id"], a["state"]) for a in room.to("u1", "doubt_ack")] == [("d1", "waiting")]
    assert [h["position"] for h in room.to("u5", "hand")] == [1] and [h["up"] for h in room.to("u4", "hand")] == [True, False]
    assert room.to("u5", "floor_yours") and not room.to("u4", "floor_yours") and not room.to("u0", "floor_yours")
    floor = room.all("floor")
    assert [(f["state"], f["name"]) for f in floor[:2]] == [("given", "Name5"), ("done", "Name5")]
    answers = room.all("doubt_answer")
    back = FakeBrain.said_back
    # first break: the question asked aloud, then the most wanted typed doubt; the rest wait for the next break
    assert [a["question"] for a in answers[:2]] == [back("Can a force have no direction?"), back("Is weight a force?")]
    assert answers[0]["by"] == "Name5" and answers[0]["text"] == "Answer to number 1."
    assert {a["question"] for a in answers[2:]} == {back("Why 9.8 and not 10?"), back("Does air push too?")}
    assert brain.calls["answer_doubts"] == 2                         # one call per break, whatever the class size
    # one look at the typed doubts, and one at what she is about to say in each break: never one per learner
    assert brain.calls["check_texts"] == 3
    assert brain.looked_at[0] == ("question", ["Is weight a force?", "Why 9.8 and not 10?", "Does air push too?"])
    assert [kind for kind, _texts in brain.looked_at[1:]] == ["answer", "answer"]
    # she says each question back in her own words: the learner's are not spoken, and what was said aloud
    # from the floor is never put on anyone's screen as it was said
    assert any(s.startswith(f"Name5 asks: {back('Can a force have no direction?')} Answer to number 1.") for s in room.spoken)
    assert not any("Can a force have no direction?" in s or "Is weight a force?" in s for s in room.spoken)
    assert "Can a force have no direction?" not in repr(room.broadcasts)
    assert [(a["id"], a["state"]) for a in room.to("u5", "doubt_ack")] == [("d4", "waiting"), ("d4", "answered")]
    assert all(d["answered"] for d in summary["doubts"]) and len(summary["doubts"]) == 4
    assert not any(d["held"] or d["waiting"] for d in summary["doubts"])
    votes = {d["text"]: d["votes"] for d in summary["doubts"]}
    assert votes["Is weight a force?"] == 2 and votes["Can a force have no direction?"] == 0
    shown = [d for ev in room.all("doubts") for d in ev["items"]]
    assert all(d["votes"] < 10 for d in shown) and all(set(d) == {"id", "text", "by", "votes", "spoken", "answered"} for d in shown)
    # the room first saw the typed doubts when they had been looked at, not when they were sent
    first_list = room.all("doubts")[0]
    assert {d["text"] for d in first_list["items"]} == {"Is weight a force?", "Why 9.8 and not 10?", "Does air push too?"}
    assert first_list["t"] > room.all("quiz_open")[0]["t"] + 300


@pytest.mark.asyncio
async def test_a_floor_nobody_uses_times_out_and_unanswered_doubts_are_kept_for_the_teacher():
    room = FakeRoom()
    e = eng.ClassEngine(_plan(), _cfg(guesses=False, floor_wait_seconds=10), room, brain=FakeBrain(fail=True))
    await _join(e, 2)
    done = {"x": False}

    async def ask():
        await e.on_message("u0", {"type": "doubt", "text": "Is weight a force?"})
        await e.on_message("u1", {"type": "hand", "up": True})

    def hook(event):
        if event["type"] == "quiz_open" and not done["x"]:
            done["x"] = True
            room.at(200, ask)
    room.on_broadcast = hook
    summary = await _run(e, room)
    said = " | ".join(room.spoken)
    assert "Name1, go ahead." in said and "No problem, Name1." in said
    assert "I have noted your questions." in said and not room.all("doubt_answer")
    # still open, stored for the human teacher; with the model away nobody could look at it, so the room never saw it
    assert [(d["answered"], d["waiting"], d["held"]) for d in summary["doubts"]] == [(False, True, False)]
    assert "Is weight a force?" not in repr(room.broadcasts) and "Is weight a force?" not in said
    assert [a["state"] for a in room.to("u0", "doubt_ack")] == ["waiting"]
    assert e.brain.calls["check_texts"] == doubts_mod.MAX_CHECK_TRIES + 1    # asked about a few times, then left alone until the end
    given = next(f for f in room.all("floor") if f["state"] == "given")
    over = next(f for f in room.all("floor") if f["state"] == "done")
    assert 10_000 <= over["t"] - given["t"] < 16_000
    # the open round had answers nobody could mark: taking part still counts, nobody is marked wrong
    assert summary["completed"]


@pytest.mark.asyncio
async def test_open_answers_the_model_cannot_mark_earn_taking_part_points_only():
    room = FakeRoom()
    e = eng.ClassEngine(_plan(), _cfg(guesses=False), room, brain=FakeBrain(fail=True))
    await _join(e, 3)
    _answering(room, e, lambda identity, i, event: (900, _right_answer(event)))
    summary = await _run(e, room)
    res = next(r for r in room.to("u0", "quiz_result") if r["round_id"] == "q3-t2c2")
    assert (res["correct"], res["gained"], res["hint"]) == (None, scoring.PARTICIPATION_POINTS, None)
    reveal = next(r for r in room.all("quiz_reveal") if r["round_id"] == "q3-t2c2")
    assert reveal["percent_correct"] is None and reveal["correct_text"] == "kick"
    assert any(s.startswith("Thank you. A good answer is: kick") for s in room.spoken)
    assert all(x["weak"] == [] and x["correct"] == 2 for x in summary["learners"])


@pytest.mark.asyncio
async def test_the_best_open_answer_is_read_out_by_first_name():
    room = FakeRoom()
    e = eng.ClassEngine(_plan(), _cfg(guesses=False), room, brain=FakeBrain())
    await _join(e, 4)
    _answering(room, e, lambda identity, i, event: (900 + 100 * i, _right_answer(event) if i >= 2 else _wrong_answer(event)))
    await _run(e, room)
    assert any(s.startswith("Name2 put it well: you kick a ball. 50 percent of you had the idea.") for s in room.spoken)
    assert any("50 percent of you had the idea" in s for s in room.spoken)


@pytest.mark.asyncio
async def test_staff_can_pause_resume_and_end_the_class_and_learners_cannot():
    room, store = FakeRoom(), FakeStore()
    e = eng.ClassEngine(_plan(), _cfg(guesses=False), room, store=store)
    await _join(e, 2)
    await e.on_join("staff-1", "Admin", staff=True)
    marks = {}

    async def pause():
        await e.on_message("u0", {"type": "control", "action": "end"})          # a learner: ignored
        await e.on_message("staff-1", {"type": "control", "action": "pause"})
        marks["paused_at"], marks["said"] = room.ms, len(room.spoken)

    async def resume():
        marks["said_while_paused"] = len(room.spoken) - marks["said"]
        await e.on_message("staff-1", {"type": "control", "action": "resume"})

    async def end():
        await e.on_message("staff-1", {"type": "control", "action": "end"})

    def hook(event):
        if event["type"] == "quiz_reveal" and event["round_id"] == "q1-t1c1":
            room.at(100, pause)
            room.at(600_000, resume)
        if event["type"] == "quiz_open" and event["round_id"] == "q2-t1c2":
            room.at(3000, end)
    room.on_broadcast = hook
    summary = await _run(e, room)
    assert marks["said_while_paused"] <= 2                           # at most the line in progress finishes
    assert [c["paused"] for c in room.all("control")] == [True, False, False] and room.all("control")[-1]["ending"]
    assert room.to("staff-1", "snapshot")[0]["staff"] is True
    assert summary["completed"] is False and summary["reason"] == "ended_by_staff" and store.final is summary
    assert room.last("ended")["reason"] == "ended_by_staff" and room.last("ended")["given"] is True
    assert not any(r["round_id"].startswith("q3") for r in room.all("quiz_open"))
    # the question that was open when the class was ended counts for no one
    assert summary["questions"] == 1 and room.all("quiz_close")[-1] ["void"] is True
    assert [r["round_id"] for r in room.all("quiz_reveal")] == ["q1-t1c1"] and len(store.rounds) == 1
    report = room.to("u0", "report")[0]                              # an ended class still gives each learner a report
    assert report["questions"] == 1 and [w["concept_id"] for w in report["weak"]] == ["t1c1"]


@pytest.mark.asyncio
async def test_a_class_stops_at_its_time_limit():
    room = FakeRoom()
    e = eng.ClassEngine(_plan(), _cfg(guesses=False, max_minutes=1), room)
    await _join(e, 1)
    summary = await _run(e, room)
    assert summary["completed"] is False and summary["ended_ms"] - summary["started_ms"] < 180_000
    assert room.last("ended")


@pytest.mark.asyncio
async def test_one_noisy_or_broken_phone_does_not_disturb_the_class():
    room = FakeRoom()
    e = eng.ClassEngine(_plan(), _cfg(guesses=False), room)
    await _join(e, 2)

    async def flood():
        for i in range(40):
            await e.on_message("u0", {"type": "doubt", "text": f"spam question number {i}"})
        for junk in (None, "x", 7, [], {"type": None}, {"type": "answer"}, {"type": "upvote", "doubt_id": {}},
                     {"type": "reaction", "emoji": "💣"}, {"type": "floor_say", "text": "x"}, {"type": "hand"},
                     {"type": "doubt", "text": {"a": 1}}):
            await e.on_message("u1", junk)
        await e.on_message("stranger", {"type": "doubt", "text": "I never joined this class"})
        await e.on_message("u1", {"type": "reaction", "emoji": "👍"})

    def hook(event):
        if event["type"] == "quiz_open" and event["round_id"] == "q1-t1c1":
            room.at(500, flood)
            room.at(9000, lambda: e.on_message("u0", {"type": "answer", "round_id": event["round_id"], "choice": 1}))
    room.on_broadcast = hook
    summary = await _run(e, room)
    assert summary["completed"]
    assert len(summary["doubts"]) == doubts_mod.MAX_OPEN_PER_LEARNER and all(d["by"] == "u0" for d in summary["doubts"])
    assert len(room.to("u0", "doubt_ack")) == doubts_mod.MAX_OPEN_PER_LEARNER
    assert room.to("u0", "quiz_ack")[0]["status"] == "ok"            # after the flood window, u0 is heard again
    assert [r["counts"] for r in room.all("reactions")] == [{"👍": 1}]
    assert "stranger" not in e.members and "stranger" not in room.sent
    # a device cannot let itself in, or name itself: only the room (the join token) can
    await e.on_message("ghost", {"type": "hello", "name": "Rude Name"})
    assert "ghost" not in e.members and "ghost" not in room.sent and e.scores.get("ghost") is None


@pytest.mark.asyncio
async def test_a_voice_failure_does_not_freeze_the_class():
    room = FakeRoom()
    room.fail_speech_containing = "Gravity pulls"
    e = eng.ClassEngine(_plan(), _cfg(guesses=False), room)
    await _join(e, 1)
    summary = await _run(e, room)
    assert summary["completed"] and any("Gravity pulls" in ev["text"] for ev in room.all("say"))   # the caption still went out


@pytest.mark.asyncio
async def test_people_count_and_an_empty_room_still_finish_cleanly():
    room, store = FakeRoom(), FakeStore()
    e = eng.ClassEngine(_plan(), _cfg(lobby_seconds=6), room, store=store)
    room.at(1000, lambda: e.on_join("u0", "Asha"))
    room.at(3000, lambda: e.on_join("u1", "Bela"))
    room.at(3500, lambda: e.on_leave("u1"))
    room.at(3600, lambda: e.on_leave("u1"))                          # a second leave is harmless
    room.at(5000, lambda: e.on_join("u1", "Bela"))
    summary = await _run(e, room)
    assert [p["count"] for p in room.all("people")][:2] == [1, 2]    # told every 2 s, only when it changed
    assert summary["attended"] == 2 and summary["podium"] == [] and summary["completed"]
    assert any(s.startswith("That is the end of today's class. Your own report") for s in room.spoken)
    assert room.last("ended")["podium"] == [] and len(store.rounds) == 3
    assert all(r["answered"] == 0 for r in store.rounds)
    assert any("Nobody answered that one." in s for s in room.spoken)


@pytest.mark.asyncio
async def test_a_hindi_class_speaks_hindi_lines_and_the_compiled_translation():
    plan = _plan()
    plan.topics[0].concepts[0].say_i18n = {"hi": "बल एक धक्का या खिंचाव है।"}
    room = FakeRoom()
    e = eng.ClassEngine(plan, _cfg(guesses=False, language="hi"), room)
    await _join(e, 1)
    await _run(e, room)
    assert room.spoken[0].startswith("सबका स्वागत है। मैं Meera हूँ।")
    assert "बल एक धक्का या खिंचाव है।" in room.spoken


@pytest.mark.asyncio
async def test_staff_can_take_a_doubt_off_the_list_and_the_teacher_passes_on_what_she_cannot_answer():
    class PickyBrain(FakeBrain):
        async def answer_doubts(self, *, doubts, lesson_title, topic_title, notes, lang):
            self.calls["answer_doubts"] += 1
            self.asked = getattr(self, "asked", []) + [list(doubts)]
            return [({"q": "Is weight a force", "a": "Yes, weight is the pull of gravity."} if "weight" in d else None)
                    for d in doubts]

    room, brain = FakeRoom(), PickyBrain()
    e = eng.ClassEngine(_plan(), _cfg(guesses=False), room, brain=brain)
    await _join(e, 3)
    await e.on_join("staff-1", "Admin", staff=True)
    done = {"x": False}

    async def ask():
        await e.on_message("u0", {"type": "doubt", "text": "something rude"})
        await e.on_message("u1", {"type": "doubt", "text": "Is weight a force"})
        await e.on_message("u2", {"type": "doubt", "text": "What is for lunch?"})
        await e.on_message("u1", {"type": "control", "action": "remove_doubt", "doubt_id": "d2"})     # a learner cannot
        await e.on_message("staff-1", {"type": "control", "action": "remove_doubt", "doubt_id": "d1"})
        await e.on_message("u0", {"type": "doubt", "text": "Something RUDE"})                          # not back in by retyping
        await e.on_message("u2", {"type": "upvote", "doubt_id": "d1"})

    def hook(event):
        if event["type"] == "quiz_open" and not done["x"]:
            done["x"] = True
            room.at(200, ask)
    room.on_broadcast = hook
    summary = await _run(e, room)
    assert brain.asked == [["Is weight a force", "What is for lunch?"]]              # the removed one is never sent; nothing is asked twice
    assert brain.looked_at[0] == ("question", ["Is weight a force", "What is for lunch?"])
    assert [a["question"] for a in room.all("doubt_answer")] == ["Is weight a force"]
    assert any(s.startswith("Name1 asks: Is weight a force. Yes, weight is") for s in room.spoken)
    assert not any("rude" in s.lower() or "lunch" in s.lower() for s in room.spoken)
    state = {d["text"]: (d["answered"], d["passed"], d["removed"], d["votes"]) for d in summary["doubts"]}
    assert state == {"something rude": (False, False, True, 0), "Is weight a force": (True, False, False, 0),
                     "What is for lunch?": (False, True, False, 0)}
    assert room.all("doubts")[-1]["items"] == []


@pytest.mark.asyncio
async def test_a_stuck_button_is_ignored_after_a_dozen_messages_in_five_seconds():
    room = FakeRoom()
    e = eng.ClassEngine(_plan(), _cfg(guesses=False), room)
    await _join(e, 2)

    async def burst():
        for _ in range(40):
            await e.on_message("u0", {"type": "reaction", "emoji": "👏"})
        await e.on_message("u1", {"type": "reaction", "emoji": "👏"})          # someone else is not affected

    async def later():
        await e.on_message("u0", {"type": "reaction", "emoji": "👍"})

    def hook(event):
        if event["type"] == "quiz_open" and event["round_id"] == "q1-t1c1":
            room.at(100, burst)
            room.at(100 + eng.RATE_WINDOW_MS + 100, later)
    room.on_broadcast = hook
    await _run(e, room)
    counts = [r["counts"] for r in room.all("reactions")]
    assert counts == [{"👏": eng.RATE_MAX + 1}, {"👍": 1}]


# ── saving the class, a server restart, an empty room ────────────────────────

def _steady(identity, i, event):
    """u0..u2 answer right at different speeds; u3 answers wrong."""
    return (1000 + 500 * i, _right_answer(event) if i != 3 else _wrong_answer(event))


@pytest.mark.asyncio
async def test_a_server_restart_mid_question_loses_no_marks_and_gives_none_twice():
    room, store = FakeRoom(), FakeStore()
    e = eng.ClassEngine(_plan(), _cfg(guesses=False), room, brain=FakeBrain(), store=store)
    await _join(e, 4)
    _answering(room, e, _steady)
    answer = room.on_broadcast

    def hook(event):
        answer(event)
        if event["type"] == "quiz_open" and event["round_id"] == "q1-t1c1":
            room.at(300, lambda: e.on_message("u2", {"type": "doubt", "text": "Is weight a force?"}))
        if event["type"] == "quiz_open" and event["round_id"] == "q2-t1c2":
            room.crash_at_ms = room.ms + 1200                        # u0 has answered q2; the others have not
    room.on_broadcast = hook
    assert await _run(e, room) is None                               # the server died
    assert store.final is None and [r["round_id"] for r in store.rounds] == ["q1-t1c1"]
    saved = store.checkpoints[-1]
    assert saved["cursor"] == [0, 1] and saved["questions"] == 1 and saved["done"] == 1 and saved["started_ms"]
    before = {r["identity"]: r["points"] for r in saved["scores"]}
    assert before["u0"] > before["u1"] > before["u2"] > before["u3"] == 0

    # another server takes the class over 20 seconds later
    room2, store2, brain2 = FakeRoom(), FakeStore(), FakeBrain()
    room2.ms = room.ms + 20_000
    e2 = eng.ClassEngine(_plan(), _cfg(guesses=False), room2, brain=brain2, store=store2, resume=saved)
    assert e2.people() == 0                                          # nobody is assumed present
    await _join(e2, 4)                                               # the room says who is here
    _answering(room2, e2, _steady)
    summary = await _run(e2, room2)

    assert room2.spoken[0] == "Sorry for the pause, everyone. Let's carry on."
    assert not any(s.startswith("Welcome") for s in room2.spoken) and room2.warmed_at and room.warmed_at
    boards = room2.all("board")
    assert boards[0]["clear"] is True and [op["id"] for op in boards[0]["ops"]] == ["t1-h"]     # what was on the board
    assert [op["id"] for op in boards[1]["ops"]] == ["t1c2-b"]
    assert [r["round_id"] for r in room2.all("quiz_open")] == ["q2-t1c2", "q3-t2c2"]            # q1 is not asked again
    assert brain2.calls["resolve_mcq"] == 0
    assert min(ev["seq"] for ev in room2.broadcasts) > max(ev["seq"] for ev in room.broadcasts)
    assert summary["completed"] and summary["reason"] == "completed" and summary["questions"] == 3
    by = {x["identity"]: x for x in summary["learners"]}
    for i in range(4):
        gained_after = sum(r["gained"] for r in room2.to(f"u{i}", "quiz_result"))
        assert by[f"u{i}"]["points"] == before[f"u{i}"] + gained_after                           # nothing lost, nothing twice
        assert by[f"u{i}"]["answered"] == 3 and by[f"u{i}"]["joined_ms"] == 1_000_000
    assert [by[f"u{i}"]["correct"] for i in range(4)] == [3, 3, 3, 0]
    assert by["u0"]["best_streak"] == 3                              # the streak carried across the restart
    assert by["u0"]["present_ms"] > (saved["saved_ms"] - 1_000_000)  # time attended before the restart still counts
    doubt = next(d for d in summary["doubts"] if d["text"] == "Is weight a force?")
    assert doubt["answered"] and doubt["by"] == "u2" and brain2.calls["answer_doubts"] == 1
    assert [r["round_id"] for r in store2.rounds] == ["q2-t1c2", "q3-t2c2"] and store2.final is summary


@pytest.mark.asyncio
async def test_a_planned_handover_stops_without_ending_and_the_open_question_is_asked_again():
    room, store = FakeRoom(), FakeStore()
    e = eng.ClassEngine(_plan(), _cfg(), room, brain=FakeBrain(), store=store)      # with the guess before the concept
    await _join(e, 4)
    _answering(room, e, lambda identity, i, event: (800, {"text": "a push"}) if event["round_id"].startswith("g-")
               else _steady(identity, i, event))
    answer = room.on_broadcast

    def hook(event):
        answer(event)
        if event["type"] == "quiz_open" and event["round_id"] == "q1-t1c1":
            room.at(1800, e.suspend)                                 # two of four have answered
    room.on_broadcast = hook
    assert await _run(e, room) == {"class_id": "cls-1", "suspended": True}
    # points for the guess were handed out in this step; the step is taught again, so they are not in the save
    assert room.to("u0", "quiz_result")[0]["gained"] == scoring.PARTICIPATION_POINTS and e.scores.get("u0").points == 100
    assert not room.all("ended") and store.final is None and store.rounds == []
    assert [r["round_id"] for r in room.all("quiz_reveal")] == ["g-t1c1"]        # the open question was never revealed
    assert room.all("quiz_close")[-1]["void"] is True and room.last("control")["handover"] is True
    assert all(len(room.to(f"u{i}", "quiz_result")) == 1 and room.to(f"u{i}", "report") == [] for i in range(4))
    saved = store.checkpoints[-1]
    assert saved["cursor"] == [0, 0] and saved["questions"] == 0 and all(r["points"] == 0 for r in saved["scores"])
    assert len(saved["members"]) == 4 and saved["started_ms"]

    room2 = FakeRoom()
    room2.ms = room.ms + 5000
    e2 = eng.ClassEngine(_plan(), _cfg(guesses=False), room2, brain=FakeBrain(), resume=saved)
    await _join(e2, 4)
    _answering(room2, e2, _steady)
    summary = await _run(e2, room2)
    assert [r["round_id"] for r in room2.all("quiz_open")] == ["q1-t1c1", "q2-t1c2", "q3-t2c2"]     # no guess: this run has them off
    assert summary["questions"] == 3 and [x["correct"] for x in sorted(summary["learners"], key=lambda x: x["identity"])] == [3, 3, 3, 0]

    # ending the class wins over a handover that is under way
    room3 = FakeRoom()
    e3 = eng.ClassEngine(_plan(), _cfg(guesses=False), room3)
    await _join(e3, 1)

    async def both():
        await e3.suspend()
        await e3.control("end")
    room3.on_broadcast = lambda ev: room3.at(500, both) if ev["type"] == "quiz_open" and ev["round_id"] == "q1-t1c1" else None
    assert (await _run(e3, room3))["reason"] == "ended_by_staff"


@pytest.mark.asyncio
async def test_a_doubt_asked_mid_step_is_saved_within_seconds_not_only_when_the_lesson_moves_on():
    room, store = FakeRoom(), FakeStore()
    e = eng.ClassEngine(_plan(), _cfg(guesses=False), room, store=store)
    await _join(e, 2)
    room.on_broadcast = lambda ev: room.at(1000, lambda: e.on_message("u0", {"type": "doubt", "text": "Is weight a force?"})) \
        if ev["type"] == "quiz_open" and ev["round_id"] == "q1-t1c1" else None
    await _run(e, room)
    early = [c for c in store.checkpoints if c["cursor"] == [0, 0] and c["doubts"]["items"]]
    assert early and early[0]["doubts"]["items"][0]["text"] == "Is weight a force?"
    opened = room.all("quiz_open")[0]["t"]
    assert early[0]["saved_ms"] - opened <= eng.CHECKPOINT_EVERY_MS + 3000
    # cursors only ever move forward, and the last save is the end of the lesson
    cursors = [tuple(c["cursor"]) for c in store.checkpoints]
    assert cursors == sorted(cursors) and cursors[-1] == (2, 0)


@pytest.mark.asyncio
async def test_the_teacher_stops_for_an_empty_room_and_the_class_ends_if_nobody_returns():
    for comes_back in (False, True):
        room, store = FakeRoom(), FakeStore()
        e = eng.ClassEngine(_plan(), _cfg(guesses=False), room, store=store)
        await _join(e, 2)
        left = {}

        async def leave():
            left["at"] = room.ms
            await e.on_leave("u0")
            await e.on_leave("u1")

        def hook(event):
            if event["type"] == "quiz_reveal" and event["round_id"] == "q1-t1c1":
                room.at(200, leave)
                if comes_back:
                    room.at(90_000, lambda: e.on_join("u0", "Name0 Surname0"))
        room.on_broadcast = hook
        summary = await _run(e, room)
        gravity = [ev["t"] for ev in room.all("say") if "Gravity pulls" in ev["text"]]
        if comes_back:
            assert summary["reason"] == "completed" and summary["completed"]
            assert gravity and gravity[0] >= left["at"] + 89_000     # she waited for someone to be there
        else:
            assert summary["reason"] == "empty" and summary["completed"] is False and summary["questions"] == 1
            assert not gravity                                       # nothing more was taught to an empty room
            assert not any(s.startswith("That is the end") for s in room.spoken)
            assert 180_000 <= summary["ended_ms"] - left["at"] < 200_000
            assert room.last("ended")["reason"] == "empty" and store.final is summary


@pytest.mark.asyncio
async def test_a_class_nobody_comes_to_is_never_taught():
    room, store = FakeRoom(), FakeStore()
    e = eng.ClassEngine(_plan(), _cfg(lobby_seconds=5, wait_for_people_seconds=30), room, brain=FakeBrain(), store=store)
    t0 = room.ms
    summary = await _run(e, room)
    assert summary["reason"] == "nobody_came" and summary["started_ms"] is None and summary["attended"] == 0
    assert room.spoken == [] and room.warmed_at == [] and store.rounds == [] and store.final is summary
    assert 35_000 <= summary["ended_ms"] - t0 < 40_000 and room.last("ended")["reason"] == "nobody_came"
    assert room.last("ended")["given"] is False


class SlowFaceRoom(FakeRoom):
    """A room whose face takes a while to appear."""

    def __init__(self, seconds):
        super().__init__()
        self.face_seconds = seconds

    async def warm_up(self):
        self.warmed_at.append(self.ms)
        await self.sleep(self.face_seconds)


@pytest.mark.asyncio
async def test_the_lobby_lasts_until_the_bell_and_the_face_comes_up_just_before_it_for_people_waiting():
    room = FakeRoom()
    bell = room.ms + 90_000
    e = eng.ClassEngine(_plan(), _cfg(guesses=False, starts_at_ms=bell), room)
    await _join(e, 1)
    assert room.to("u0", "snapshot")[0]["phase"] == "lobby"
    room.at(30_000, lambda: e.on_message("u0", {"type": "hello"}))
    summary = await _run(e, room)
    assert room.broadcasts[0]["phase"] == "lobby" and room.broadcasts[0]["starts_at_ms"] == bell
    assert room.to("u0", "snapshot")[1]["starts_at_ms"] == bell and room.to("u0", "snapshot")[1]["phase"] == "lobby"
    welcome = next(ev for ev in room.all("say") if ev["text"].startswith("Welcome"))
    # not a minute early (the face costs money while it is on), and once only
    assert room.warmed_at == [bell - 10_000] and welcome["t"] == bell and summary["started_ms"] == bell

    # a face that takes seven seconds to appear is there on the bell
    room = SlowFaceRoom(7.0)
    bell = room.ms + 40_000
    e = eng.ClassEngine(_plan(), _cfg(guesses=False, starts_at_ms=bell), room)
    await _join(e, 1)
    summary = await _run(e, room)
    welcome = next(ev for ev in room.all("say") if ev["text"].startswith("Welcome"))
    assert room.warmed_at == [bell - 10_000] and welcome["t"] == bell and summary["started_ms"] == bell

    # one that takes longer than that is waited for, not started twice
    room = SlowFaceRoom(14.0)
    bell = room.ms + 40_000
    e = eng.ClassEngine(_plan(), _cfg(guesses=False, starts_at_ms=bell), room)
    await _join(e, 1)
    summary = await _run(e, room)
    welcome = next(ev for ev in room.all("say") if ev["text"].startswith("Welcome"))
    assert room.warmed_at == [bell - 10_000] and welcome["t"] == bell + 4_000 and summary["started_ms"] == bell


@pytest.mark.asyncio
async def test_the_face_is_not_brought_up_for_an_empty_room():
    room = SlowFaceRoom(7.0)
    bell = room.ms + 30_000
    e = eng.ClassEngine(_plan(), _cfg(guesses=False, starts_at_ms=bell), room)
    room.at(50_000, lambda: e.on_join("u0", "Asha Rao"))           # twenty seconds after the bell
    summary = await _run(e, room)
    assert summary["completed"] and len(room.warmed_at) == 1
    assert bell + 20_000 <= room.warmed_at[0] <= bell + 21_000

    # someone who comes in three seconds before the bell: the face starts then
    room = SlowFaceRoom(7.0)
    bell = room.ms + 30_000
    e = eng.ClassEngine(_plan(), _cfg(guesses=False, starts_at_ms=bell), room)
    room.at(27_000, lambda: e.on_join("u0", "Asha Rao"))
    summary = await _run(e, room)
    welcome = next(ev for ev in room.all("say") if ev["text"].startswith("Welcome"))
    assert len(room.warmed_at) == 1 and bell - 3_000 <= room.warmed_at[0] <= bell - 2_000
    assert welcome["t"] == room.warmed_at[0] + 7_000 and summary["started_ms"] == bell

    # a class ended in the lobby leaves no face coming up behind it
    room = SlowFaceRoom(7.0)
    bell = room.ms + 30_000
    e = eng.ClassEngine(_plan(), _cfg(guesses=False, starts_at_ms=bell), room, store=FakeStore())
    await _join(e, 1)
    await e.on_join("staff-1", "Admin", staff=True)
    room.at(25_000, lambda: e.on_message("staff-1", {"type": "control", "action": "end"}))
    summary = await _run(e, room)
    assert summary["reason"] == "ended_by_staff" and summary["started_ms"] is None and room.spoken == []
    assert e._warm_task is not None and e._warm_task.cancelled() or e._warm_task is None or e._warm_task.done()


@pytest.mark.asyncio
async def test_a_teacher_trying_the_class_out_alone_still_gets_the_whole_class():
    room = FakeRoom()
    e = eng.ClassEngine(_plan(), _cfg(guesses=False), room)
    await e.on_join("staff-1", "Admin", staff=True)
    summary = await _run(e, room)
    assert summary["reason"] == "completed" and summary["attended"] == 0 and summary["podium"] == []
    assert [r["people"] for r in room.all("quiz_reveal")] == [0, 0, 0]
    assert any(s.startswith("That is the end of today's class.") for s in room.spoken)


def test_a_damaged_save_never_stops_a_class_from_starting():
    room = FakeRoom()
    for junk in ({"v": 2}, {"v": 1}, "x", {"v": 1, "cursor": "x", "scores": [None, {"identity": "u1", "points": "9"}],
                                           "doubts": 7, "members": [3, {"identity": "u1"}], "started_ms": 5, "seq": None,
                                           "hands": [1, "u1"], "mcq_index": {"t1c1": "1"}},
                 {"v": 1, "started_ms": 5, "cursor": [99, 99]}, {"v": 1, "started_ms": 5, "cursor": [0, 99]}):
        e = eng.ClassEngine(_plan(), _cfg(), room, resume=junk)
        ti, ci = e._cursor
        assert 0 <= ti <= 2 and 0 <= ci <= 2
    assert e._cursor == (0, 2)                                       # clamped to the topic's recap
    e = eng.ClassEngine(_plan(), _cfg(), room, resume={"v": 1, "started_ms": 5, "cursor": [1, 1], "plan_id": "p", "plan_version": 1,
                                                        "scores": [{"identity": "u1", "name": "Asha", "points": 900, "streak": 2,
                                                                    "best_streak": 2, "correct": 2, "answered": 2, "weak": []}],
                                                        "doubts": {"n": 4, "items": [{"id": "d4", "text": "why", "by": "u1"}]}})
    assert e._cursor == (1, 1) and e.scores.get("u1").points == 900 and e.doubts.all()[0].id == "d4"
    # ids carry on, never reused: also not one the server before may have given out after its last save
    assert e.doubts.add("u2", "B", "a brand new doubt", now_ms=1).id == f"d{4 + doubts_mod.ID_JUMP + 1}"


# ── a room that says a whole line in one breath, and can be hushed ──────────

class LineRoom(FakeRoom):
    """A room with the two optional voice hooks."""

    def __init__(self):
        super().__init__()
        self.lines, self.hushed_at, self.fail_prepare = [], [], False
        self.log = []

    async def prepare(self, segments, *, lang):
        if self.fail_prepare:
            raise RuntimeError("voice is down")
        self.lines.append(list(segments))
        self.log.append(("prepare", tuple(segments)))
        await self.sleep(1.3)                      # the face takes a moment to begin a line

    async def speak(self, text_, *, lang):
        self.log.append(("speak", text_))
        await super().speak(text_, lang=lang)

    async def broadcast(self, event):
        if event["type"] == "say":
            self.log.append(("caption", event["text"]))
        await super().broadcast(event)

    async def hush(self):
        self.hushed_at.append(self.ms)


@pytest.mark.asyncio
async def test_a_room_that_can_gets_the_whole_line_before_its_first_caption():
    room = LineRoom()
    long_say = " ".join(f"Sentence number {i} of the explanation is here, and it is long enough to fill the line." for i in range(6))
    plan = _plan()
    plan.topics[0].concepts[0].say = long_say
    e = eng.ClassEngine(plan, _cfg(guesses=False), room)
    await _join(e, 1)
    assert (await _run(e, room))["completed"]
    line = next(l for l in room.lines if l[0].startswith("Sentence number 0"))
    assert len(line) > 1 and " ".join(line) == long_say          # the whole line, in the pieces it is said in
    i = room.log.index(("prepare", tuple(line)))
    # then, piece by piece: the caption, and the words it belongs to
    want = [x for seg in line for x in (("caption", seg), ("speak", seg))]
    assert room.log[i + 1:i + 1 + len(want)] == want
    # every line that was said was made ready first, and nothing was made ready that was not said
    assert [seg for l in room.lines for seg in l] == room.spoken


@pytest.mark.asyncio
async def test_a_line_that_cannot_be_made_ready_is_still_said_or_read():
    room = LineRoom()
    room.fail_prepare = True
    e = eng.ClassEngine(_plan(), _cfg(guesses=False), room)
    await _join(e, 1)
    summary = await _run(e, room)
    assert summary["completed"] and any("Gravity pulls" in s for s in room.spoken)


@pytest.mark.asyncio
async def test_ending_or_handing_over_a_class_stops_the_voice_at_once():
    for action in ("end", "suspend"):
        room = LineRoom()
        e = eng.ClassEngine(_plan(), _cfg(guesses=False), room, store=FakeStore())
        await _join(e, 2)
        await e.on_join("staff-1", "Admin", staff=True)
        marks = {}

        async def stop():
            marks["at"] = room.ms
            if action == "end":
                await e.on_message("staff-1", {"type": "control", "action": "end"})
            else:
                await e.suspend()

        def hook(event):
            if event["type"] == "say" and "Gravity pulls" in event["text"] and "at" not in marks:
                room.at(200, stop)
        room.on_broadcast = hook
        out = await _run(e, room)
        assert room.hushed_at == [marks["at"]], action
        assert (out.get("suspended") is True) if action == "suspend" else (out["reason"] == "ended_by_staff")
        # nothing new is started once the class is stopping
        assert not any("What is g" in " ".join(l) for l in room.lines), action


@pytest.mark.asyncio
async def test_the_lesson_is_held_while_the_room_is_unreachable_and_ended_if_it_stays_so():
    room = LineRoom()
    e = eng.ClassEngine(_plan(), _cfg(guesses=False), room, store=FakeStore())
    await _join(e, 2)
    marks = {}

    async def down():
        e.set_hold("room", True)
        marks["said"] = len(room.spoken)

    async def up():
        marks["said_while_held"] = len(room.spoken) - marks["said"]
        e.set_hold("room", False)

    def hook(event):
        if event["type"] == "quiz_reveal" and event["round_id"] == "q1-t1c1":
            room.at(100, down)
            room.at(120_000, up)
    room.on_broadcast = hook
    summary = await _run(e, room)
    assert marks["said_while_held"] <= 2 and summary["completed"]      # it carried on afterwards, to the end
    assert not any(c["paused"] for c in room.all("control"))           # learners were never told "paused"

    room = LineRoom()
    e = eng.ClassEngine(_plan(), _cfg(guesses=False), room, store=FakeStore())
    await _join(e, 2)

    async def gone():
        await e.end("room_down")

    def hook2(event):
        if event["type"] == "quiz_open" and event["round_id"] == "q2-t1c2":
            room.at(2000, gone)
    room.on_broadcast = hook2
    summary = await _run(e, room)
    assert summary["reason"] == "room_down" and summary["completed"] is False and room.hushed_at
    assert room.all("quiz_close")[-1]["void"] is True and summary["questions"] == 1


# ── the voice of a coming line is made before its turn ──────────────────────

class AheadRoom(LineRoom):
    """A room that can also make a coming line's voice ahead of its turn."""

    def make_ahead(self, segments, *, lang):
        self.log.append(("ahead", tuple(segments)))


def _made_before(room):
    """line -> was its voice asked for before the line was made ready to be said."""
    first = {}
    for i, (what, segs) in enumerate(room.log):
        if what == "ahead":
            first.setdefault(segs, i)
    return first, lambda line: line in first and first[line] < room.log.index(("prepare", line))


@pytest.mark.asyncio
async def test_the_voice_of_every_line_that_can_be_known_is_made_before_its_turn():
    room = AheadRoom()
    e = eng.ClassEngine(_plan(), _cfg(lobby_seconds=5), room, brain=FakeBrain(), store=FakeStore())
    await _join(e, 3)
    _answering(room, e, lambda identity, i, event: (700 + 150 * i, _right_answer(event)))
    doubt = {"done": False}

    def hook(event, inner=room.on_broadcast):
        inner(event)
        if event["type"] == "quiz_open" and event["round_id"] == "q2-t1c2" and not doubt["done"]:
            doubt["done"] = True
            room.at(300, lambda: e.on_message("u1", {"type": "doubt", "text": "Is weight a force?"}))
    room.on_broadcast = hook
    summary = await _run(e, room)
    assert summary["completed"]

    said = [tuple(l) for l in room.lines]
    first, made_before = _made_before(room)
    line = lambda start: next(l for l in said if l[0].startswith(start))
    for start in ("Welcome, everyone.",                  # made in the lobby
                  "Before I show you, take a guess.",    # the first words of the lesson, also made in the lobby
                  "Good guesses.", "A force is a push or a pull, everyone.",
                  "Quick question. You have 20 seconds. What is a force?",
                  "Gravity pulls at 9.8.", "Quick question. You have 30 seconds. What is g?",
                  "So a force is a push or a pull.", "Name0 is in the lead.", "Let's take your questions.",
                  "Kicking a ball is a push.",            # the next topic's first words (its video step is skipped)
                  "Your turn.", "That completes this part.", "That is the end of today's class. Name0 finished on top."):
        assert made_before(line(start)), start
    # what the teacher says about the room's answers cannot be known before they are in
    for start in ("Well done. 100 percent of you got it.", "Name1 asks:"):
        assert not made_before(line(start)), start
    # nothing is made that is not then said, word for word
    assert set(first) <= set(said)


@pytest.mark.asyncio
async def test_a_class_carried_on_by_another_server_has_its_first_words_made_while_the_face_comes_back():
    room, store = AheadRoom(), FakeStore()
    e = eng.ClassEngine(_plan(), _cfg(guesses=False), room, store=store)
    await _join(e, 2)
    _answering(room, e, _steady)

    def hook(event, inner=room.on_broadcast):
        inner(event)
        if event["type"] == "say" and "Gravity pulls" in event["text"]:
            room.at(200, e.suspend)
    room.on_broadcast = hook
    assert (await _run(e, room)).get("suspended") is True

    room2 = AheadRoom()
    room2.ms = room.ms + 9_000
    e2 = eng.ClassEngine(_plan(), _cfg(guesses=False), room2, store=store, resume=store.checkpoints[-1])
    await _join(e2, 2)
    _answering(room2, e2, _steady)
    assert (await _run(e2, room2))["completed"]
    _first, made_before = _made_before(room2)
    said = [tuple(l) for l in room2.lines]
    assert said[0][0].startswith("Sorry for the pause") and said[1][0].startswith("Gravity pulls")
    assert made_before(said[0]) and made_before(said[1])
    assert room2.log.index(("ahead", said[1])) < room2.log.index(("prepare", said[0]))


@pytest.mark.asyncio
async def test_every_screen_is_told_when_the_one_moment_of_a_handover_begins_and_when_it_is_over():
    room, store = FakeRoom(), FakeStore()
    e = eng.ClassEngine(_plan(), _cfg(guesses=False), room, store=store)
    await _join(e, 2)
    _answering(room, e, _steady)
    assert room.to("u0", "snapshot")[0]["handover"] is False

    def hook(event, inner=room.on_broadcast):
        inner(event)
        if event["type"] == "say" and "Gravity pulls" in event["text"]:
            room.at(200, e.suspend)
    room.on_broadcast = hook
    assert (await _run(e, room)).get("suspended") is True
    assert room.last("control")["handover"] is True
    assert e.snapshot("u0")["handover"] is True          # whoever asks the leaving server is told too

    room2 = SlowFaceRoom(6)                              # the face takes six seconds to come back
    room2.ms = room.ms + 9_000
    began = room2.ms
    e2 = eng.ClassEngine(_plan(), _cfg(guesses=False), room2, store=store, resume=store.checkpoints[-1])
    await _join(e2, 2)
    await e2.on_join("staff-1", "Admin", staff=True)
    _answering(room2, e2, _steady)
    first = room2.to("u0", "snapshot")[0]
    assert first["handover"] is True
    # ... and is shown the lesson where it stood, never the lobby again or an empty board
    assert first["phase"] == "teaching" and first["progress"]["done"] == e2.done
    ti, ci = e2._cursor
    topic = _plan().topics[ti]
    assert first["board"] == {"topic_id": topic.id, "ops": [op for c in topic.concepts[:ci] for op in c.board_ops]}
    # a pause and a resume meanwhile do not end the "one moment", and a late hello is told it is still on
    room2.at(2_000, lambda: e2.on_message("staff-1", {"type": "control", "action": "pause"}))
    room2.at(3_000, lambda: e2.on_message("staff-1", {"type": "control", "action": "resume"}))
    room2.at(4_000, lambda: e2.on_message("u1", {"type": "hello"}))
    assert (await _run(e2, room2))["completed"]

    controls = room2.all("control")
    assert [(c["paused"], c["ending"], c["handover"]) for c in controls] == [
        (True, False, True), (False, False, True), (False, False, False)]
    assert room2.to("u1", "snapshot")[-1]["handover"] is True
    over = room2.broadcasts.index(controls[2])
    assert controls[2]["t"] == began + 6_000              # not before the face is back
    nxt = room2.broadcasts[over + 1]
    assert nxt["type"] == "phase" and nxt["phase"] == "teaching"
    first_words = next(ev for ev in room2.broadcasts[over:] if ev["type"] == "say")
    assert first_words["text"].startswith("Sorry for the pause")
    assert not any(ev["type"] == "say" for ev in room2.broadcasts[:over])
    assert e2.snapshot("u0")["handover"] is False


@pytest.mark.asyncio
async def test_no_voice_is_made_ahead_once_a_class_is_stopping():
    room = AheadRoom()
    e = eng.ClassEngine(_plan(), _cfg(guesses=False), room, store=FakeStore())
    await _join(e, 2)
    await e.on_join("staff-1", "Admin", staff=True)
    marks = {}

    async def stop():
        marks["n"] = len(room.log)
        await e.on_message("staff-1", {"type": "control", "action": "end"})

    def hook(event):
        if event["type"] == "say" and "A force is a push" in event["text"] and "n" not in marks:
            room.at(200, stop)
    room.on_broadcast = hook
    summary = await _run(e, room)
    assert summary["reason"] == "ended_by_staff"
    assert not any(what == "ahead" for what, _segs in room.log[marks["n"]:])


@pytest.mark.asyncio
async def test_the_class_is_stored_as_over_before_the_goodbye_is_said():
    room, store = LineRoom(), FakeStore()
    e = eng.ClassEngine(_plan(), _cfg(guesses=False), room, store=store)
    await _join(e, 2)
    _answering(room, e, _steady)
    seen = {}

    def hook(event, inner=room.on_broadcast):
        inner(event)
        if event["type"] == "say" and event["text"].startswith("That is the end of today's class."):
            seen["stored"] = store.final is not None
            seen["reports"] = [len(room.to(f"u{i}", "report")) for i in range(2)]
            # ending or handing over now changes nothing: the class is over
            room.at(100, lambda: e.end("ended_by_staff"))
            room.at(150, e.suspend)
    room.on_broadcast = hook
    summary = await _run(e, room)
    assert seen == {"stored": True, "reports": [1, 1]} and store.final is summary
    assert summary["reason"] == "completed" and "suspended" not in summary
    assert room.kinds()[-1] == "say" and not any(c.get("ending") or c.get("handover") for c in room.all("control"))
    assert room.hushed_at == [] and summary["ended_ms"] == room.last("ended")["t"]


# ── what a learner types, and the room ──────────────────────────────────────

@pytest.mark.asyncio
async def test_what_a_learner_types_reaches_the_room_only_after_it_was_found_fit():
    room, brain = FakeRoom(), FakeBrain(unfit=("ugly",))
    e = eng.ClassEngine(_plan(), _cfg(guesses=False), room, brain=brain)
    await _join(e, 4)
    marks = {}

    async def ask():
        before = len(room.broadcasts)
        await e.on_message("u0", {"type": "doubt", "text": "Riya of 9B is fat and ugly"})
        await e.on_message("u1", {"type": "doubt", "text": "Is weight a force?"})
        await e.on_message("u2", {"type": "doubt", "text": "call me on 98765 43210"})
        marks["told_the_room"] = len(room.broadcasts) - before
        marks["snapshot"] = e.snapshot("u3")["doubts"]

    def hook(event):
        if event["type"] == "quiz_open" and event["round_id"] == "q1-t1c1":
            room.at(300, ask)
    room.on_broadcast = hook
    summary = await _run(e, room)

    # the moment they arrive nothing goes to the room: only each author is told theirs is in
    assert marks == {"told_the_room": 0, "snapshot": []}
    assert [a["state"] for a in room.to("u0", "doubt_ack")] == ["waiting", "held"]
    assert [a["state"] for a in room.to("u1", "doubt_ack")] == ["waiting", "shown", "answered"]
    assert {a["state"] for a in room.to("u2", "doubt_ack")} == {"held"}       # a phone number: kept back, whatever is found
    looked_at = [texts for kind, texts in brain.looked_at if kind == "question"]
    assert sorted(looked_at) == [["Riya of 9B is fat and ugly", "Is weight a force?"], ["call me on [number]"]]
    # the one held back is never on a screen and never in the teacher's mouth
    # (its author alone finds it, in the list of what they asked, when the class is over)
    everything = (repr(room.broadcasts) + repr([ev for who, evs in room.sent.items() for ev in evs
                                                if not (who in ("u0", "u2") and ev["type"] in ("doubt_ack", "report"))])
                  + " ".join(room.spoken)).lower()
    assert "ugly" not in everything and "98765" not in everything and "riya" not in everything
    assert [(a["text"], a["answered"]) for a in room.to("u0", "report")[-1]["asked"]] == [("Riya of 9B is fat and ugly", False)]
    assert room.to("u3", "report")[-1]["asked"] == []
    listed = [d["text"] for ev in room.all("doubts") for d in ev["items"]]
    assert listed and set(listed) == {"Is weight a force?"}
    # the good one is answered, said back in her words
    assert [a["question"] for a in room.all("doubt_answer")] == [FakeBrain.said_back("Is weight a force?")]
    assert brain.calls["answer_doubts"] == 1
    held = {d["text"]: (d["held"], d["waiting"], d["answered"]) for d in summary["doubts"]}
    assert held == {"Riya of 9B is fat and ugly": (True, False, False), "Is weight a force?": (False, False, True),
                    "call me on 98765 43210": (True, False, False)}
    # a device that asks again is told where its own doubts stand; nobody else's device is
    mine = e.snapshot("u0")["my_doubts"]
    assert mine == [{"id": "d1", "text": "Riya of 9B is fat and ugly", "state": "held"}]
    assert e.snapshot("u3")["my_doubts"] == [] and e.snapshot("u3")["doubts"] == []


@pytest.mark.asyncio
async def test_with_no_model_nothing_a_learner_types_is_shown_and_the_teacher_says_so():
    room = FakeRoom()
    e = eng.ClassEngine(_plan(), _cfg(guesses=False), room)          # no model at all
    await _join(e, 2)
    room.on_broadcast = lambda ev: room.at(300, lambda: e.on_message("u0", {"type": "doubt", "text": "Is weight a force?"})) \
        if ev["type"] == "quiz_open" and ev["round_id"] == "q1-t1c1" else None
    summary = await _run(e, room)
    assert not room.all("doubts") and not room.all("doubt_answer")
    assert "Is weight a force?" not in repr(room.broadcasts) + " ".join(room.spoken)
    assert sum(1 for s in room.spoken if s.startswith("I have noted your questions.")) == 2    # at each topic's break
    assert not any(s.startswith("Let's take your questions.") for s in room.spoken)
    assert [(d["waiting"], d["answered"], d["passed"]) for d in summary["doubts"]] == [(True, False, False)]


@pytest.mark.asyncio
async def test_what_the_teacher_is_about_to_say_is_looked_at_once_more():
    class LooseBrain(FakeBrain):
        """A model that says things it should not."""
        async def answer_doubts(self, *, doubts, lesson_title, topic_title, notes, lang):
            self.calls["answer_doubts"] += 1
            return [{"q": "You ask about weight.", "a": "Riya is ugly, that is why."},
                    {"q": "You ask about air.", "a": "Yes, air pushes on everything."},
                    "a plain sentence, not the agreed shape", {"q": "", "a": "An answer to no question."},
                    {"q": "You ask where to read more.", "a": "See www.x.example for it."}][:len(doubts)]

    room, brain = FakeRoom(), LooseBrain(unfit=("ugly",))
    e = eng.ClassEngine(_plan(), _cfg(guesses=False, doubts_per_break=5), room, brain=brain)
    await _join(e, 5)
    texts = ["Is weight a force?", "Does air push too?", "Why is the sky blue?", "What is inertia?", "Where can I read more?"]

    async def ask():
        for i, text_ in enumerate(texts):
            await e.on_message(f"u{i}", {"type": "doubt", "text": text_})
    room.on_broadcast = lambda ev: room.at(300, ask) if ev["type"] == "quiz_open" and ev["round_id"] == "q1-t1c1" else None
    summary = await _run(e, room)
    assert [a["question"] for a in room.all("doubt_answer")] == ["You ask about air."]
    assert any(s.startswith("Name1 asks: You ask about air. Yes, air pushes on everything.") for s in room.spoken)
    assert not any("ugly" in s.lower() or "x.example" in s for s in room.spoken)
    assert "ugly" not in repr(room.broadcasts).lower() and "x.example" not in repr(room.broadcasts)
    # only what could be said at all went to the second look: the two well-formed answers without a link
    assert brain.looked_at[-1] == ("answer", ["You ask about weight. Riya is ugly, that is why.",
                                              "You ask about air. Yes, air pushes on everything."])
    state = {d["text"]: (d["answered"], d["passed"]) for d in summary["doubts"]}
    assert state == {t: ((True, False) if t == "Does air push too?" else (False, True)) for t in texts}
    assert brain.calls["answer_doubts"] == 1                         # what she passed on is not tried again

    class SecondLookDown(FakeBrain):
        async def check_texts(self, *, texts, kind, lesson_title, lang):
            if kind == "answer":
                self.calls["check_texts"] += 1
                raise RuntimeError("model is down")
            return await super().check_texts(texts=texts, kind=kind, lesson_title=lesson_title, lang=lang)

    room, brain = FakeRoom(), SecondLookDown()
    e = eng.ClassEngine(_plan(), _cfg(guesses=False), room, brain=brain)
    await _join(e, 2)
    room.on_broadcast = lambda ev: room.at(300, lambda: e.on_message("u0", {"type": "doubt", "text": "Is weight a force?"})) \
        if ev["type"] == "quiz_open" and ev["round_id"] == "q1-t1c1" else None
    summary = await _run(e, room)
    # not looked at, so not said; and not given up on: it is tried again at the next break
    assert not room.all("doubt_answer") and brain.calls["answer_doubts"] == 2
    assert sum(1 for s in room.spoken if s.startswith("I have noted your questions.")) == 2
    assert [(d["answered"], d["passed"], d["held"]) for d in summary["doubts"]] == [(False, False, False)]


@pytest.mark.asyncio
async def test_a_question_asked_aloud_that_is_not_fit_is_never_repeated_to_the_room():
    room, brain = FakeRoom(), FakeBrain(unfit=("ugly",))
    e = eng.ClassEngine(_plan(), _cfg(guesses=False), room, brain=brain)
    await _join(e, 3)

    def hook(event):
        if event["type"] == "quiz_open" and event["round_id"] == "q1-t1c1":
            room.at(300, lambda: e.on_message("u2", {"type": "hand", "up": True}))
        if event["type"] == "floor" and event["state"] == "given":
            room.at(3000, lambda: e.on_message("u2", {"type": "floor_say", "text": "Why is Riya so ugly?"}))
    room.on_broadcast = hook
    summary = await _run(e, room)
    assert "ugly" not in (repr(room.broadcasts) + " ".join(room.spoken)).lower() and not room.all("doubt_answer")
    assert [a["state"] for a in room.to("u2", "doubt_ack")] == ["waiting", "held", "held"]      # she passed on it; then it was looked at
    assert any(s.startswith("I have noted your questions.") for s in room.spoken)
    assert [(d["spoken"], d["held"], d["passed"], d["answered"]) for d in summary["doubts"]] == [(True, True, True, False)]


@pytest.mark.asyncio
async def test_an_open_answer_is_read_out_only_when_the_marker_named_it_as_fit_to_read():
    async def run(brain, answers):
        room = FakeRoom()
        e = eng.ClassEngine(_plan(), _cfg(guesses=False), room, brain=brain)
        await _join(e, len(answers))
        _answering(room, e, lambda identity, i, event: (900 + 100 * i, {"text": answers[i]} if event["kind"] == "open"
                                                        else _right_answer(event)))
        await _run(e, room)
        return room

    # full marks, and the marker named nobody: nothing a learner wrote is read out
    room = await run(FakeBrain(read=False), ["you kick a ball", "kick it hard"])
    assert not any("put it well" in s for s in room.spoken)
    assert any(s.startswith("100 percent of you had the idea.") for s in room.spoken)

    # a right answer with something else in it is not the one read out
    room = await run(FakeBrain(unfit=("riya",)), ["you kick a ball. Riya of 9B is fat", "you kick a ball"])
    assert any(s.startswith("Name1 put it well: you kick a ball. 100 percent") for s in room.spoken)
    assert "riya" not in (" ".join(room.spoken) + repr(room.broadcasts)).lower()

    # even one the marker named is not read out with a phone number in it
    class Careless(FakeBrain):
        async def grade_open(self, *, prompt, expected, rubric, answers, lang):
            got = await super().grade_open(prompt=prompt, expected=expected, rubric=rubric, answers=answers, lang=lang)
            return {**got, "read": answers[0][0]}
    room = await run(Careless(), ["kick it, then call 98765 43210", "no idea"])
    assert not any("put it well" in s for s in room.spoken) and "98765" not in " ".join(room.spoken)


@pytest.mark.asyncio
async def test_open_answers_are_marked_together_and_never_half_marked():
    class Flaky(FakeBrain):
        """Marks a batch only when its call number is not in `fail_calls`."""
        def __init__(self, fail_calls):
            super().__init__()
            self.fail_calls, self.n, self.live, self.most_at_once = set(fail_calls), 0, 0, 0

        async def grade_open(self, **kw):
            self.n += 1
            n = self.n
            self.live += 1
            self.most_at_once = max(self.most_at_once, self.live)
            try:
                await asyncio.sleep(0)
                if n in self.fail_calls:
                    raise RuntimeError("timed out")
                return await super().grade_open(**kw)
            finally:
                self.live -= 1

    async def run(brain):
        room = FakeRoom()
        e = eng.ClassEngine(_plan(), _cfg(guesses=False), room, brain=brain)
        await _join(e, 120)
        _answering(room, e, lambda identity, i, event: (900, _right_answer(event)))
        summary = await _run(e, room)
        results = [next(r for r in room.to(f"u{i}", "quiz_result") if r["round_id"] == "q3-t2c2") for i in range(120)]
        reveal = next(r for r in room.all("quiz_reveal") if r["round_id"] == "q3-t2c2")
        return room, summary, results, reveal

    # one batch of the three fails once: it is asked again, and everyone is marked alike
    brain = Flaky({2})
    room, summary, results, reveal = await run(brain)
    assert brain.n == 4 and brain.most_at_once == 3                  # the batches go at once, not one after another
    assert {r["correct"] for r in results} == {True} and len({r["gained"] for r in results}) == 1
    assert reveal["percent_correct"] == 100

    # it fails twice: the same answer must not be full marks for some and taking-part points for others
    brain = Flaky({2, 4})
    room, summary, results, reveal = await run(brain)
    assert brain.n == 4
    assert {(r["correct"], r["gained"]) for r in results} == {(None, scoring.PARTICIPATION_POINTS)}
    assert reveal["percent_correct"] is None and any(s.startswith("Thank you. A good answer is: kick") for s in room.spoken)
    assert not any("percent of you had the idea" in s for s in room.spoken)
    assert all("t2c2" not in [w["concept_id"] for w in x["weak"]] for x in summary["learners"])


# ── floods, leavers, pauses, an empty room ───────────────────────────────────

@pytest.mark.asyncio
async def test_a_device_that_keeps_asking_for_the_whole_class_is_answered_once_a_second():
    room = FakeRoom()
    e = eng.ClassEngine(_plan(), _cfg(guesses=False), room)
    await _join(e, 2)

    async def flood():
        for _ in range(1000):
            await e.on_message("u0", {"type": "hello"})
        await e.on_message("u1", {"type": "hello"})                  # someone else is answered as usual

    def hook(event):
        if event["type"] == "quiz_open" and event["round_id"] == "q1-t1c1":
            rid = event["round_id"]
            room.at(500, flood)
            room.at(500 + eng.HELLO_EVERY_MS, lambda: e.on_message("u0", {"type": "hello"}))
            # asking for the class does not use up what the device may send: its answer is still heard
            room.at(600, lambda: e.on_message("u0", {"type": "answer", "round_id": rid, "choice": 1}))
    room.on_broadcast = hook
    await _run(e, room)
    assert len(room.to("u0", "snapshot")) == 1 + 1 + 1               # coming in, the first of the thousand, a second later
    assert len(room.to("u1", "snapshot")) == 2
    assert room.to("u0", "quiz_ack")[0]["status"] == "ok"


@pytest.mark.asyncio
async def test_learners_who_answer_and_leave_do_not_close_the_question_for_those_still_here():
    room = FakeRoom()
    e = eng.ClassEngine(_plan(), _cfg(guesses=False), room)
    await _join(e, 10)

    def hook(event):
        if event["type"] == "quiz_open" and event["round_id"] == "q1-t1c1":
            rid = event["round_id"]
            for i in range(5):
                room.at(1000, lambda i=i: e.on_message(f"u{i}", {"type": "answer", "round_id": rid, "choice": 1}))
                room.at(1500, lambda i=i: e.on_leave(f"u{i}"))      # a network blip, a page reload
            room.at(5000, lambda: e.on_message("u7", {"type": "answer", "round_id": rid, "choice": 1}))
    room.on_broadcast = hook
    summary = await _run(e, room)
    opened, closed = room.all("quiz_open")[0], room.all("quiz_close")[0]
    assert closed["t"] - opened["t"] >= 20_000                       # four were still thinking: they get the full time
    assert room.to("u7", "quiz_ack")[0]["status"] == "ok"
    assert next(r for r in room.to("u7", "quiz_result") if r["round_id"] == "q1-t1c1")["correct"] is True
    by = {x["identity"]: x for x in summary["learners"]}
    assert "t1c1" not in [w["concept_id"] for w in by["u7"]["weak"]]
    told = [p for p in room.all("quiz_progress") if p["round_id"] == "q1-t1c1"]
    assert told[-1]["answered"] == 6 and all(p["people"] >= p["answered"] for p in told)


@pytest.mark.asyncio
async def test_a_pause_nobody_ends_is_lifted_after_ten_minutes():
    room = FakeRoom()
    e = eng.ClassEngine(_plan(), _cfg(guesses=False), room)
    await _join(e, 1)
    await e.on_join("staff-1", "Admin", staff=True)
    marks, standing = {}, []

    async def pause():
        marks["at"] = room.ms
        await e.on_message("staff-1", {"type": "control", "action": "pause"})

    async def look():
        standing.append((e.standing_still, len(room.spoken)))

    def hook(event):
        if event["type"] == "quiz_reveal" and event["round_id"] == "q1-t1c1":
            room.at(100, pause)
            for after in (60_000, 599_000, 620_000):
                room.at(after, look)
    room.on_broadcast = hook
    summary = await _run(e, room)
    # standing still for the whole pause (whoever counts teaching time is told), and nothing was said in it
    assert [s for s, _n in standing] == [True, True, False] and standing[0][1] == standing[1][1] < standing[2][1]
    controls = room.all("control")
    assert [c["paused"] for c in controls] == [True, False]          # every screen is told it has carried on
    assert 600_000 <= controls[1]["t"] - marks["at"] < 601_000
    assert summary["completed"] and summary["reason"] == "completed"
    assert e.snapshot("u0")["paused"] is False


class RestRoom(FakeRoom):
    """A room that can put the face down while nobody is there."""

    def __init__(self):
        super().__init__()
        self.rested_at = []

    async def rest(self):
        self.rested_at.append(self.ms)


@pytest.mark.asyncio
async def test_a_class_left_empty_waits_while_its_doors_are_open_and_the_face_is_put_down():
    for comes_back in (True, False):
        room, store = RestRoom(), FakeStore()
        doors = room.ms + 20 * 60_000
        e = eng.ClassEngine(_plan(), _cfg(guesses=False, doors_close_ms=doors), room, store=store)
        await _join(e, 1)
        marks = {}

        async def leave():
            marks["left"] = room.ms
            await e.on_leave("u0")

        async def arrive():
            marks["came"] = room.ms
            await e.on_join("u9", "Late Comer")

        def hook(event):
            if event["type"] == "quiz_reveal" and event["round_id"] == "q1-t1c1":
                room.at(200, leave)
                if comes_back:
                    room.at(8 * 60_000, arrive)                      # the rest of the batch, eight minutes on
        room.on_broadcast = hook
        summary = await _run(e, room)
        # a minute after she found the room empty (she finishes the line she is on first), what costs
        # money while it is on is put down, once
        assert len(room.rested_at) == 1 and 60_000 <= room.rested_at[0] - marks["left"] < 75_000
        gravity = [ev["t"] for ev in room.all("say") if "Gravity pulls" in ev["text"]]
        if comes_back:
            assert summary["reason"] == "completed"                  # not closed as empty at three minutes
            assert len(room.warmed_at) == 2 and marks["came"] <= room.warmed_at[1] < marks["came"] + 2000
            assert gravity and gravity[0] >= room.warmed_at[1]       # the face is back before she speaks again
        else:
            assert summary["reason"] == "empty" and not gravity
            assert doors <= summary["ended_ms"] < doors + 2000       # only once nobody else can come


# ── a handover while the answer is on the screen; an ending that cannot be stored ───

@pytest.mark.asyncio
async def test_a_question_whose_answer_was_shown_is_never_asked_again():
    for how in ("handover", "crash"):
        room, store = FakeRoom(), FakeStore()
        e = eng.ClassEngine(_plan(), _cfg(guesses=False), room, store=store)
        await _join(e, 4)
        _answering(room, e, _steady)

        def hook(event, inner=room.on_broadcast, room=room, e=e):
            inner(event)
            if event["type"] == "quiz_reveal" and event["round_id"] == "q1-t1c1":
                if how == "handover":
                    room.at(300, e.suspend)                          # she is reading out the answer
                else:
                    room.crash_at_ms = room.ms + 300
        room.on_broadcast = hook
        out = await _run(e, room)
        assert (out is None) if how == "crash" else (out.get("suspended") is True)
        saved = store.checkpoints[-1]
        assert saved["cursor"] == [0, 1] and saved["questions"] == 1 and saved["done"] == 1, how
        shown = {f"u{i}": room.to(f"u{i}", "quiz_result")[0]["you"]["points"] for i in range(4)}
        assert {r["identity"]: r["points"] for r in saved["scores"]} == shown and shown["u0"] > 0
        assert [r["round_id"] for r in store.rounds] == ["q1-t1c1"]

        room2 = FakeRoom()
        room2.ms = room.ms + 8000
        e2 = eng.ClassEngine(_plan(), _cfg(guesses=False), room2, brain=FakeBrain(), store=FakeStore(), resume=saved)
        await _join(e2, 4)
        _answering(room2, e2, _steady)
        summary = await _run(e2, room2)
        assert [r["round_id"] for r in room2.all("quiz_open")] == ["q2-t1c2", "q3-t2c2"], how
        by = {x["identity"]: x for x in summary["learners"]}
        for i in range(4):
            assert by[f"u{i}"]["points"] == shown[f"u{i}"] + sum(r["gained"] for r in room2.to(f"u{i}", "quiz_result"))
        assert summary["questions"] == 3 and summary["progress"]["percent"] == 100


@pytest.mark.asyncio
async def test_an_ending_that_cannot_be_stored_is_tried_again_and_never_taught_on():
    async def ended_by_staff(store):
        room = FakeRoom()
        e = eng.ClassEngine(_plan(), _cfg(guesses=False), room, store=store)
        await _join(e, 2)
        await e.on_join("staff-1", "Admin", staff=True)
        _answering(room, e, _steady)

        def hook(event, inner=room.on_broadcast):
            inner(event)
            if event["type"] == "quiz_reveal" and event["round_id"] == "q1-t1c1":
                room.at(300, lambda: e.on_message("staff-1", {"type": "control", "action": "end"}))
        room.on_broadcast = hook
        return room, e, await _run(e, room)

    # a short failure: stored a few seconds later by the same server
    store = FakeStore()
    store.fail_final = 4
    room, e, summary = await ended_by_staff(store)
    assert store.final is summary and e.final_saved and store.final_tries == 5
    ended = room.last("ended")
    assert ended["reason"] == "ended_by_staff" and summary["ended_ms"] == ended["t"]
    marked = [c for c in store.checkpoints if c.get("ending")]
    assert marked and all(c["saved_ms"] >= ended["t"] for c in marked)        # only once every screen was told
    assert marked[-1]["ending"]["reason"] == "ended_by_staff" and marked[-1]["ending"]["summary"]["questions"] == 1
    assert not any(c.get("ending") for c in store.checkpoints if c["saved_ms"] < ended["t"])

    # a long one: this server gives up after a few minutes; whoever picks the class up stores the ending
    # as it was left, and teaches nothing
    store = FakeStore()
    store.fail_final = 10 ** 6
    room, e, summary = await ended_by_staff(store)
    assert store.final is None and not e.final_saved
    assert store.final_tries == 2 + len(eng.SAVE_FINAL_RETRY_SECONDS)
    gave_up_after = room.ms - room.last("ended")["t"]
    assert 150_000 <= gave_up_after <= 240_000
    saved = store.checkpoints[-1]

    room2, store2 = FakeRoom(), FakeStore()
    room2.ms = room.ms + 60_000
    e2 = eng.ClassEngine(_plan(), _cfg(guesses=False), room2, brain=FakeBrain(), store=store2, resume=saved)
    await _join(e2, 2)
    out = await _run(e2, room2)
    assert room2.spoken == [] and not room2.all("quiz_open") and not room2.all("board") and room2.warmed_at == []
    assert e2.carried_ending and e2.final_saved and out["reason"] == "ended_by_staff"
    assert store2.final == json.loads(json.dumps(summary))           # the ending as the first server left it
    assert room2.last("ended")["reason"] == "ended_by_staff" and room2.last("ended")["questions"] == 1
    assert room2.last("ended")["given"] is True                      # as the first server left it: it had been taught
    assert room2.to("u0", "snapshot")[-1]["handover"] is True        # asked before it ran: not teaching
    assert e2.snapshot("u0")["phase"] == "ended" and e2.snapshot("u0")["handover"] is False


@pytest.mark.asyncio
async def test_an_answer_is_timed_from_when_it_reached_the_server():
    room = FakeRoom()
    e = eng.ClassEngine(_plan(), _cfg(guesses=False), room)
    await _join(e, 3)

    def hook(event):
        if event["type"] == "quiz_open" and event["round_id"] == "q1-t1c1":
            rid, opened = event["round_id"], room.ms
            answer = {"type": "answer", "round_id": rid, "choice": 1}
            # the server was busy: all three have their turn 19.9 s in; u0's had arrived after 2 s
            room.at(19_900, lambda: e.on_message("u0", dict(answer), at_ms=opened + 2000))
            room.at(19_900, lambda: e.on_message("u1", dict(answer)))
            # a time that cannot be right (long ago, or not yet) is not believed
            room.at(19_900, lambda: e.on_message("u2", dict(answer), at_ms=opened - 60_000))
    room.on_broadcast = hook
    await _run(e, room)
    gained = [next(r for r in room.to(f"u{i}", "quiz_result") if r["round_id"] == "q1-t1c1")["gained"] for i in range(3)]
    pts = lambda ms_: scoring.points_for(correct=True, elapsed_ms=ms_, window_ms=20_000, streak_before=0)
    assert gained == [pts(2000), pts(19_900), pts(19_900)] and gained[0] > gained[1]


# ── the last look before the teacher's first words ──────────────────────────

@pytest.mark.asyncio
async def test_the_last_look_before_the_bell_can_call_the_class_off_or_move_it():
    # called off a moment before the bell: nothing is taught, and the class never began
    room, store = FakeRoom(), FakeStore()
    bell = room.ms + 30_000
    e = eng.ClassEngine(_plan(), _cfg(guesses=False, starts_at_ms=bell), room, store=store)
    await _join(e, 2)

    async def called_off():
        await e.end("cancelled")
    e.before_teaching = called_off
    summary = await _run(e, room)
    assert summary["reason"] == "cancelled" and summary["started_ms"] is None and room.spoken == []
    assert room.last("ended")["reason"] == "cancelled" and room.last("ended")["t"] == bell and store.final is summary
    assert room.last("ended")["given"] is False                      # a screen says it did not take place

    # moved by twenty minutes while people wait: the countdown moves, the face is put down, and she begins on the new bell
    room = RestRoom()
    bell = room.ms + 30_000
    later = bell + 20 * 60_000
    e = eng.ClassEngine(_plan(), _cfg(guesses=False, starts_at_ms=bell), room)
    await _join(e, 1)
    looks = []

    async def moved():
        looks.append(room.ms)
        if len(looks) == 1:
            e.move_bell(later)
    e.before_teaching = moved
    summary = await _run(e, room)
    assert [ev["starts_at_ms"] for ev in room.all("phase") if ev["phase"] == "lobby"] == [bell, later]
    assert looks == [bell, later] and summary["started_ms"] == later and summary["completed"]
    assert room.warmed_at == [bell - 10_000, later - 10_000] and room.rested_at == [bell]
    welcome = next(ev for ev in room.all("say") if ev["text"].startswith("Welcome"))
    assert welcome["t"] == later

    # moved while the lobby is still counting down (no look yet): the same
    room = FakeRoom()
    bell = room.ms + 60_000
    e = eng.ClassEngine(_plan(), _cfg(guesses=False, starts_at_ms=bell), room)
    await _join(e, 1)
    room.at(20_000, lambda: _call(e.move_bell, bell - 30_000))       # brought forward by half a minute
    summary = await _run(e, room)
    assert summary["started_ms"] == bell - 30_000
    e.move_bell(bell + 999_999)                                      # once a class has begun its bell does not move
    assert e.cfg.starts_at_ms == bell - 30_000

    # a look that fails does not stop the class
    room = FakeRoom()
    e = eng.ClassEngine(_plan(), _cfg(guesses=False), room)
    await _join(e, 1)

    async def broken():
        raise RuntimeError("the database is away")
    e.before_teaching = broken
    assert (await _run(e, room))["completed"]


async def _call(fn, *args):
    fn(*args)


@pytest.mark.asyncio
async def test_a_server_carrying_a_class_on_looks_first_and_says_nothing_if_the_class_is_not_its_own():
    room, store = FakeRoom(), FakeStore()
    e = eng.ClassEngine(_plan(), _cfg(guesses=False), room, store=store)
    await _join(e, 2)
    _answering(room, e, _steady)

    def hook(event, inner=room.on_broadcast):
        inner(event)
        if event["type"] == "say" and "Gravity pulls" in event["text"]:
            room.at(200, e.suspend)
    room.on_broadcast = hook
    assert (await _run(e, room)).get("suspended") is True
    saved, saves = store.checkpoints[-1], len(store.checkpoints)

    room2 = SlowFaceRoom(6)
    room2.ms = room.ms + 9000
    e2 = eng.ClassEngine(_plan(), _cfg(guesses=False), room2, store=store, resume=saved)
    await _join(e2, 2)
    looked = []

    async def not_ours():
        looked.append(room2.ms)
        # while it has not begun to teach again, it has saved nothing over the save it was given
        assert len(store.checkpoints) == saves
        await e2.suspend()
    e2.before_teaching = not_ours
    out = await _run(e2, room2)
    assert out.get("suspended") is True and looked == [room.ms + 9000 + 6000]
    assert room2.spoken == [] and not room2.all("quiz_open") and not room2.all("phase")
