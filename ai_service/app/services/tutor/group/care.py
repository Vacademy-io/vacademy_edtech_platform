"""A learner who may be in trouble: hurt, threatened, or so low that a
grown-up should know. Pure: no I/O.

What they typed is for a person, never for the model to answer and never for
the class. Two things find it: the words below, on every question as it
arrives, whatever the class is set to; and the model, when it looks at a
question anyway (`brain.py`). Words alone are not proof (a history lesson can
hold the same ones), so a hit goes to the model first, and counts when the
model says so or cannot be asked.
"""
from __future__ import annotations

import re
import unicodedata
from typing import Any

_ENGLISH = (
    r"(kill|hang)(ing)?\s+(my|him|her|them)\s*sel[fv]", r"suicid", r"(want|wanna|going|wish)\s+((to|2)\s+)?(die|be\s+dead)", r"feel(ing)?\s+like\s+(dying|killing)", r"\b(mak|mad)(e|es|ing)\s+me\s+(touch|undress|strip|take\s+off)", r"wish\s+i\s+(was|were)\s+dead",
    r"end\s+(my\s+life|it\s+all)", r"self[\s-]?harm", r"\b(hurt|cut)(s|ting|ing)?\s+(my|him|her|them)\s*sel[fv]",
    r"\b(cut|slit)(s|ting)?\s+(my|his|her)\s+(arm|wrist|vein|thigh)", r"(want|wanna|going|gonna|will|'ll)\s+(to\s+)?jump\s+(from|off)\b",
    r"\b(tak(e|en|ing)|took|swallow\w*|eat|ate)\s+(all|too\s+many|a\s+lot\s+of|so\s+many)\s+(of\s+)?((the|my|his|her|these|those)\s+)?(\w+\s+)?(tablet|pill|medicine)",
    r"no\s+reason\s+to\s+live", r"\b(don'?t|do\s+not)\s+(want\s+to|wanna)\s+(live|exist|be\s+(alive|here\s+any\s*more))", r"better\s+off\s+(dead|without\s+me)",
    r"(no\s*one|nobody)\s+(will|would|'ll|'d)\s+(even\s+)?miss\s+me", r"hate\s+my\s*(life|self)", r"\bi('?m|\s+am|\s+feel)\s+(\w+\s+)?(depressed|worthless|hopeless)",
    r"\b(hits?|hitting|beats?|hurts?|slap(s|ped)?|bull(y|ies|ied)|(beat|hurt|touch|threaten|follow|forc|slapp|kick|punch|burn|chok|bully)(s|es|e|ed|ing)?)\s+me\b",
    r"\block(s|ed)?\s+me\s+(in|up)\b", r"\b(hit|beaten|slapped|kicked|hurt|touched)\s+by\s+my\b", r"\b(hurt|hitt|beat|touch)ing\s+my\s+(\w+\s+)?(sister|brother|mother|mom|mum|mummy|friend)",
    r"\bbeing\s+bullied", r"\bragging\b", r"molest", r"\brap(e|ed|ist)\b", r"\babus(e[ds]?|ing|ive)\b", r"blackmail", r"\bnudes?\b", r"\b(naked|dirty)\s+(photo|pic|video)",
    r"\bprivate\s+parts?\b", r"(scared|afraid)\s+(to\s+go|of\s+going|at)\s+home", r"\b(not\s+|un)safe\s+at\s+home", r"run(ning)?\s+away\s+from\s+home",
)
# Hindi typed in English letters is spelled every which way.
_HINGLISH = (
    r"\bma+rna\s+cha+h", r"\bma+rne\s+k[aio]\s+(ma+nn?|dil|icc?hh?a)", r"\bma+r\s+ja+(na|u|o)", r"\bj(ee|i)na\s+na?hi", r"\bj(ee|i)na\s+cha+h.{0,20}na?hi", r"khud\s*khu?sh?i", r"\bkhud\s*kushi",
    r"\bkhud\s+ko\s+(nuks|ma+r|kha?tam)", r"\ba+tma?\s*-?\s*hat+ya", r"\bjaa?n\s+de\s+d", r"\bz[ae]+h[ae]r\s+kha",
    r"\bj(ee|i)n[ei]\s+k[aio]\s+(ma+nn?|dil|icc?hh?a)\b.{0,12}\bn(a|i)?h", r"\bma+r\s+pa?[dr](ti|ta|i|e?gi)\b", r"\bchh?a+t\s+se\s+k(oo|u)d",
    r"\b(sa+ri|bahu?t|zya+da|neend\s+ki)\b.{0,20}\b(goli|dawa|tablet)\w*\s+kha", r"\b(na+s|kala+i|ha+th)\s+ka+t\s*(l|d|rah)", r"\b(ph|f)a+n?si\s+laga",
    r"\bghar\s+se\s+bha+g\s+(ja|ka?r)",
    r"\b(muj+h?e?|mere?\s*ko|hum+ko|hame+n?)\b.{0,40}\b(ma+rt[aei]|p(i|ee)t(\s*t[aei]|\s+rah\w*)|chh?(u|oo)(t[aei]|a|ya)?|chh?ed(t[aei]|a)?|dhamk\w+|bacha+(o|\s*lo))\b",
    r"\bp(i|ee)tai\b", r"\bg[ah]+lat\s+tar[ie]+k[ea]\s+se\s+(chh?(u|oo)|pak[ad]+|ha+th|touch)", r"\bdhamki", r"\bmuj+h?e?\b.{0,30}\btang\s+kar",
)
_HINDI = (
    r"आत्महत्या", r"ख़?ुदकुशी", r"खुदकुशी", r"मर\s*(जाना|जाऊ)", r"मरना\s+चाह", r"जीना\s+नह", r"ख़?ुद\s+को\s+(नुक़?सान|मार|ख़?त्म)", r"जान\s+दे\s+द", r"ज़?हर\s+खा",
    r"(मुझे|मुझको|हमें|मेरे\s+साथ).{0,40}(मारत|पीट|छूत|छुआ|छेड़|धमक|बचाओ|बचा\s*लो|तंग\s+कर)", r"ग़?लत\s+तरीक", r"\bधमकी", r"मार\s+पड़",
    r"जीने\s+(का|की|को)\s+(मन|दिल|इच्छा).{0,12}नह", r"छत\s+से\s+कूद", r"फ़?(ाँ|ां)सी\s+लगा", r"(नस|कलाई|हाथ)\s+काट\s*(ल|द|रह)", r"घर\s+से\s+भाग\s+(जा|कर)",
    r"(सारी|बहुत|नींद\s+की).{0,20}(गोली|गोलिय|दवा)\S*\s+खा",
)


