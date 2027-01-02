import { describe, expect, it } from "vitest";

import recording from "./__fixtures__/class-events.json";
import type { ClassOutgoing } from "./protocol";
import { encodeClassMessage, Outbox, readClassMessage, type Ask } from "./wire";

const people = { type: "people", t: 1, seq: 4, count: 3 };
const read = (over: Partial<Parameters<typeof readClassMessage>[0]> = {}) =>
  readClassMessage({ from: "teacher", topic: "class", data: JSON.stringify(people), ...over });

describe("readClassMessage", () => {
  it("takes what the teacher sends, as bytes or as text, on either topic", () => {
    expect(read()).toEqual(people);
    expect(read({ data: new TextEncoder().encode(JSON.stringify(people)) })).toEqual(people);
    expect(read({ topic: "class.big" })).toEqual(people);
    const looks = [{ type: "look", t: 1, id: "L", on: false }, { type: "looking", t: 1, id: null, identity: null }, { type: "watched", t: 1, seq: 5, to: [] }];
    const written = [
      { type: "my_doubt", t: 1, id: "d1", text: "Why?", state: "reading", ref: "1" }, { type: "doubt_refused", t: 1, reason: "short", ref: "1" },
      { type: "answers", t: 1, mode: "auto", able: true, n: 0, drafts: 0, unheard: false, items: [], chat: 0 },
    ];
    for (const event of [...looks, ...written]) expect(read({ data: JSON.stringify(event) })).toEqual(event);
    for (const seat of Object.values(recording.seats)) {
      for (const [, event] of seat.events) expect(read({ data: JSON.stringify(event) })).toEqual(event);
    }
  });

  it.each([
    ["another learner", { from: "u_1234" }], ["the face", { from: "spatius-avatar-agent" }], ["nobody known", { from: undefined }],
    ["another topic", { topic: "chat" }], ["no topic", { topic: undefined }], ["not JSON", { data: "{people" }],
    ["a list", { data: "[1]" }], ["nothing", { data: "null" }], ["a number", { data: "7" }], ["no type", { data: "{}" }],
    ["an unknown type", { data: '{"type":"confetti","t":1,"seq":5}' }], ["a borrowed name", { data: '{"type":"toString","seq":5}' }],
    ["an event for everyone with no number", { data: '{"type":"people","t":1,"count":3}' }],
    ["a classmate who asks for photos", { from: "u_1234", data: '{"type":"watched","t":1,"seq":5,"to":["u_1234"]}' }],
  ])("drops a message from/with %s", (_name, over) => {
    expect(read(over)).toBeNull();
  });
});

describe("Outbox", () => {
  const answer: Extract<ClassOutgoing, { type: "answer" }> = { type: "answer", round_id: "q1", choice: 0 };
  const types = (out: ClassOutgoing[]) => out.map((m) => m.type);
  /** Run the outbox every 100 ms and note when each message goes. */
  const runFor = (box: Outbox, from: number, ms: number) => {
    const log: [number, string][] = [];
    for (let now = from; now < from + ms; now += 100) for (const m of box.due(now)) log.push([now, m.type]);
    return log;
  };

  it("sends an answer at once and again every 1.2 s until it is confirmed", () => {
    const box = new Outbox();
    box.setAnswer(answer);
    expect(runFor(box, 0, 3_000)).toEqual([[0, "answer"], [1200, "answer"], [2400, "answer"]]);
    box.setAnswer(null);
    expect(box.due(5_000)).toEqual([]);
  });

  it("sends a question at once and again every 2.5 s for as long as it is named, whatever becomes of the others", () => {
    const box = new Outbox();
    const ask = (ref: string): Ask => ({ type: "doubt", text: "Why?", reply: true, ref });
    const refs = (now: number) => box.due(now).map((m) => (m as Ask).ref);
    box.setAsks([ask("k1")]);
    expect(runFor(box, 0, 5_100)).toEqual([[0, "doubt"], [2500, "doubt"], [5000, "doubt"]]);
    // Named anew each time it is looked at: it is the same one by its name, and keeps its time.
    box.setAsks([ask("k1"), ask("k2")]);
    expect(refs(5_100)).toEqual(["k2"]);
    box.giveBack(ask("k2")); // it goes again anyway: not twice
    expect(refs(7_500)).toEqual(["k1"]);
    box.setAsks([ask("k2")]);
    expect(refs(12_000)).toEqual(["k2"]);
    box.setAsks([]);
    expect(refs(20_000)).toEqual([]);
    // It leaves room for the answers.
    for (let i = 0; i < 8; i++) box.add({ type: "upvote", doubt_id: `d${i}` });
    expect(box.due(30_000)).toHaveLength(8);
    box.setAsks([ask("k3")]);
    expect(refs(30_100)).toEqual([]);
    expect(refs(36_000)).toEqual(["k3"]);
    box.clear();
    expect(refs(50_000)).toEqual([]);
  });

  it("says hello at most once a second, and at once on a new connection", () => {
    const box = new Outbox();
    box.wantHello = true;
    expect(runFor(box, 0, 2_500)).toEqual([[0, "hello"], [1000, "hello"], [2000, "hello"]]);
    box.connected();
    expect(types(box.due(2_500))).toEqual(["hello"]);
    box.wantHello = false;
    expect(box.due(9_000)).toEqual([]);
  });

  it("never sends more than 12 messages in any 5 seconds, and drops reactions first", () => {
    const box = new Outbox();
    box.wantHello = true;
    box.setAnswer(answer);
    const log: [number, string][] = [];
    for (let now = 0; now < 20_000; now += 100) {
      box.add({ type: "reaction", emoji: "👍" });
      if (now % 500 === 0) box.add({ type: "upvote", doubt_id: `d${now}` });
      for (const m of box.due(now)) log.push([now, m.type]);
    }
    for (const [from] of log) expect(log.filter(([t]) => t >= from && t < from + 5_000).length).toBeLessThanOrEqual(12);
    const count = (type: string) => log.filter(([, t]) => t === type).length;
    expect(count("answer")).toBeGreaterThanOrEqual(15);
    expect(count("hello")).toBeGreaterThanOrEqual(15);
    expect(count("reaction")).toBeLessThan(15);
  });

  it("keeps the order of the rest and takes back what could not be sent", () => {
    const box = new Outbox();
    for (let i = 0; i < 10; i++) box.add({ type: "upvote", doubt_id: `d${i}` });
    const first = box.due(0);
    expect(first).toHaveLength(8);
    box.giveBack(first[7]!);
    expect(box.due(6_000).map((m) => (m as { doubt_id: string }).doubt_id)).toEqual(["d7", "d8", "d9"]);
  });

  it("encodes a message as plain JSON", () => {
    expect(JSON.parse(new TextDecoder().decode(encodeClassMessage(answer)))).toEqual(answer);
  });
});
