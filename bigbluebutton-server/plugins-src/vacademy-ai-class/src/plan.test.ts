import assert from "node:assert/strict";
import { test } from "node:test";
import { badge, closes, fit, folds, follow, leftOnTop, lowers, newsFrom, NOTHING_YET, passFrom, roomy, silence, taken, theirs, wording, type Mode, type News, type Story } from "./plan.ts";

const rows = (over: Record<string, string> = {}) =>
  Object.entries({
    vacademy_ai_class: "a.b+c", vacademy_ai_class_mode: "teacher", vacademy_ai_class_url: "https://learner.example/ai-class-meet?c=s1", ...over,
  }).map(([parameter, value]) => ({ parameter, value }));

test("a full set of join parameters opens the page, with the ticket behind the #", () => {
  assert.deepEqual(passFrom(rows()), {
    src: "https://learner.example/ai-class-meet?c=s1#t=a.b%2Bc", origin: "https://learner.example", mode: "teacher",
  });
  assert.equal(passFrom(rows({ vacademy_ai_class_mode: "ai" }))?.mode, "ai");
});

test("nobody without a ticket, a known mode and a safe address gets the page", () => {
  for (const none of [undefined, null, {}, [], [null]]) assert.equal(passFrom(none), null);
  assert.equal(passFrom(rows({ vacademy_ai_class: "" })), null);
  assert.equal(passFrom(rows({ vacademy_ai_class_mode: "TEACHER" })), null);
  for (const url of ["http://learner.example/x", "javascript:alert(1)", "/ai-class-meet", ""]) {
    assert.equal(passFrom(rows({ vacademy_ai_class_url: url })), null);
  }
});

test("only the page's own messages are read, and odd values do no harm", () => {
  const said = (over: object) => newsFrom({ from: "vacademy-ai-class", stage: "in", ...over });
  assert.deepEqual(said({ aside: true, wanted: "question r1", waiting: 2.7, done: true }), {
    stage: "in", aside: true, staged: false, wanted: "question r1", waiting: 2, done: true,
  });
  assert.deepEqual(said({ staged: true }), { stage: "in", aside: false, staged: true, wanted: null, waiting: 0, done: false });
  assert.deepEqual(said({ aside: "yes", staged: "yes", wanted: true, waiting: -3, done: 1 }), {
    stage: "in", aside: false, staged: false, wanted: null, waiting: 0, done: false,
  });
  assert.equal(said({ wanted: "" })?.wanted, null);
  assert.equal(said({ wanted: "x".repeat(500) })?.wanted?.length, 80);
  assert.equal(said({ waiting: Number.NaN })?.waiting, 0);
  for (const other of [null, "in", { stage: "in" }, { from: "x", stage: "in" }, { from: "vacademy-ai-class", stage: "party" }]) assert.equal(newsFrom(other), null);
});

/** One person's meeting: what each piece of news does to the page there. */
function meeting(mode: Mode, phone = false) {
  let story: Story = NOTHING_YET;
  const it = {
    /** They look at the page. Closing it, or folding the meeting's main part away = false. */
    visible: false,
    /** Somebody shares a screen. */
    shared: false,
    hear(over: Partial<News> = {}) {
      const news = { stage: "in" as const, aside: false, staged: false, wanted: null, waiting: 0, done: false, ...over };
      const does = follow(story, news, { mode, visible: it.visible, phone, shared: it.shared });
      if (does.story.where !== story.where) it.visible = does.story.where === "main"; // BBB shows what comes over its main part
      story = does.story;
      if (does.open) it.visible = true;
      if (does.close) it.visible = false;
      return [story.where, does.open] as const;
    },
    /** The meeting put it over a phone's whole screen, and will take it away again. */
    lent: () => story.lent,
    /** They close it, or go to another panel. */
    leave() {
      it.visible = false;
      story = theirs(story);
    },
  };
  return it;
}

