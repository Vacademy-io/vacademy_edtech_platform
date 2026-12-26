"""2026-12-25, second round: the refusal correction asks for a call that holds NOTHING
but the refusal, and ships as "watch" (it writes down what it would have filed).

Every caller line of the second reviewer that was wrongly filed Not_Interested, or that
was wrong or missing as interest evidence, is a case here. All call text is made up."""
import json
import time

import pytest

from app import report
from tests.test_label_guards import CALLS, INCONCLUSIVE, WISH, _answer, _evidence, _post, _refused, _with_opening
from tests.test_label_promotions import BYE, COURSE, OPEN, PROMISE, WANTS, _agent, _o, _refuse, _report

AGAIN = "बस एक मिनट। क्या आप college में admission लेना चाहते हैं?"


def _then_no(earlier, last="नहीं"):
    return _refused(("a", OPEN), ("u", earlier), ("a", AGAIN), ("u", last), ("a", BYE))


# ── nothing else may have been said ──────────────────────────────────────────

@pytest.mark.parametrize("earlier", [
    # busy, or wait
    "अभी class में हूँ", "meeting में हूँ", "गाड़ी चला रहा हूँ", "office में हूँ", "duty पर हूँ भैया",
    "सोमवार को बात करते हैं", "खाना खा रहे हैं", "थोड़ा समय दीजिए", "abhi ruk jaiye", "free होकर बताता हूँ",
    "train में हूँ", "दो दिन रुकिए", "रुकिए", "बाहर हूँ", "काम कर रहा हूँ", "dukaan par hun", "hospital में हूँ",
    "class चल रही है", "आ रहा हूँ", "main class me hoon",
    # the wrong person
    "मैं वो नहीं हूँ जिसको आप खोज रहे हैं", "ये उनका नंबर नहीं है", "यहाँ इस नाम का कोई नहीं रहता", "मैं राहुल नहीं हूँ",
    "राहुल नहीं है यहाँ", "हम वो नहीं हैं", "नहीं है", "नहीं हूँ",
    # someone else it is for
    "cousin के लिए form भरा था", "मेरे दोस्त ने form भरा था", "मैं नहीं, छोटा भाई", "wife के लिए था",
    "beta ghar par nahi hai", "beti ke liye chahiye tha", "हम नहीं", "मैं नहीं", "मुझे नहीं", "हमें नहीं", "mujhe nahi",
    # a wish, a decision still to be made, a course no list knows, a question, a name
    "admission करवा दीजिए", "soch ke bataunga", "B.Pharma", "हाँ, D.El.Ed के लिए", "कौन बोल रहा है", "राहुल",
    "किस बारे में?", "आवाज़ नहीं आ रही है", "परेशान मत होइए", "हाँ, नहीं",
])
def test_one_other_word_anywhere_and_nothing_happens(earlier):
    for last in ("नहीं", "नहीं चाहिए", "admission नहीं लेना है", "call मत करना"):
        assert not _then_no(earlier, last), last


@pytest.mark.parametrize("earlier", [
    "हाँ", "हाँ जी बोलिए", "जी बताइए", "हेलो", "हैलो हैलो", "नमस्ते", "आवाज़ आ रही है", "हाँ, सुन रहा हूँ", "जी", "ठीक है",
    "नहीं", "नहीं, हेलो", "हम्म", "haan ji boliye", "ok", "नहीं चाहिए", "admission नहीं लेना है",
])
def test_a_greeting_a_yes_or_a_no_is_nothing_else(earlier):
    for last in ("नहीं", "नहीं चाहिए", "admission नहीं लेना है", "call मत करना"):
        assert _then_no(earlier, last), last


@pytest.mark.parametrize("asked, said", [
    ("क्या मैं राहुल जी से बात कर रही हूँ?", "नहीं"), ("क्या अभी बात कर सकते हैं?", "नहीं"),
    ("हेलो, क्या आप मुझे सुन पा रहे हैं?", "नहीं"), ("क्या मैं बाद में बात करूँ?", "हाँ"),
    ("क्या हमारे counselor आपको call कर लें?", "हाँ जी"),
    ("क्या आपको Student Credit Card चाहिए?", "नहीं चाहिए"), (COURSE, "इसमें से कोई नहीं करना है"),
])
def test_an_earlier_yes_or_no_can_say_a_lot(asked, said):
    assert not _refused(("a", OPEN), ("u", "हाँ"), ("a", asked), ("u", said), ("a", AGAIN), ("u", "नहीं"), ("a", BYE))
    assert _refused(("a", OPEN), ("u", "हाँ"), ("a", "अच्छा, और बताइए।"), ("u", "हाँ"), ("a", AGAIN), ("u", "नहीं"))


