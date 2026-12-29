import assert from "node:assert/strict";
import { test } from "node:test";
import { badge, follow, newsFrom, passFrom, silence, wording, type News } from "./plan.ts";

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

test("only the page's own messages are read, and odd counts do no harm", () => {
  assert.deepEqual(newsFrom({ from: "vacademy-ai-class", stage: "in", wanted: true, waiting: 2.7 }), { stage: "in", wanted: true, waiting: 2 });
  assert.deepEqual(newsFrom({ from: "vacademy-ai-class", stage: "in", wanted: "yes", waiting: -3 }), { stage: "in", wanted: false, waiting: 0 });
  assert.equal(newsFrom({ from: "vacademy-ai-class", stage: "in", waiting: Number.NaN })?.waiting, 0);
  for (const other of [null, "in", { stage: "in" }, { from: "x", stage: "in" }, { from: "vacademy-ai-class", stage: "party" }]) assert.equal(newsFrom(other), null);
});

const news = (over: Partial<News> = {}): News => ({ stage: "in", wanted: false, waiting: 0, ...over });
const about = (over = {}) => ({ visible: false, phone: false, begun: true, ...over });

test("there is a place for the page only once it has something to show", () => {
  assert.equal(follow(null, news({ stage: "loading" }), about()).place, false);
  assert.equal(follow(null, news({ stage: "off" }), about()).place, false);
  for (const stage of ["waiting", "in", "over"] as const) assert.equal(follow(null, news({ stage }), about()).place, true);
});

test("the panel opens as the class begins, once, and not over a phone's screen", () => {
  assert.equal(follow(news({ stage: "waiting" }), news(), about({ begun: false })).open, true);
  assert.equal(follow(news(), news(), about()).open, false);
  assert.equal(follow(news({ stage: "waiting" }), news(), about({ begun: false, phone: true })).open, false);
  assert.equal(follow(null, news({ stage: "waiting" }), about({ begun: false })).open, false);
});

test("a question brings it into view on a phone too, once: closing it is respected", () => {
  assert.equal(follow(news(), news({ wanted: true }), about({ phone: true })).open, true);
  assert.equal(follow(news({ wanted: true }), news({ wanted: true, waiting: 1 }), about()).open, false);
  assert.equal(follow(news(), news({ wanted: true }), about({ visible: true })).open, false);
  assert.equal(follow(news(), news({ stage: "off", wanted: true }), about()).open, false);
});

test("a count is shown only while the panel is out of view", () => {
  assert.equal(follow(news(), news({ waiting: 3 }), about()).badge, "3");
  assert.equal(follow(news(), news({ waiting: 3 }), about({ visible: true })).badge, null);
  assert.deepEqual([badge(0), badge(99), badge(100)], [null, "99", "99+"]);
});

test("a page that does not start is tried again, later each time", () => {
  assert.deepEqual([0, 1, 2, 3, 9].map(silence), [30_000, 60_000, 120_000, 240_000, 240_000]);
});

test("the panel is named in the meeting's language, else in English", () => {
  assert.equal(wording("hi-IN").name, "AI शिक्षक");
  assert.equal(wording("pt_BR").name, "AI teacher");
  assert.equal(wording(undefined).name, "AI teacher");
});
