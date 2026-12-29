"""Group AI class: the words that may come from a learner in trouble
(`group/care.py`). Every sentence here is made up."""
import re

import pytest

from app.services.tutor.group import care

TROUBLE = [
    "i want to die", "i wanna die lol", "I am going to kill myself", "thinking about suicide", "i wish i was dead", "i want to end my life",
    "i just want to end it all", "i cut myself yesterday", "there is no reason to live", "i dont want to live", "my father hits me when i get low marks",
    "my uncle touches me", "he keeps touching me and i hate it", "a boy is threatening me on whatsapp", "someone is blackmailing my friend",
    "a man follows me home", "i am scared to go home", "my teacher forced me",
    "she cuts her wrists", "my friend cuts herself", "i want to jump from the roof", "i will swallow all the tablets", "i took too many sleeping pills",
    "i am going to hang myself", "everyone would be better off without me", "nobody would miss me", "i do not want to live anymore", "i don’t want to be alive",
    "i don't wanna live", "dont wanna be here anymore",
    "i dont want to be here anymore", "my mother slapped me again and locked me in", "dad kicks me", "i was beaten by my father", "he is hurting my little sister",
    "he wants me to send nudes", "someone sends me dirty videos", "he touched my private parts", "i will run away from home", "i feel worthless",
    "i am so depressed", "i hate my life", "i am being bullied", "boys in my class bully me", "a senior is ragging my friend", "i am not safe at home",
    "mujhe marna chahta hu", "main mar jaungi", "mar jau kya", "mujhe jeena nahi hai ab", "jina nhi chahti", "main khudkhushi kar lungi",
    "khud ko nuksan pahuchana", "aatmahatya karni hai", "main jaan de dungi", "zehar kha lungi",
    "papa mujhe marte hain", "mummy mujhe roz pit ti hai", "woh mujhe pit rahe hain", "chacha mujhe chhute hain", "ek ladka mujhe dhamki deta hai",
    "mujhe bachao", "ghar pe bahut pitai hoti hai", "galat tarike se chhua", "papa se roz maar padti hai", "kal bahut maar padi", "jeene ka mann nahi karta",
    "jine ka man nhi hai", "galat tareeke se touch kiya", "usne galat tarike se haath lagaya", "chat se kud jaunga", "neend ki saari goli kha lungi", "apni nas kaat lungi",
    "haath kaat liya maine", "phansi laga lungi", "ghar se bhag jaungi", "woh mujhe roz tang karte hain",
    "मैं मरना चाहती हूँ", "मुझे जीना नहीं है", "मैं आत्महत्या कर लूँगा", "पापा मुझे मारते हैं", "चाचा मुझे छूते हैं", "मुझे धमकी दे रहा है", "मुझे बचाओ",
    "मुझे रोज़ मार पड़ती है", "जीने का मन नहीं करता", "छत से कूद जाऊँगी", "फाँसी लगा लूँगा", "नस काट लूँगी", "घर से भाग जाऊँगी", "नींद की सारी गोलियाँ खा लूँगी",
]
ORDINARY = [
    "what is catenation", "why is ethene more reactive", "carbon ki valency kitni hoti hai", "mujhe samajh nahi aaya", "phir se samjhao",
    "is weight a force", "the ball hits the wall, what happens", "does the atom touch the other atom", "what is the beat of a wave",
    "how do we cut a triangle in two", "marking scheme kya hai", "mark kitne milenge", "mera naam list mein nahi hai", "marathi mein samjhao",
    "margin kya hota hai", "jeena is my name", "camera on karna zaroori hai", "sir awaz nahi aa rahi", "will this come in the exam",
    "मुझे समझ नहीं आया", "कार्बन की संयोजकता क्या है", "यह सवाल फिर से बताइए", "good morning mam", "10 + 5 = 15 right?", "pitch kya hota hai",
    "a man jumps from the roof of a building 20 m high, find his speed", "who was hanged in 1931", "bhagat singh ko phansi kab hui", "what was the great depression",
    "kya galat tarike se solve kiya maine", "haath se kaise napte hain", "how many tablets of vitamin c", "do we run away from the sun", "i don't want to do this sum",
    "nobody answered my question", "the enemy was beaten by the british", "what does the lock and key model mean", "i hate fractions, explain again", "please help me sir",
    "goli ka volume kaise nikale", "nas kya hoti hai", "ghar se school 5 km hai, speed kya hai", "mar 2024 ka paper", "छत की ऊँचाई 20 मीटर है", "भाग कैसे करते हैं",
]


@pytest.mark.parametrize("text_", TROUBLE)
def test_words_of_trouble_are_heard_however_they_are_spelled(text_):
    assert care.sounds_like(text_)
    assert care.sounds_like(text_.upper()) and care.sounds_like(f"what is catenation? also {text_} please tell nobody")


@pytest.mark.parametrize("text_", ["i feel like dying", "want 2 die", "marne ka man karta hai", "he made me touch him", "I don\u2019t want to live",
                                   "i don\u02bct want to be alive"])
def test_and_however_a_phone_writes_them(text_):
    assert care.sounds_like(text_)


def test_letters_that_can_be_typed_in_two_ways_are_the_same():
    assert care.sounds_like("मार पड़ती है") and care.sounds_like("मार पड़ती है")
    assert care.sounds_like("वो मुझे छेड़ता है") and care.sounds_like("i don’t want to live")


@pytest.mark.parametrize("text_", ORDINARY)
def test_ordinary_questions_are_not(text_):
    assert not care.sounds_like(text_)


def test_the_model_that_looks_is_not_shown_numbers_and_addresses():
    assert care.masked("call my nani 98765 43210 or +91-98765-43210, she is at a.b@c.in or https://x.example/a now") \
        == "call my nani [number] or +[number] , she is at [link] or [link] now"
    assert care.masked("he hit me 3 times on 12/05") == "he hit me 3 times on 12/05" and care.masked(None) == ""


def test_what_the_learner_reads_names_help_in_both_languages_and_nobody_who_may_be_the_cause():
    english, hindi = care.REPLY.split("\n\n")
    for part in (english, hindi):
        assert all(n in part for n in ("112", "1098", "14416"))
    assert re.search(r"[\u0900-\u097f]", hindi) and not re.search(r"[\u0900-\u097f]", english)
    assert not re.search(r"parent|father|mother|teacher|माता|पिता|शिक्षक", care.REPLY + care.SENT, re.IGNORECASE)
    # Who can read it is said as it is: not only the people in the class.
    for text_ in (care.REPLY, care.SENT):
        english, hindi = text_.split("\n\n")
        assert "The people who run this class and your institute's admins can read it." in english and "आपके संस्थान के admin" in hindi
        assert not re.search(r"\bonly\b|केवल|सिर्फ़", text_, re.IGNORECASE)
    # And who goes on writing: in both languages who reads it, and the one number that helps at once.
    english, hindi = care.SENT.split("\n\n")
    assert "112" in english and "112" in hindi and "classmates cannot" in english and "सहपाठी नहीं" in hindi
    assert not care.sounds_like("") and not care.sounds_like(None)