@pytest.mark.parametrize("text", [
    WISH, "BBA", "बाद में", "मैं busy हूँ", "मुझे call कीजिएगा", "सोच के बताएंगे", "soch ke batayenge", "हम देख लेंगे",
    "गलत नंबर है", "मेरी बहन", "भाई को नहीं लेना है", "beta nahi hai", "मेरे दोस्त को",
])
def test_the_scans_of_the_first_round_still_stand(text):
    assert report._speaks_against_a_refusal(text)
    assert not report._speaks_against_a_refusal("admission नहीं लेना है")


# ── what the last word may be ────────────────────────────────────────────────

SIDE_QUESTIONS = [
    "क्या आपको Student Credit Card चाहिए?", "क्या आपको इस scheme का फायदा चाहिए?", "क्या आपको bus चाहिए?",
    "क्या आप Varanasi में पढ़ना चाहेंगे?", "क्या आपको coaching भी चाहिए?", "क्या आप college देखने आना चाहेंगे?",
    "क्या आपको online class चाहिए?", "क्या आप entrance test देना चाहते हैं?", "क्या मैं फिर से समझा दूँ?",
    "क्या मैं counselor से connect कर दूँ?", "क्या आपको counselor का call चाहिए?", "क्या सीट book कर दूँ?",
    "management में interest है?", "क्या आपको hostel चाहिए?", COURSE, "क्या आप इनमें से कोई course करना चाहेंगे?",
    "क्या आप BBA या BCA करना चाहेंगे?", "क्या आप इस course में admission लेना चाहते हैं?",
    "क्या आप अपने बच्चे का admission कराना चाहते हैं?", "हमारे counselor आपको call करेंगे।", "हमारे यहाँ admission चल रहे हैं।",
    "आप admission लेना चाहते हैं।", "क्या आप admission लेना चाहते हैं? हम hostel और bus भी देते हैं।",
    "क्या मैं राहुल जी से बात कर रही हूँ? क्या आप admission लेना चाहते हैं?",
    "क्या आप मुझे सुन पा रहे हैं? क्या आप admission लेना चाहते हैं?",
]


@pytest.mark.parametrize("asked", SIDE_QUESTIONS)
def test_a_refusal_with_no_object_counts_only_after_the_offer_question(asked):
    for said in ("नहीं", "नहीं चाहिए", "नहीं करना है", "रहने दीजिए", "जरूरत नहीं है", "interest नहीं है", "not interested"):
        for yes in ("हाँ जी", "हम्म"):
            assert not _refused(("a", OPEN), ("u", yes), ("a", asked), ("u", said), ("a", PROMISE)), said
            assert _refused(("a", OPEN), ("u", yes), ("a", AGAIN), ("u", said), ("a", PROMISE)), said


@pytest.mark.parametrize("said", [
    "admission नहीं लेना है", "admission नहीं चाहिए", "दाखिला नहीं करवाना", "admission nahi lena", "नहीं लेना है admission",
    "college में admission नहीं लेना है", "मुझे admission में interest नहीं है", "call मत करना",
    "दोबारा फोन मत कीजिए", "phone mat karna", "don't call me", "phone call मत करना",
])
def test_a_refusal_that_names_admission_or_calls_needs_no_question(said):
    """… unless we had just asked about a narrower admission, or about a call or a talk:
    then the caller's words only hand our own back."""
    narrower = {"क्या आप Varanasi में पढ़ना चाहेंगे?", "क्या आप इस course में admission लेना चाहते हैं?",
                "क्या आप अपने बच्चे का admission कराना चाहते हैं?"}
    talk = {x for x in SIDE_QUESTIONS if "counselor" in x or "बात कर" in x}
    assert len(talk) == 4
    for asked in SIDE_QUESTIONS:
        assert _answer(said, asked) is (asked not in (narrower if "admission" in said or "दाखिला" in said else talk)), asked