test("there is a place for the page only once it has something to show, and it stays through a reconnect", () => {
  const m = meeting("teacher");
  assert.deepEqual(m.hear({ stage: "loading" }), [null, false]);
  assert.deepEqual(m.hear({ stage: "waiting" }), ["side", false]);
  assert.deepEqual(m.hear({ stage: "loading" }), ["side", false]);
  assert.deepEqual(m.hear({ stage: "over" }), ["side", false]);
  assert.deepEqual(m.hear({ stage: "off", wanted: "question r1" }), [null, false]);
  assert.deepEqual(meeting("ai").hear({ stage: "waiting" }), ["main", false]);
});

test("the panel opens as the class begins, once, and not over a phone's screen", () => {
  const m = meeting("teacher");
  m.hear({ stage: "waiting" });
  assert.deepEqual(m.hear(), ["side", true]);
  m.visible = false; // closed
  assert.deepEqual(m.hear({ waiting: 1 }), ["side", false]);
  assert.deepEqual(meeting("teacher", true).hear(), ["side", false]);
});

test("each thing that needs this person brings it into view once, on a phone too: closing it is respected", () => {
  for (const phone of [false, true]) {
    const m = meeting("teacher", phone);
    m.hear();
    m.visible = false;
    assert.equal(m.hear({ wanted: "question r1" })[1], true);
    m.visible = false;
    assert.equal(m.hear({ wanted: "question r1", waiting: 1 })[1], false);
    // The AI teacher spoke while one question went over into the next: the second is another thing.
    assert.equal(m.hear({ wanted: "teacher" })[1], true);
    m.visible = false;
    assert.equal(m.hear({ wanted: "question r2" })[1], true);
    m.visible = false;
    assert.equal(m.hear({ wanted: "teacher" })[1], false); // she is still at it: they closed that already
    m.hear();
    assert.equal(m.hear({ wanted: "teacher" })[1], true); // called once more
    assert.equal(m.hear({ wanted: "question r3" })[1], false); // in view: nothing to open
  }
});

test("she has the middle while she gives the class, and goes to the side whenever a person has it", () => {
  const m = meeting("ai");
  assert.deepEqual(m.hear({ stage: "waiting" }), ["main", false]);
  assert.deepEqual(m.hear(), ["main", false]); // in view already
  assert.deepEqual(m.hear({ aside: true, wanted: "class" }), ["side", true]); // whoever took over needs the way back
  m.visible = false;
  assert.deepEqual(m.hear({ aside: true, wanted: "class" }), ["side", false]);
  assert.deepEqual(m.hear(), ["main", false]);
  assert.deepEqual(m.hear({ aside: true, wanted: "class" }), ["side", true]); // taken over a second time
  assert.deepEqual(m.hear({ stage: "over", aside: true, wanted: "report" }), ["side", false]);
});

test("a learner keeps a question that is open when the class changes hands", () => {
  const m = meeting("ai");
  m.hear({ wanted: "question r1" });
  assert.deepEqual(m.hear({ aside: true, wanted: "question r1" }), ["side", true]);
  const phone = meeting("ai", true);
  phone.hear();
  assert.deepEqual(phone.hear({ aside: true }), ["side", false]);
  assert.deepEqual(phone.hear({ aside: true, wanted: "question r1" }), ["side", true]);
});

test("a phone's screen, taken for something that needs them, is given back when that is done", () => {
  const m = meeting("teacher", true);
  m.hear();
  assert.equal(m.lent(), false);
  m.hear({ done: true });
  m.hear({ wanted: "question r1" });
  assert.deepEqual([m.visible, m.lent()], [true, true]);
  m.hear({ wanted: null }); // answered: the page says when they have seen how it went
  assert.deepEqual([m.visible, m.lent()], [true, true]);
  m.hear({ wanted: "teacher" }); // something else in the meantime
  assert.deepEqual([m.visible, m.lent()], [true, true]);
  m.hear({ done: true });
  assert.deepEqual([m.visible, m.lent()], [false, false]);
  // The next thing brings it once more, and an old "done" does not take that away.
  assert.equal(m.hear({ wanted: "question r2", done: true })[1], true);
  assert.deepEqual([m.visible, m.lent()], [true, true]);
});