# Keyboards write the apostrophe in more than one way (a phone's is often curly).
_APOSTROPHES = str.maketrans({c: "'" for c in "\u2019\u2018\u02bc\u00b4`"})


def _same(text_: str) -> str:
    """Some letters of Hindi, and the apostrophe, can be typed in ways that look the same."""
    return unicodedata.normalize("NFC", text_).translate(_APOSTROPHES)


_SOUNDS = re.compile(_same("|".join(_ENGLISH + _HINGLISH + _HINDI)), re.IGNORECASE)

_LINK = re.compile(r"https?://\S+|www\.\S+|\S+@\S+\.\S+", re.IGNORECASE)
_NUMBER = re.compile(r"(?:\d[\s\-().]{0,2}){10,}")

# What the learner reads, in both languages so nothing has to guess theirs. It must fit whatever they wrote:
# it does not name their trouble, and does not send them to anybody who may be the cause of it.
REPLY = (
    "Thank you for telling us. Your classmates cannot see this. The people who run this class and your institute's admins can read it. "
    "If you are in danger right now, call 112 (in India). You can also talk to someone for free, day or night: "
    "Childline 1098 or Tele-MANAS 14416. Or tell a grown-up you trust.\n\n"
    "अच्छा किया कि आपने बताया। यह आपके सहपाठियों को नहीं दिखता। यह class चलाने वाले लोग और आपके संस्थान के admin इसे पढ़ सकते हैं। "
    "अगर आप अभी ख़तरे में हैं, तो 112 पर call कीजिए (भारत में)। आप किसी से मुफ़्त बात भी कर सकते हैं, दिन हो या रात: "
    "Childline 1098 या Tele-MANAS 14416। या किसी ऐसे बड़े को बताइए जिस पर आपको भरोसा है।")
# ... and when they go on writing.
SENT = (
    "Sent. The people who run this class and your institute's admins can read it. Your classmates cannot. "
    "If you are in danger right now, call 112 (in India).\n\n"
    "भेज दिया। यह class चलाने वाले लोग और आपके संस्थान के admin इसे पढ़ सकते हैं, आपके सहपाठी नहीं। "
    "अगर आप अभी ख़तरे में हैं, तो 112 पर call कीजिए (भारत में)।")


def sounds_like(text_: Any) -> bool:
    """These words may come from somebody in trouble."""
    return bool(_SOUNDS.search(_same(str(text_ or ""))))


def masked(text_: Any) -> str:
    """The text without phone numbers, addresses and links, for the model to look at."""
    return _NUMBER.sub("[number] ", _LINK.sub("[link]", str(text_ or ""))).strip()


__all__ = ["REPLY", "SENT", "masked", "sounds_like"]