@pytest.mark.parametrize("said, asked", [
    ("admission नहीं चाहिए", "क्या आपको दूसरे शहर के college में admission चाहिए?"),
    ("नहीं लेना है admission", "क्या आप management quota से admission लेना चाहते हैं?"),
    ("admission नहीं चाहिए", "आप दूसरे शहर में admission लेना चाहते हैं।"),
    ("admission नहीं चाहिए", "क्या दूसरे शहर में admission चलेगा? क्या आपको bus चाहिए?"),
    ("नहीं नहीं लेना है admission", "तो आपको admission नहीं लेना है?"),      # "no no, I do want it"?
    ("नहीं पढ़ना है", "क्या आपको सुबह वाली class चाहिए?"), ("नहीं पढ़ना है", "क्या आप hostel में रहना चाहेंगे?"),
    ("call नहीं करना है", "क्या शाम को call करवा दूँ?"), ("फोन ना करें", "counselor से बात करनी है?"),
    ("फोन ना करें", "क्या किसी से बात करनी है?"), ("फोन ना करें", "क्या शाम को ठीक रहेगा?"),
    ("call मत करना", "हमारे counselor आपको call करेंगे।"), ("call मत करना", "क्या मैं फोन कर दूँ?"),
    ("call मत करना", "क्या मैं counselor को बोल दूँ?"),
    ("परेशान मत करो", COURSE), ("disturb मत कीजिए", "क्या आपको bus चाहिए?"),   # said to a child in the room?
])
def test_words_that_only_answer_a_narrower_question(said, asked):
    assert not _refused(("a", OPEN), ("u", "जी हाँ"), ("a", asked), ("u", said), ("a", BYE))
    assert _refused(("a", OPEN), ("u", "जी हाँ"), ("a", AGAIN), ("u", said), ("a", BYE))
    # our own opening may well say "call"
    calling = "नमस्ते! मैं आरुषि, college से call कर रही हूँ। क्या आप college में admission लेना चाहते हैं?"
    assert _refused(("a", calling), ("u", said), ("a", BYE))


# ── a yes, a no or a courtesy means what it answers ──────────────────────────

@pytest.mark.parametrize("said", ["हाँ", "हाँ जी", "ठीक है", "ठीक है जी", "जी", "हम्म", "अच्छा", "नहीं", "जी नहीं", "हाँ भाई"])
def test_an_earlier_yes_or_no_is_empty_only_after_the_offer_or_pleasantries(said):
    for asked in (
            "क्या आप राहुल बोल रहे हैं?", "क्या ये राहुल जी का नंबर है?", "क्या मेरी बात राहुल जी से हो रही है?",
            "क्या राहुल जी घर पर हैं?", "क्या आप free हैं अभी?", "क्या आपके पास दो मिनट हैं?",
            "क्या आप अभी class में हैं?", "क्या आप गाड़ी चला रहे हैं?", "क्या आप कहीं बाहर हैं?",
            "क्या ये admission आपके बेटे के लिए है?", "क्या आपके बच्चे का admission कराना है?",
            "क्या घर में किसी और को admission चाहिए?", "क्या आप किसी और के लिए पूछ रहे हैं?",
            "क्या आप राहुल जी के पिताजी हैं?", "क्या आप BCA करना चाहते हैं?",
            "क्या आप थोड़ा समय ले कर सोचना चाहेंगे?", "क्या आपको समझ आया?",
            "ठीक है, मैं शाम को call करूँगी।", "हमारे counselor कल आपसे बात करेंगे।", "हमारे counselor आपसे बात करेंगे।",
            "क्या आप free हैं? " + AGAIN, "क्या ये आपके बेटे के लिए है? हेलो, क्या आप मुझे सुन पा रहे हैं?"):
        assert not _refused(("a", OPEN), ("u", "जी बोलिए"), ("a", asked), ("u", said), ("a", AGAIN), ("u", "नहीं"), ("a", BYE)), asked
    for asked in (AGAIN, "अच्छा, और बताइए।", "धन्यवाद जी।"):
        assert _refused(("a", OPEN), ("u", "जी बोलिए"), ("a", asked), ("u", said), ("a", AGAIN), ("u", "नहीं"), ("a", BYE)), asked