test("a page they opened themselves is never taken away from them", () => {
  const m = meeting("teacher", true);
  m.hear({ wanted: "question r1" });
  m.leave();
  assert.equal(m.lent(), false);
  m.visible = true; // opened again by hand
  m.hear({ wanted: "question r2" });
  m.hear({ done: true });
  assert.deepEqual([m.visible, m.lent()], [true, false]);
  // Beside the whiteboard it is in nobody's way.
  const wide = meeting("teacher");
  wide.visible = false;
  wide.hear({ wanted: "question r1" });
  wide.hear({ done: true });
  assert.deepEqual([wide.visible, wide.lent()], [true, false]);
});

test("a phone gets the whiteboard back also when the class changed hands over an open question", () => {
  const m = meeting("ai", true);
  m.hear({ wanted: "question r1" });
  m.hear({ aside: true, wanted: "question r1" });
  assert.deepEqual([m.visible, m.lent()], [true, true]);
  m.hear({ aside: true, done: true });
  assert.deepEqual([m.visible, m.lent()], [false, false]);
  m.hear({ aside: true, wanted: "question r2" });
  m.hear({ aside: false, done: true }); // she has the class again: the whole of the middle is hers
  assert.deepEqual([m.visible, m.lent()], [true, false]);
});

test("beside the meeting the page is as small as BBB's own text, never too narrow, and it leaves the edges to pull at", () => {
  const place = { left: 254, top: 68, width: 245, height: 686 };
  const laptop = { width: 1366, height: 768, phone: false, handheld: false, panel: { left: 240, top: 34, width: 273, height: 734 } };
  assert.deepEqual(fit(place, "side", laptop), { left: 248, top: 68, width: 257, height: 686, scale: 0.875, closable: false });
  // A tablet's panel is a fifth of its screen: the rest goes over the whiteboard, on whichever side that is.
  const narrow = { left: 178, top: 68, width: 136, height: 1_000 };
  const tablet = { width: 820, height: 1_180, phone: false, handheld: false, panel: { left: 164, top: 34, width: 164, height: 1_146 } };
  assert.deepEqual(fit(narrow, "side", tablet), { left: 172, top: 68, width: 240, height: 1_000, scale: 0.875, closable: false });
  const mirrored = { ...narrow, left: 820 - 178 - 136 };
  assert.equal(fit(mirrored, "side", tablet).left + 240, mirrored.left + mirrored.width + 6);
  // The middle, and a phone's whole screen, are taken as they are.
  assert.deepEqual(fit(place, "main", laptop), { ...place, scale: 1, closable: false });
  assert.deepEqual(fit(place, "side", { ...laptop, width: 412, phone: true, handheld: true }), { ...place, scale: 1, closable: false });
});

test("on a phone held sideways she has the screen beside the side menu while she is open, with a way back of her own", () => {
  // BBB's panel there, as measured: a fifth of the screen, and in some layouts the whiteboard takes half of its height.
  const sliver = { left: 186, top: 68, width: 145, height: 181 };
  const around = { width: 863, height: 360, phone: false, handheld: true, panel: { left: 172, top: 34, width: 173, height: 229 } };
  assert.deepEqual(fit(sliver, "side", around), { left: 172, top: 34, width: 691, height: 326, scale: 1, closable: true });
  // Written from the right, the side menu is there, and stays free as well.
  const mirrored = { ...around, panel: { ...around.panel, left: 863 - 172 - 173 } };
  assert.deepEqual(fit({ ...sliver, left: 863 - 186 - 145 }, "side", mirrored), { left: 0, top: 34, width: 691, height: 326, scale: 1, closable: true });
  // The middle of the meeting is hers as it is.
  assert.deepEqual(fit(sliver, "main", around), { ...sliver, scale: 1, closable: false });
});

test("the page's way back is only its own word for it", () => {
  assert.equal(closes({ from: "vacademy-ai-class", close: true }), true);
  for (const other of [null, "close", { close: true }, { from: "x", close: true }, { from: "vacademy-ai-class", close: "yes" }, { from: "vacademy-ai-class", stage: "in" }]) {
    assert.equal(closes(other), false);
  }
  assert.equal(newsFrom({ from: "vacademy-ai-class", close: true }), null);
});

