import assert from "node:assert/strict";
import { test } from "node:test";
import { badge, follow, newsFrom, NOTHING_YET, passFrom, silence, wording, type Mode, type News, type Story } from "./plan.ts";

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
  assert.deepEqual(said({ aside: true, wanted: "question r1", waiting: 2.7 }), { stage: "in", aside: true, wanted: "question r1", waiting: 2 });
  assert.deepEqual(said({ aside: "yes", wanted: true, waiting: -3 }), { stage: "in", aside: false, wanted: null, waiting: 0 });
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
    hear(over: Partial<News> = {}) {
      const does = follow(story, { stage: "in", aside: false, wanted: null, waiting: 0, ...over }, { mode, visible: it.visible, phone });
      if (does.story.where !== story.where) it.visible = does.story.where === "main"; // BBB shows what comes over its main part
      story = does.story;
      if (does.open) it.visible = true;
      return [story.where, does.open] as const;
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

test("a count is short", () => {
  assert.deepEqual([badge(0), badge(3), badge(99), badge(100)], [null, "3", "99", "99+"]);
});

test("a page that does not start is tried again, later each time", () => {
  assert.deepEqual([0, 1, 2, 3, 9].map(silence), [30_000, 60_000, 120_000, 240_000, 240_000]);
});

test("the panel is named in the meeting's language, else in English", () => {
  assert.equal(wording("hi-IN").name, "AI शिक्षक");
  assert.equal(wording("pt_BR").name, "AI teacher");
  assert.equal(wording(undefined).name, "AI teacher");
});