def test_a_greeting_or_go_on_is_empty_wherever_it_is_said():
    for said in ("हेलो", "बोलिए", "आवाज़ आ रही है", "हेलो, बताइए"):
        for asked in ("क्या आप free हैं अभी?", "मैं college से बोल रही हूँ।"):
            assert _then_no_after(asked, said), (asked, said)
    assert _then_no_after("मैं college से बोल रही हूँ।", "हाँ जी बोलिए")
    assert not _then_no_after("क्या आप free हैं अभी?", "हाँ जी बोलिए")
    assert not _then_no_after("क्या आप free हैं अभी?", "है")
    for later in ("शाम को बात करूँगी।", "मैं फिर से call करूँगी।"):
        assert not _then_no_after(later, "ठीक है बताइए"), later
    assert _refused(("a", "ठीक है, " + AGAIN), ("u", "नहीं"), ("a", BYE))
    # "yes" to "can you hear me?" says nothing; "no" does
    for asked in ("हेलो, क्या आप मुझे सुन पा रहे हैं?", OPEN + " हेलो, क्या आप मुझे सुन पा रहे हैं?"):
        assert _then_no_after(asked, "हाँ जी") and not _then_no_after(asked, "नहीं")
    for said in ("आवाज़ आ रही नहीं", "भाई", "भैया है", "bhai"):
        assert not _then_no(said), said
    for said in ("भाई", "भैया है"):
        assert not _then_no_after("admission किसके लिए चाहिए?", said)


def _then_no_after(asked, said):
    return _refused(("a", OPEN), ("u", "जी बोलिए"), ("a", asked), ("u", said), ("a", AGAIN), ("u", "नहीं"), ("a", BYE))


@pytest.mark.parametrize("before", [
    "क्या आप राहुल बोल रहे हैं?", "क्या ये राहुल जी का नंबर है?", "जी, क्या आप free हैं?", "क्या मेरी आवाज़ आ रही है?",
    "क्या 12th हो गया है?", "क्या आपको हमारी scheme के बारे में पता है?", "हेलो, क्या आप मुझे सुन पा रहे हैं?",
    "नमस्ते, क्या राहुल जी बोल रहे हैं?", "जी, क्या आप free हैं।", "नमस्ते, आप राहुल जी बोल रहे हैं न।", "आप free हैं ना,",
    "नमस्ते, क्या राहुल जी बोल रहे हैं,",
])
def test_one_no_to_two_questions_is_unclear(before):
    offer = "तो क्या आप हमारे यहाँ हमारे college में या किसी भी college में admission लेना चाहते हैं?"
    assert len(offer) > 70 and _refused(("a", offer), ("u", "नहीं"), ("a", BYE))
    for said in ("नहीं", "नहीं चाहिए", "नहीं पढ़ना है"):
        for asked in (offer, "नमस्ते! " + offer):
            assert not _refused(("a", before + " " + asked), ("u", said), ("a", BYE))
            assert not _refused(("a", OPEN), ("u", "जी बोलिए"), ("a", before + " " + AGAIN), ("u", said), ("a", BYE))
        # the offer itself asked twice, into a silence, is still one question
        assert _refused(("a", OPEN), ("a", AGAIN), ("u", said), ("a", BYE))


def test_not_studying_answers_a_question_about_studying_one_thing():
    for said in ("हमें नहीं पढ़ना", "नहीं पढ़ना है", "पढ़ाई नहीं करनी है"):
        for asked in (OPEN, AGAIN):
            assert _answer(said, asked)
        for asked in ("आप किस शहर से हैं?", "क्या आपको bus चाहिए?", "क्या आप Varanasi में पढ़ना चाहेंगे?", "क्या आप BBA करना चाहते हैं?"):
            assert not _answer(said, asked)
    study = "नमस्ते! क्या आप हमारे college में पढ़ना चाहते हैं?"
    assert _refused(("a", study), ("u", "नहीं पढ़ना है"), ("a", BYE))
    assert _answer("हमें admission लेकर नहीं पढ़ना", OPEN) is False      # a word no list knows


@pytest.mark.parametrize("said", [
    # a part of a list, or one thing
    "ये नहीं करना है", "इसमें से कोई नहीं करना है", "इसमें से कोई course नहीं चाहिए", "कोई नहीं चाहिए", "ये वाला नहीं चाहिए",
    "course नहीं करना है", "कोर्स नहीं चाहिए", "इनमें से नहीं चाहिए", "I don't want any", "इस college में admission नहीं लेना है",
    "college नहीं चाहिए",
    # not me
    "हम नहीं", "मैं नहीं", "मुझे नहीं", "हमें नहीं", "mujhe nahi", "मेरा नहीं करवाना है", "मुझे तो नहीं लेना है", "भाई को नहीं लेना है",
    # not a refusal at all
    "परेशान मत होइए", "मत कीजिए", "call मत रखिए", "नहीं नहीं बोलिए", "सब्जी नहीं चाहिए", "दूध नहीं लेना है आज", "नहीं?",
    "call नहीं चाहिए", "admission की जानकारी नहीं चाहिए", "admission नहीं लेना है, admission लेना है",
])
def test_these_last_words_leave_a_doubt(said):
    assert not _answer(said)
    assert not _answer(said, AGAIN)