test("a hand goes down only on the page's own word for it", () => {
  assert.equal(lowers({ from: "vacademy-ai-class", lower: true }), true);
  for (const other of [null, "lower", { lower: true }, { from: "x", lower: true }, { from: "vacademy-ai-class", lower: 1 }, { from: "vacademy-ai-class", close: true }]) {
    assert.equal(lowers(other), false);
  }
  assert.equal(closes({ from: "vacademy-ai-class", lower: true }), false);
  assert.equal(newsFrom({ from: "vacademy-ai-class", lower: true }), null);
});

test("the middle, folded away, is opened for what needs them", () => {
  const m = meeting("ai");
  m.hear();
  m.visible = false;
  assert.deepEqual(m.hear({ waiting: 1 }), ["main", false]);
  assert.deepEqual(m.hear({ wanted: "question r1" }), ["main", true]);
});

test("the page alone cannot have the middle of a class that a person teaches", () => {
  assert.deepEqual(meeting("teacher").hear({ aside: false }), ["side", true]);
});

test("beside a person's class she has the middle while they have called her, and the page comes back to the side after", () => {
  const laptop = meeting("teacher");
  assert.deepEqual(laptop.hear({ aside: true }), ["side", true]); // the class begins: her panel
  laptop.leave(); // a learner closes it and watches the teacher
  // Called: she is over the middle for everyone, in view although they had closed her panel.
  assert.deepEqual(laptop.hear({ staged: true, wanted: "teacher" }), ["main", true]);
  assert.equal(laptop.visible, true);
  // Done: her panel is back at the side, shut as they had it; whoever is wanted there (the teacher) has it opened.
  assert.deepEqual(laptop.hear({ aside: true }), ["side", false]);
  assert.deepEqual(meetingAt("main").hear({ aside: true, wanted: "class" }), ["side", true]);
  // An older page never says the word: it stays at the side whatever else it says.
  assert.deepEqual(meeting("teacher").hear({ aside: false, wanted: "teacher" }), ["side", true]);
});

/** Beside a person's class, with her called and over the middle. */
function meetingAt(where: "main") {
  const it = meeting("teacher");
  it.hear({ aside: true });
  assert.equal(it.hear({ staged: true, wanted: "teacher" })[0], where);
  return it;
}

test("a shared screen would lie over her: while one is shared she stays at the side, where the page is opened for her", () => {
  const laptop = meeting("teacher");
  laptop.hear({ aside: true });
  laptop.leave();
  laptop.shared = true;
  assert.deepEqual(laptop.hear({ staged: true, wanted: "teacher" }), ["side", true]);
  // The screen goes while she is still at it: now she has the middle.
  laptop.shared = false;
  assert.deepEqual(laptop.hear({ staged: true, wanted: "teacher" }), ["main", true]);
  // And one that comes while she is there sends her to the side, in view.
  laptop.shared = true;
  assert.deepEqual(laptop.hear({ staged: true, wanted: "teacher" }), ["side", true]);
  // Whoever runs the class is not wanted for anything while she is at it, and still keeps the page in view: the way to stop her is on it.
  const teacher = meeting("teacher");
  teacher.hear({ aside: true, wanted: "class" });
  assert.equal(teacher.hear({ staged: true })[0], "main");
  assert.equal(teacher.visible, true);
  teacher.shared = true;
  assert.deepEqual(teacher.hear({ staged: true }), ["side", true]);
  // Not when she was done at the same moment: then it is at the side as they had it.
  const closed = meeting("teacher");
  closed.hear({ aside: true });
  closed.leave();
  closed.hear({ staged: true, wanted: "teacher" });
  closed.shared = true;
  assert.deepEqual(closed.hear({ aside: true }), ["side", false]);
  // Her own class is not asked: a shared screen goes over her there, and she is back when it ends.
  const hers = meeting("ai");
  hers.shared = true;
  assert.deepEqual(hers.hear(), ["main", true]);
});

