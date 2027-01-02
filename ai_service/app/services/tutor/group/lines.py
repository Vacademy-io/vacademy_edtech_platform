"""The class teacher's fixed spoken lines. Pure: no I/O.

A class of 200 hears the same sentence, so these are plain templates: no
model call, and the voice for each can be prepared once and reused in every
class. Languages without a table fall back to English.
"""
from __future__ import annotations

from typing import Any, Dict

_EN: Dict[str, str] = {
    "everyone": "everyone",
    # A learner in a class that does not show their names.
    "learner_n": "Learner {n}",
    "welcome": "Welcome, everyone. I'm {teacher}. Today we are learning {title}. Keep your fingers ready: I will ask quick questions as we go, and the fastest right answers score the most.",
    "welcome_no_title": "Welcome, everyone. I'm {teacher}. Keep your fingers ready: I will ask quick questions as we go, and the fastest right answers score the most.",
    "quiz_intro": "Quick question. You have {seconds} seconds.",
    "quiz_intro_open": "Your turn. Type your answer or say it. You have {seconds} seconds.",
    "poll_intro": "Before I show you, take a guess. You have {seconds} seconds.",
    "poll_done": "Good guesses. Let's find out.",
    "reveal_high": "Well done. {percent} percent of you got it. The answer is {answer}.",
    "reveal_mid": "{percent} percent of you got it. The answer is {answer}.",
    "reveal_low": "That was a tricky one. Only {percent} percent got it. The answer is {answer}. Let's look at it once more.",
    "reveal_none": "Nobody answered that one. The answer is {answer}.",
    "reveal_open": "Thank you. A good answer is: {answer}",
    "reveal_open_graded": "{percent} percent of you had the idea. A good answer is: {answer}",
    "reveal_poll": "Thank you. Let's see what the answer is.",
    "common_wrong": "Many of you chose {wrong}.",
    "fastest": "{name} was the fastest.",
    "highlight": "{name} put it well: {text}",
    "topic_done": "That completes this part.",
    "leader": "{name} is in the lead.",
    "doubts_intro": "Let's take your questions.",
    "doubt_asks": "{name} asks: {text}",
    "doubt_noted": "I have noted your questions. Your teacher will come back to you on them.",
    "floor_given": "{name}, go ahead. Ask your question.",
    "floor_timeout": "No problem, {name}. Let's keep going.",
    "resumed": "Sorry for the pause, everyone. Let's carry on.",
    "ask_now": "A quick question for everyone.",
    "say_again": "Let me say that once more.",
    "go_to": "Now let us go to: {title}.",
    "back_to_teacher": "Now, back to your teacher.",
    "answers_in": "Thank you, everyone. Here is how the class answered.",
    "closing": "That is the end of today's class. {name} finished on top. Your own report is on your screen. Well done, everyone.",
    "closing_plain": "That is the end of today's class. Your own report is on your screen. Well done, everyone.",
}

_HI: Dict[str, str] = {
    "everyone": "सब",
    "learner_n": "Learner {n}",
    "welcome": "सबका स्वागत है। मैं {teacher} हूँ। आज हम {title} सीखेंगे। उँगलियाँ तैयार रखिए: बीच-बीच में मैं छोटे सवाल पूछूँगी, और सबसे तेज़ सही जवाब को सबसे ज़्यादा points मिलेंगे।",
    "welcome_no_title": "सबका स्वागत है। मैं {teacher} हूँ। उँगलियाँ तैयार रखिए: बीच-बीच में मैं छोटे सवाल पूछूँगी, और सबसे तेज़ सही जवाब को सबसे ज़्यादा points मिलेंगे।",
    "quiz_intro": "एक छोटा सवाल। आपके पास {seconds} seconds हैं।",
    "quiz_intro_open": "अब आपकी बारी। जवाब type कीजिए या बोलकर बताइए। आपके पास {seconds} seconds हैं।",
    "poll_intro": "दिखाने से पहले एक अंदाज़ा लगाइए। आपके पास {seconds} seconds हैं।",
    "poll_done": "अच्छे अंदाज़े। चलिए देखते हैं।",
    "reveal_high": "बहुत बढ़िया। {percent} percent ने सही जवाब दिया। सही जवाब है {answer}।",
    "reveal_mid": "{percent} percent ने सही जवाब दिया। सही जवाब है {answer}।",
    "reveal_low": "यह थोड़ा मुश्किल था। सिर्फ़ {percent} percent ने सही जवाब दिया। सही जवाब है {answer}। इसे एक बार फिर देखते हैं।",
    "reveal_none": "इसका जवाब किसी ने नहीं दिया। सही जवाब है {answer}।",
    "reveal_open": "धन्यवाद। एक अच्छा जवाब है: {answer}",
    "reveal_open_graded": "{percent} percent का जवाब सही दिशा में था। एक अच्छा जवाब है: {answer}",
    "reveal_poll": "धन्यवाद। चलिए देखते हैं जवाब क्या है।",
    "common_wrong": "आप में से कई लोगों ने {wrong} चुना।",
    "fastest": "{name} सबसे तेज़ थे।",
    "highlight": "{name} ने अच्छे से कहा: {text}",
    "topic_done": "यह हिस्सा पूरा हुआ।",
    "leader": "{name} सबसे आगे हैं।",
    "doubts_intro": "चलिए आपके सवाल लेते हैं।",
    "doubt_asks": "{name} का सवाल है: {text}",
    "doubt_noted": "मैंने आपके सवाल note कर लिए हैं। आपके teacher इन पर आपसे बात करेंगे।",
    "floor_given": "{name}, बोलिए। अपना सवाल पूछिए।",
    "floor_timeout": "कोई बात नहीं, {name}। आगे बढ़ते हैं।",
    "resumed": "रुकावट के लिए माफ़ कीजिए। चलिए आगे बढ़ते हैं।",
    "ask_now": "सबके लिए एक छोटा सा सवाल।",
    "say_again": "मैं इसे एक बार फिर समझाती हूँ।",
    "go_to": "अब हम इस topic पर चलते हैं: {title}।",
    "back_to_teacher": "अब आपके teacher आगे बढ़ाएँगे।",
    "answers_in": "धन्यवाद। देखिए, कक्षा ने क्या जवाब दिए।",
    "closing": "आज की class यहीं पूरी होती है। {name} सबसे ऊपर रहे। आपकी अपनी report आपकी screen पर है। सबने बहुत अच्छा किया।",
    "closing_plain": "आज की class यहीं पूरी होती है। आपकी अपनी report आपकी screen पर है। सबने बहुत अच्छा किया।",
}

_TABLES: Dict[str, Dict[str, str]] = {"en": _EN, "hi": _HI}

# Percent of the room that got a question right: at or above HIGH the
# teacher praises, below LOW she says it was tricky.
HIGH_BAND = 75
LOW_BAND = 40


def say(key: str, lang: str, **kw: Any) -> str:
    table = _TABLES.get((lang or "en").split("-")[0].lower(), _EN)
    template = table.get(key) or _EN[key]
    try:
        return template.format(**kw)
    except (KeyError, IndexError):
        return _EN[key].format(**kw)


def reveal_key(percent: int, answered: int) -> str:
    if answered == 0:
        return "reveal_none"
    if percent >= HIGH_BAND:
        return "reveal_high"
    if percent < LOW_BAND:
        return "reveal_low"
    return "reveal_mid"