@pytest.mark.parametrize("said", [
    "मेरा interest नहीं है", "meri interest nahi hai", "hame nahi chahiye", "मुझे नहीं चाहिए", "नहीं, रहने दीजिए",
    "जी नहीं, नहीं लेना है", "admission, नहीं चाहिए", "नहीं भैया", "interest nahi",
])
def test_and_these_do_not(said):
    assert _answer(said)
    assert not _answer(said, "क्या आपको bus चाहिए?")


def test_the_offer_is_the_openings_own_question_or_a_plain_one():
    card = "नमस्ते! क्या आप Bihar Student Credit Card Scheme से college में admission लेना चाहते हैं?"

    def no_to(asked, opening=card):
        return _refused(("a", opening), ("u", "हाँ"), ("a", asked), ("u", "नहीं"), ("a", BYE))
    assert _refused(("a", card), ("u", "नहीं"), ("a", BYE)) and no_to("फिर से पूछूँ, " + card[8:]) is False
    assert no_to(card[8:]) and no_to("क्या आप admission लेना चाहते हैं?")
    for part in ("क्या आप Bihar में admission लेना चाहते हैं?", "क्या आप Student Credit Card लेना चाहते हैं?",
                 "क्या आप Bihar Student Credit Card Scheme से card लेना चाहते हैं?",
                 "क्या आप Bihar Student Credit Card Scheme से college में लेना चाहते हैं?"):
        assert not no_to(part), part
    listed = "नमस्ते! क्या आप BBA, BCA या B.Tech में admission लेना चाहते हैं?"
    assert no_to(listed[8:], listed)
    assert not no_to("क्या आप BBA, BCA में admission लेना चाहते हैं?", listed)


# ── the last word, and what comes after it ───────────────────────────────────

@pytest.mark.parametrize("line, skipped", [
    (BYE, True), ("धन्यवाद राहुल जी, आपका दिन शुभ हो।", True), ("कोई बात नहीं, समय देने के लिए धन्यवाद। नमस्ते!", True),
    ("ठीक है।", False),                                                  # asks nothing, and is no goodbye
    ("एक बार फिर पूछ लूँ, आप admission लेना चाहते हैं।", False),
    ("आप admission लेना चाहते हैं", False),
    ("हमारे counselor आपको call करेंगे। धन्यवाद!", False),                    # a yes to the call
    ("WhatsApp पर details भेज देती हूँ। धन्यवाद!", False),
    ("धन्यवाद। ठीक है?", False),
])
def test_a_courtesy_is_skipped_only_after_a_goodbye(line, skipped):
    for yes in ("हाँ जी", "ठीक है"):
        assert _refused(("a", OPEN), ("u", "नहीं"), ("a", line), ("u", yes)) is skipped


def test_a_yes_and_a_no_in_one_breath_is_no_answer():
    for no in ("नहीं", "नहीं चाहिए"):
        assert not _refused(("a", OPEN), ("u", "हाँ"), ("u", no), ("a", BYE))
        assert _refused(("a", OPEN), ("u", "हेलो"), ("u", no), ("a", BYE))
        assert _refused(("a", OPEN), ("u", "नहीं चाहिए"), ("u", no), ("a", BYE))
    assert not _refused(("a", OPEN), ("u", "नहीं"), ("a", BYE), ("u", "admission नहीं चाहिए"), ("u", "हाँ"))
    assert _refused(("a", OPEN), ("u", "नहीं"), ("a", BYE), ("u", "admission नहीं चाहिए"), ("u", "धन्यवाद"))
    assert not _refused(("a", "नमस्ते!"), ("u", "admission नहीं चाहिए"), ("a", BYE)), "nothing was offered yet"
    assert not _refused(("a", OPEN), ("a", BYE), ("u", "ठीक है"))