test("a panel that was open as she was called is open again when she is done, and one that was shut stays shut", () => {
  // A learner on a laptop: the way to ask opened as the class began, and they left it open.
  const laptop = meeting("teacher");
  assert.deepEqual(laptop.hear({ aside: true }), ["side", true]);
  assert.deepEqual(laptop.hear({ staged: true, wanted: "teacher" }), ["main", true]);
  assert.deepEqual(laptop.hear({ aside: true }), ["side", true]);
  assert.equal(laptop.visible, true);
  // Each time anew: shut before the next call, it stays shut after it.
  laptop.leave();
  laptop.hear({ staged: true, wanted: "teacher" });
  assert.deepEqual(laptop.hear({ aside: true }), ["side", false]);
  // A screen shared in the middle of a call does not make it theirs: it was opened for her then, and they had it shut.
  laptop.hear({ staged: true, wanted: "teacher" });
  laptop.shared = true;
  assert.deepEqual(laptop.hear({ staged: true, wanted: "teacher" }), ["side", true]);
  laptop.shared = false;
  assert.deepEqual(laptop.hear({ staged: true, wanted: "teacher" }), ["main", true]);
  assert.deepEqual(laptop.hear({ aside: true }), ["side", false]);
  // And one that was open is open again after such a call too.
  const open = meeting("teacher");
  open.hear({ aside: true });
  open.hear({ staged: true, wanted: "teacher" });
  open.shared = true;
  open.hear({ staged: true, wanted: "teacher" });
  open.shared = false;
  open.hear({ staged: true, wanted: "teacher" });
  assert.deepEqual(open.hear({ aside: true }), ["side", true]);
  // Called and done under a shared screen she never left the side: nothing is opened anew, nothing is shut.
  const beside = meeting("teacher");
  beside.hear({ aside: true });
  beside.leave();
  beside.shared = true;
  assert.deepEqual(beside.hear({ staged: true, wanted: "teacher" }), ["side", true]);
  assert.deepEqual(beside.hear({ aside: true }), ["side", false]);
  assert.equal(beside.visible, true);
  // Over a phone's whole screen it does not come back by itself: there the whiteboard does.
  const phone = meeting("teacher", true);
  assert.deepEqual(phone.hear({ aside: true }), ["side", false]);
  phone.visible = true; // they opened it themselves
  assert.equal(phone.hear({ staged: true, wanted: "teacher" })[0], "main");
  assert.deepEqual(phone.hear({ aside: true }), ["side", false]);
  assert.equal(phone.lent(), false);
  // Her own class is as it was: the page comes to the side for a person there, opened once and for what needs them.
  const hers = meeting("ai");
  hers.hear();
  assert.deepEqual(hers.hear({ aside: true }), ["side", true]);
  assert.deepEqual(hers.hear(), ["main", false]);
  assert.deepEqual(hers.hear({ aside: true }), ["side", false]);
});

test("anything but the whiteboard and she herself has the meeting's main part taken", () => {
  const own = "vacademy-ai-class";
  const layer = (currentElement: string, genericContentId?: string) => ({ isOpen: true, currentElement, genericContentId });
  assert.equal(taken([layer("WHITEBOARD")], own), false);
  assert.equal(taken([layer("WHITEBOARD"), layer("GENERIC_CONTENT", own)], own), false);
  for (const other of ["SCREEN_SHARE", "EXTERNAL_VIDEO", "PINNED_SHARED_NOTES"]) {
    assert.equal(taken([layer("WHITEBOARD"), layer(other)], own), true);
    // Under her as much as over her: whichever came last lies over the other.
    assert.equal(taken([layer("WHITEBOARD"), layer(other), layer("GENERIC_CONTENT", own)], own), true);
    assert.equal(taken([layer("WHITEBOARD"), layer("GENERIC_CONTENT", own), layer(other)], own), true);
  }
  assert.equal(taken([layer("WHITEBOARD"), layer("GENERIC_CONTENT", "another-plugin")], own), true);
  // What it cannot read is nothing: she is not kept from the main part by it.
  for (const odd of [undefined, null, {}, "SCREEN_SHARE", [], [null], [undefined], ["SCREEN_SHARE"], [{}], [{ currentElement: "SOMETHING_NEW" }]]) {
    assert.equal(taken(odd, own), false);
  }
});