def test_a_cut_opening_gives_no_refusal_whatever_is_said():
    for how in ("cut", "hangup"):
        got = _refuse(_with_opening(how, ("u", "admission नहीं लेना है"), ("a", OPEN), ("u", "admission नहीं लेना है")))
        assert got == {"disposition": "Incomplete"}


# ── interest: the small repairs ──────────────────────────────────────────────

@pytest.mark.parametrize("said", [
    "admission करवा दीजिए", "admission करा दीजिए", "admission दिला दीजिए बच्ची का", "बेटे का admission दिलवा दीजिए",
    "admission karwa dijiye", "yes I would like to join", "I want to join", "I want to join your college",
    "want to take admission", "I would like to take admission", "मुझे नहीं, उसको लेना है", "मेरे भाई को लेना है",
    "राहुल को लेना है", "result के बाद लेना है", "हाँ, इस साल तो लेना है", "haan ji lena hai", "bhai ko lena hai", "12th pass करके लेना है",
    "आगे पढ़ना है", "हाँ अभी लेना है", "मेरी बेटी लेना चाहती है", "इस साल लेना है",
])
def test_wishes_the_first_round_missed(said):
    assert _evidence(("a", OPEN), ("u", said), ("a", PROMISE)) == said


@pytest.mark.parametrize("said", [
    "दवा लेना है अभी", "मुझे नई bike लेना है", "ticket लेना है मुझे", "question paper लेना है", "dawa lena hai",
    "दवा तो अभी लेना है", "admission cancel करवा दीजिए", "मेरी बात करवा दीजिए", "loan दिला दीजिए", "I want to join the army",
    "I would like to know about admission",
    "I would like to know admission details", "recharge करवा दीजिए", "ये काम करवा दीजिए", "नहीं, लेना है", "admission मत करवा दीजिए",
])
def test_these_are_still_no_wish(said):
    assert _evidence(("a", OPEN), ("u", said), ("a", PROMISE)) is None


def test_a_bare_lena_hai_must_answer_the_offer_or_the_course_question():
    def said_after(asked, said="हाँ, लेना है"):
        return _evidence(("a", "नमस्ते!"), ("u", "जी"), ("a", asked), ("u", said), ("a", PROMISE))
    for asked in (OPEN, COURSE, "BBA या BCA?", "तो आप BBA करना चाहते हैं?", "क्या आप B.Tech करना चाहते हैं?", "आप admission लेना चाहते हैं।", OPEN + " हेलो, क्या आप मुझे सुन पा रहे हैं?"):
        assert said_after(asked), asked
        for words in ("जी लेना चाहते हैं", "haan lena hai"):
            assert said_after(asked, words), asked
    for asked in ("क्या आपको ticket चाहिए?", "क्या आपने BBA किया है?", "आप किस शहर से हैं?", "अच्छा।"):
        assert said_after(asked) is None, asked
        assert said_after(asked, "admission लेना है"), asked
        assert said_after(asked, "admission की बात थी, लेना है"), asked


def test_a_confirmed_course_reaches_the_label_question(monkeypatch):
    for asked in ("तो आप BBA करना चाहते हैं?", "क्या आप B.Tech करना चाहते हैं?"):
        for said in ("हाँ, लेना है", "जी लेना चाहते हैं", "haan lena hai"):
            turns = (("a", OPEN), ("u", "हाँ जी"), ("a", asked), ("u", said), ("a", PROMISE))
            p = _report(monkeypatch, _o(*turns), INCONCLUSIVE, second="Interested_Course_Named")
            assert p["disposition"] == "Interested_Course_Named"


def test_reading_a_very_long_line_stays_quick():
    """The analysis shares its event loop with live calls. The old way took over a second."""
    for words in ("I want to ", "दवा लेना है "):
        def secs(n):
            line, best = words * n, 9.0
            for _ in range(3):
                t = time.perf_counter()
                report._want_said(line)
                best = min(best, time.perf_counter() - t)
            return best
        assert secs(1600) < 9 * secs(400) + 0.02      # four times the words, not sixteen times the time


def _after_yes(said, asked=COURSE, yes="हाँ जी", agent=None):
    return report._promotion_evidence(_o(("a", OPEN), ("u", yes), ("a", asked), ("u", said), ("a", PROMISE), agent=agent))


@pytest.mark.parametrize("said", [
    "papa se puch ke bataunga", "beti se puchna padega", "soch ke bataunga", "ghar pe puch kar bataunga",
    "बेटी 12th में है", "बेटा आगे पढ़ेगा", "BCA", "B.Tech computer science वाला", "जी BBA",
])
def test_after_a_yes_these_words_are_evidence(said):
    assert _after_yes(said) == said


@pytest.mark.parametrize("said", [
    "बेटी की शादी है", "मेरा बेटा नौकरी करता है", "बेटा उधर मत जाओ", "मैं teacher हूँ, बच्चों को पढ़ाता हूँ", "बेटे का नाम राहुल है",
    "मेरा बेटा college में नौकरी करता है", "बच्चा सो रहा है", "aap puch rahi hain", "नहीं चाहिए, बेटी पढ़ती है",
    "BCA नहीं", "BCA क्या होता है", "BCA कर रहे हैं", "BCA किया था", "मैं BCA में हूँ", "BCA कर लिया है", "BCA की fees", "MBA",
    "मैडम हमारे पड़ोस में सब लोग BCA वाले ही",
])
def test_after_a_yes_these_are_not(said):
    assert _after_yes(said) is None


def test_a_course_is_picked_only_after_a_yes_to_the_offer_and_a_course_question():
    assert _after_yes("BCA", asked="आप कौन सा course करना चाहेंगे?") is None     # nobody named BCA
    named = _agent(systemPrompt=_agent()["systemPrompt"] + "Courses: BBA, BCA.")
    assert _after_yes("BCA", asked="आप कौन सा course करना चाहेंगे?", agent=named) == "BCA"
    assert _after_yes("BCA", asked="आप अभी कौन सा course कर रहे हैं?", agent=named) is None
    assert _after_yes("BCA", asked="क्या आप college में admission लेना चाहते हैं?", agent=named) is None
    assert _after_yes("BCA", yes="हम्म") is None
    assert _after_yes("BCA", yes="नहीं") is None
    # the yes was to something else
    assert _evidence(("a", "क्या आप student हैं?"), ("u", "हाँ"), ("a", COURSE), ("u", "BCA"), ("a", PROMISE)) is None


def test_what_a_refusal_takes_back():
    side = "क्या आपको bus चाहिए?"
    ask = "बेटी से पूछना पड़ेगा"
    for first, last in ((WISH, WISH), ("हाँ", ask)):
        def left(asked, said):
            return _evidence(("a", OPEN), ("u", first), ("a", COURSE), ("u", last), ("a", asked), ("u", said), ("a", PROMISE))
        assert left(side, "नहीं चाहिए") == last and left(side, "नहीं") == last
        for asked, said in ((OPEN, "नहीं चाहिए"), (OPEN, "नहीं"), (side, "admission नहीं लेना है"), (side, "call मत करना")):
            assert left(asked, said) is None, said
        for asked in ("क्या आपको bus चाहिए?", OPEN):
            assert left(asked, "नहीं पढ़ना है") is None
        for asked in ("क्या आप BBA करना चाहते हैं?", "क्या आप Varanasi में पढ़ना चाहेंगे?"):
            assert left(asked, "नहीं पढ़ना है") == last
        for check in ("क्या मैं राहुल जी से बात कर रही हूँ?", "क्या आप मुझे सुन पा रहे हैं?"):
            assert left(check + " क्या आप admission लेना चाहते हैं?", "नहीं") == last
    study = "नमस्ते! क्या आप हमारे college में पढ़ना चाहते हैं?"
    assert _evidence(("a", study), ("u", WISH), ("a", study), ("u", "नहीं पढ़ना है"), ("a", PROMISE)) is None
    for said in ("BCA नहीं चाहिए", "BCA में admission नहीं लेना है", "loan नहीं चाहिए", "admission के लिए loan नहीं चाहिए"):
        assert _evidence(("a", OPEN), ("u", WISH), ("a", OPEN), ("u", said), ("a", PROMISE)) == WISH, said
    # asked nothing: it refuses the promised call. A plain wish stays for the label question.
    assert _evidence(("a", OPEN), ("u", "हाँ"), ("a", COURSE), ("u", ask), ("a", PROMISE), ("u", "नहीं चाहिए")) is None
    assert _evidence(("a", OPEN), ("u", WISH), ("a", PROMISE), ("u", "नहीं चाहिए")) == WISH


# ── off, watch, on ───────────────────────────────────────────────────────────

def _call(first, asked=None, last=None):
    more = (("a", asked), ("u", last)) if asked else ()
    return (("a", OPEN), ("u", first), *more, ("a", BYE))