test("what BBB kept of her on top of its main part after she left is found, and nothing else is taken for it", () => {
  const own = "vacademy-ai-class";
  const layer = (currentElement: string, genericContentId?: string) => ({ isOpen: false, currentElement, genericContentId });
  assert.equal(leftOnTop([layer("WHITEBOARD"), layer("GENERIC_CONTENT", own)], own), true);
  // Under a shared screen she is in nobody's way yet: it is seen when the screen has gone.
  assert.equal(leftOnTop([layer("WHITEBOARD"), layer("GENERIC_CONTENT", own), layer("SCREEN_SHARE")], own), false);
  assert.equal(leftOnTop([layer("WHITEBOARD")], own), false);
  assert.equal(leftOnTop([layer("WHITEBOARD"), layer("GENERIC_CONTENT", "another-plugin")], own), false);
  for (const odd of [undefined, null, {}, [], [null], ["x"]]) assert.equal(leftOnTop(odd, own), false);
});

test("the meeting's main part is a stage for her only where it has room", () => {
  // A laptop with BBB's usual layouts: most of the window.
  assert.equal(roomy({ width: 853, height: 520 }, 1366), true);
  // A phone held upright has all of its width; held sideways little height, and enough for her board.
  assert.equal(roomy({ width: 360, height: 300 }, 360), true);
  assert.equal(roomy({ width: 500, height: 240 }, 740), true);
  // 'Focus on video': a box under the open side panel, as wide as that, or nothing at all.
  assert.equal(roomy({ width: 290, height: 200 }, 1366), false);
  assert.equal(roomy(null, 1366), false);
  // Half of a small window will do; less will not, and a sliver is no stage however wide.
  assert.equal(roomy({ width: 400, height: 400 }, 800), true);
  assert.equal(roomy({ width: 399, height: 400 }, 800), false);
  assert.equal(roomy({ width: 900, height: 80 }, 1366), false);
});

test("a count is short", () => {
  assert.deepEqual([badge(0), badge(3), badge(99), badge(100)], [null, "3", "99", "99+"]);
});

test("a page that does not start is tried again, later each time", () => {
  assert.deepEqual([0, 1, 2, 3, 9].map(silence), [30_000, 60_000, 120_000, 240_000, 240_000]);
});

test("the panel is named in the meeting's language, else in English", () => {
  assert.equal(wording("hi-IN", true, false).name, "AI शिक्षक");
  assert.equal(wording("pt_BR", true, false).name, "AI teacher");
  assert.equal(wording(undefined, true, false).name, "AI teacher");
});

test("for a learner it is a way to ask, as in any class: only staff read there who is behind it", () => {
  assert.deepEqual(wording("en", false, false), { name: "Ask a question", short: "Ask", section: "Class" });
  assert.deepEqual(wording("en", true, false), { name: "AI teacher", short: "AI teacher", section: "Class" });
  for (const locale of ["en", "hi", "ar", "es", "fr", "ru", "kk"]) {
    for (const over of [false, true]) {
      const [learner, staff] = [wording(locale, false, over), wording(locale, true, over)];
      assert.ok(!/AI|IA|ИИ|ЖИ|الاصطناعي/.test(Object.values(learner).join(" ")), locale);
      assert.ok(learner.short.length <= learner.name.length && learner.section === staff.section, locale);
    }
  }
});

test("once the class is over a learner has nothing to ask there: it holds how it went", () => {
  assert.deepEqual(wording("en", false, true), { name: "Class summary", short: "Summary", section: "Class" });
  assert.deepEqual(wording("en", true, true), wording("en", true, false));
  for (const locale of ["en", "hi", "ar", "es", "fr", "ru", "kk"]) {
    const [during, after] = [wording(locale, false, false), wording(locale, false, true)];
    assert.ok(during.name !== after.name && during.short !== after.short, locale);
  }
});

test("the side menu goes with her panel only where it came with it, and from over a phone's screen", () => {
  const goes = (panelOpen: boolean, openedForIt: boolean, phone = false) => folds({ panelOpen, openedForIt, phone });
  assert.equal(goes(true, true), true); // the middle is as wide again as before
  assert.equal(goes(true, false), false); // it was open before: whoever runs the class has the list of people there
  assert.equal(goes(false, true), false); // they closed her panel, or read the chat: the menu is theirs
  assert.equal(goes(false, false), false);
  // Held upright a phone has the menu over everything: whoever opened it, she would be under it.
  assert.equal(goes(true, false, true), true);
  assert.equal(goes(false, true, true), false);
});