REFUSED = [_call(x) for x in (
    "नहीं", "जी नहीं", "नहीं चाहिए", "नहीं लेना है", "नहीं करना है", "रहने दीजिए", "ज़रूरत नहीं है", "interest नहीं है",
    "not interested", "I don't want", "admission नहीं लेना है", "दाखिला नहीं करवाना", "हमें नहीं पढ़ना", "admission nahi lena",
    "call मत करना", "phone mat karna", "नहीं मैडम, धन्यवाद", "nahi chahiye")] + [
    _call("हाँ जी", AGAIN, "नहीं"), _call("हेलो", AGAIN, "नहीं चाहिए"), _call("हाँ", "क्या आपको bus चाहिए?", "admission नहीं चाहिए"),
    _call("नहीं", COURSE, "दोबारा फोन मत कीजिए")]
WOULD = ("dispositionWouldBe", "dispositionWouldBeWhy")


@pytest.mark.parametrize("turns", REFUSED)
def test_watch_changes_nothing_but_its_two_keys(monkeypatch, turns):
    said = [t for r, t in turns if r == "u"][-1]

    def post(mode):
        o = _o(*turns)
        o.connected_at, o.ended_at = 1000.0, 1030.0
        return _report(monkeypatch, o, {**INCONCLUSIVE, "summary": "s"}, report_refusal_correction=mode)
    off, watch, on = post("off"), post("watch"), post("on")
    assert off["disposition"] == "Incomplete" and off["followUpGist"] == "Worth a call."
    assert [off[k] for k in WOULD] == [on[k] for k in WOULD] == [None, None]
    assert watch["dispositionWouldBe"] == "Not_Interested"
    rule, words = watch["dispositionWouldBeWhy"].split(": ")
    assert rule in report._REFUSAL_RULES.values() and words == f"“{said}”"
    assert list(watch) == list(off)
    assert json.dumps({k: v for k, v in watch.items() if k not in WOULD}) == json.dumps(
        {k: v for k, v in off.items() if k not in WOULD})
    changed = {k for k in on if on[k] != off[k]}
    assert changed == {"disposition", "dispositionPromotedFrom", "followUp", "followUpGist"}
    assert (on["disposition"], on["dispositionPromotedFrom"], on["followUp"]) == ("Not_Interested", "Incomplete", "SKIP")
    assert on["followUpGist"] == f"Skip — the caller refused: “{said}”."


def test_watch_is_the_default_and_says_so_once_in_the_log(monkeypatch):
    lines = []
    monkeypatch.setattr(report.logger, "info", lambda msg, *a, **k: lines.append(str(msg) % a if a else str(msg)))
    got = _refuse(_o(("a", OPEN), ("u", "नहीं" + " नहीं" * 40), ("a", BYE)), mode="watch")
    assert got["disposition"] == "Incomplete" and len([x for x in lines if "watch only" in x]) == 1
    assert got["dispositionWouldBeWhy"] == "a bare no to the offer question: “" + ("नहीं" + " नहीं" * 40)[:90] + "”"
    # a value nobody planned for is never "on"
    assert _refuse(_o(*REFUSED[0]), mode="ON!")["disposition"] == "Incomplete"
    assert _refuse(_o(*REFUSED[0]), mode="off") == {"disposition": "Incomplete"}
    assert _refuse(_o(*_call("अभी class में हूँ", AGAIN, "नहीं")), mode="watch") == {"disposition": "Incomplete"}


def test_each_correction_has_its_own_switch(monkeypatch):
    for promote in (True, False):
        for mode, label in (("on", "Not_Interested"), ("watch", "Incomplete"), ("off", "Incomplete")):
            p = _report(monkeypatch, _o(*REFUSED[0]), INCONCLUSIVE, second="Interested_No_Course",
                        report_promote_evidenced=promote, report_refusal_correction=mode)
            assert p["disposition"] == label
            p = _report(monkeypatch, _o(*WANTS), INCONCLUSIVE, second="Interested_No_Course",
                        report_promote_evidenced=promote, report_refusal_correction=mode)
            assert p["disposition"] == ("Interested_No_Course" if promote else "Incomplete")
            assert p["dispositionWouldBe"] is None


def test_every_call_posts_the_two_keys(monkeypatch):
    for turns in CALLS:
        assert set(WOULD) <= set(_post(monkeypatch, report, turns, "Incomplete", False, True))
