// @vitest-environment jsdom
import i18n from "i18next";
import { renderToStaticMarkup } from "react-dom/server";
import { initReactI18next } from "react-i18next";
import { beforeAll, describe, expect, it } from "vitest";

import { classReducer, initialClassState, type ClassState } from "@/lib/ai-class/class-state";
import {
  NO_ASSIST, NO_SPEAKER_VIEW, NO_TURN, NO_WALL, type AiClassController, type ClassAssist, type ClassOwnTurn, type ClassWall as Wall,
} from "@/lib/ai-class/controller";
import type { ClassEvent, DeskEvent, SnapshotEvent } from "@/lib/ai-class/protocol";
import en from "@/locales/en/aiClass.json";

import { AssistantPanel } from "./AssistantPanel";
import { LeadCard } from "./LeadCard";
import { ClassSummaryCard } from "./ClassSummaryCard";
import { ClassWall } from "./ClassWall";
import { LobbyCard } from "./LobbyCard";
import { NoticeStrips } from "./Notices";
import { sortDevices } from "./use-devices";
import { screenShared, ScreenStage } from "./ScreenStage";
import { SpeakerTile } from "./SpeakerTile";
import type { OwnCamera } from "./use-own-camera";

const snapshot = (over: Partial<SnapshotEvent> = {}): SnapshotEvent => ({
  type: "snapshot", t: 5_000, server_ms: 5_000, seq: 10, phase: "teaching",
  progress: { topic_index: 0, topic_count: 1, topic_title: "Speed", done: 0, total: 2, percent: 0 },
  starts_at_ms: 1_000, class: { id: "c", title: "Speed", teacher_name: "Riya", language: "en" },
  board: { topic_id: "t1", ops: [] }, caption: null, round: null, reveal: null,
  you: { points: 0, streak: 0, rank: 1, of: 1, correct: 0, answered: 0 },
  leaderboard: [], doubts: [], my_doubts: [], people: 12, hand: false, staff: false, paused: false, handover: false, ...over,
});
const desk: DeskEvent = {
  type: "desk", t: 6_000, doubts_open: 2, hands: [{ identity: "u_a", name: "Amit" }], hands_up: 1, people: 12, staff: 1,
  questions_waiting: 1, step: { can_jump: true },
  doubts: [
    { id: "d1", text: "Why does it fall?", by: "Bela", votes: 2, state: "held", spoken: false },
    { id: "d2", text: "What is g?", by: "Chetan", votes: 0, state: "shown", spoken: true },
  ],
};
const RAVI = { identity: "u_ravi", name: "Ravi", camera: true };
const state = (over: Partial<SnapshotEvent>, ...events: object[]): ClassState =>
  events.reduce<ClassState>(
    (s, event) => classReducer(s, { type: "event", event: event as ClassEvent, at: 6_000 }),
    classReducer(initialClassState(), { type: "event", event: snapshot(over), at: 5_000 }),
  );
const controller = (s: ClassState, assist: Partial<ClassAssist> = {}, video = false) =>
  ({
    stage: "in", state: s, details: null, serverNow: () => 6_000, unblockSound: async () => undefined,
    assist: { ...NO_ASSIST, ...assist }, speakerView: { ...NO_SPEAKER_VIEW, video }, ownTurn: NO_TURN,
  }) as unknown as AiClassController;
const staff = { staff: true, assistant: true };
const camera = (over: Partial<OwnCamera> = {}): OwnCamera =>
  ({ supported: true, on: false, failed: false, stream: null, turnOn: () => undefined, turnOff: () => undefined, ...over }) as OwnCamera;

describe("what staff who run a class are shown", () => {
  beforeAll(async () => {
    await i18n.use(initReactI18next).init({ lng: "en", resources: { en: { aiClass: en } }, interpolation: { escapeValue: false } });
  });

  it("lists who came, who left and who has answered the open question", () => {
    const person = { hand: false, answered: 0, correct: 0, points: 0, now: false, here: true };
    const roster = {
      type: "roster", t: 6_000, here: 2, left: 1,
      people: [
        { ...person, identity: "u_a", name: "Amit Shah", hand: true, answered: 3, correct: 2, points: 1499, now: true },
        { ...person, identity: "u_b", name: "Bela Rao" },
        { ...person, identity: "u_c", name: "Chetan Das", here: false },
      ],
    };
    const html = renderToStaticMarkup(<AssistantPanel controller={controller(state(staff, desk, roster))} camera={camera()} />);
    for (const text of ["Amit Shah", "Bela Rao", "Chetan Das", "Here now: 2 · Left: 1", "1 of 2 have answered this question",
      "2 of 3 right · 1,499 points", "No answers yet", "Hand raised"]) expect(html).toContain(text);
    // A learner's device keeps no such list, whatever it is sent; an older server sends none.
    expect(state({}, roster).roster).toBeNull();
    expect(renderToStaticMarkup(<AssistantPanel controller={controller(state(staff, desk))} camera={camera()} />)).not.toContain("Here now");
  });

  describe("the learners' photos", () => {
    const person = { hand: false, answered: 0, correct: 0, points: 0, now: null, here: true, camera: true, act: "active" };
    const people = [
      { ...person, identity: "u_c", name: "Chetan Das", act: "away", why: "screen", since: 6_000 - 130_000 },
      { ...person, identity: "u_a", name: "Amit Shah", hand: true },
      { ...person, identity: "u_b", name: "Bela Rao", act: "quiet", why: "missed", n: 3, camera: false },
      { ...person, identity: "u_d", name: "Divya Nair", here: false },
      { ...person, identity: "u_e", name: "Esha Jain", camera: false, asks_in: true },
    ];
    const roster = { type: "roster", t: 6_000, here: 4, left: 1, people };
    const wall = (over: Partial<Wall>, s = state(staff, desk, roster), assist: Partial<ClassAssist> = {}) =>
      renderToStaticMarkup(<ClassWall controller={controller(s, { ...assist, wall: { ...NO_WALL, available: true, open: true, ...over } })} />);

    it("shows who is in the class in the order of their names, and who needs an eye and why", () => {
      const html = wall({ photo: (identity) => (identity === "u_a" ? { url: "blob:amit", at: 1 } : null) });
      expect(html).toContain('src="blob:amit"');
      const at = ["Amit Shah", "Bela Rao", "Chetan Das"].map((name) => html.indexOf(name));
      expect(at).toEqual([...at].sort((a, b) => a - b));
      expect(at[0]).toBeGreaterThan(0);
      for (const text of ["Away 2 min", en.active.screen, "Quiet", "Missed 3 questions in a row", "Hand raised"]) expect(html).toContain(text);
      // Not somebody who has left, nor somebody who is still to be let in.
      expect(html).not.toContain("Divya");
      expect(html).not.toContain("Esha");
      expect(wall({}, state(staff, desk))).toContain(en.assist.roster.empty);
    });

    it("shows the learner who was opened, with the way to let them speak and to stop", () => {
      const look = { identity: "u_a", name: "Amit Shah", on: false };
      expect(wall({ look })).toContain("Opening Amit Shah&#x27;s camera");
      const live = wall({ look: { ...look, on: true } }, undefined, { floor: "mine" });
      expect(live).toContain(en.wall.look.told.replace("{{name}}", "Amit Shah"));
      expect(live).toContain("Let Amit Shah speak to the class");
      expect(live).toContain(en.wall.look.close);
      expect(wall({ problem: { name: "Bela", reason: "camera_off" } })).toContain("Bela&#x27;s camera is off.");
      expect(wall({ problem: { name: "Bela", reason: "something new" } })).toContain("The video of Bela was lost");
    });

    it("is offered in the panel where the class asks for cameras, beside the same words in the list of people", () => {
      const panel = (available: boolean) =>
        renderToStaticMarkup(<AssistantPanel controller={controller(state(staff, desk, roster), { wall: { ...NO_WALL, available } })} camera={camera()} />);
      expect(panel(true)).toContain(en.wall.open);
      expect(panel(false)).not.toContain(en.wall.open);
      expect(panel(false)).toContain("Away 2 min");
    });

    it("tells the learner on their own screen, while they are seen", () => {
      const strip = (seen: boolean) =>
        renderToStaticMarkup(<NoticeStrips controller={{ ...controller(state({})), connection: "connected", seen } as AiClassController} />);
      expect(strip(true)).toContain(en.camera.seen);
      expect(strip(false)).not.toContain(en.camera.seen);
    });
  });

  it("puts whoever asks to come in without a camera first, with the way to let them in", () => {
    const person = { hand: false, answered: 0, correct: 0, points: 0, now: null, here: true };
    const roster = (over: object) => ({
      type: "roster", t: 6_000, here: 1, left: 0, people: [{ ...person, identity: "u_b", name: "Bela Rao", ...over }],
    });
    const html = (over: object) =>
      renderToStaticMarkup(<AssistantPanel controller={controller(state(staff, desk, roster(over)))} camera={camera()} />);
    const asks = html({ camera: false, asks_in: true });
    expect(asks).toContain("Let Bela Rao in without a camera");
    expect(asks.indexOf("Bela Rao")).toBeLessThan(asks.indexOf("Go live with my voice"));
    const off = html({ camera: false, asks_in: false });
    expect(off).toContain("Camera is off");
    expect(off).not.toContain("Let Bela Rao in");
    expect(html({ camera: true, asks_in: false })).not.toContain("Camera is off");
  });

  it("shows what is suggested to them, and what each would give the class", () => {
    const items = {
      type: "suggestions", t: 6_000,
      items: [
        { id: "s1", kind: "quiz", prompt: "What is a push?", options: ["A colour", "A force"], correct: 1 },
        { id: "s2", kind: "say", title: "A door", say: "You push it, and it moves.", board: ["push = force"] },
        { id: "s3", kind: "step", title: "Force: Pull", topic: 0, step: 1 },
        { id: "s4", kind: "film", title: "Not known here" },
      ],
    };
    const suggest = { available: true, on: true, problem: null };
    const show = (s: ClassState, assist: Partial<ClassAssist>) =>
      renderToStaticMarkup(<AssistantPanel controller={controller(s, assist)} camera={camera()} />);
    const html = show(state({ ...staff, led: true }, desk, items), { suggest, floor: "mine" });
    for (const text of ["Suggestions for you", "Listening to you", "What is a push?", "Right answer", "Ask the class", "You push it, and it moves.", "On the board", "push = force",
      "Have the AI teacher explain it", "Force: Pull", "Ready in this lesson"]) expect(html).toContain(text);
    expect(html).not.toContain("Not known here");
    expect(show(state(staff, desk), { suggest: { ...suggest, on: false } })).toContain("we do not keep the recording");
    expect(show(state(staff, desk), {})).not.toContain("Suggestions for you"); // a device that cannot listen
    expect(state({}, items).suggestions).toEqual([]); // a learner is shown none
  });

  it("offers to start a class that waits for them", () => {
    const html = renderToStaticMarkup(<AssistantPanel controller={controller(state({ ...staff, phase: "lobby", waiting: true }))} camera={camera()} />);
    expect(html).toContain("Start the class");
    expect(html).toContain("Learners are waiting for you to start.");
    expect(html).toContain("Take over from the AI teacher");
    expect(html).toContain("Go live with my voice");
    expect(html).toContain("End class for everyone");
    // The lesson cannot be steered before it has begun.
    expect(html).not.toContain("Skip this part");
  });

  it("shows the lesson's controls, learners' questions with who asked, and raised hands", () => {
    const html = renderToStaticMarkup(<AssistantPanel controller={controller(state(staff, desk))} camera={camera()} />);
    for (const text of [
      "12 learners are here", "Pause", "Ask a question", "Skip this part", "Say it again", "1 question of yours is waiting for a pause.",
      "Learners' questions (2)", "Why does it fall?", "Bela asked", "2 votes", "Kept back for you. The AI teacher will not answer it.",
      "What is g?", "Raised hands (1)", "Amit",
    ]) {
      expect(html).toContain(text.replace(/'/g, "&#x27;"));
    }
    expect(html).not.toContain("Start the class");
    expect(html).not.toContain("Skip and say it again work");
  });

  it("says so while this person is live, with the way back", () => {
    const live = controller(state(staff, desk, { type: "control", t: 1, seq: 11, paused: false, ending: false, speaker: { ...RAVI, identity: "u_me" } }), {
      floor: "mine", publishing: { mic: true, camera: true, screen: false, problem: null },
    });
    const html = renderToStaticMarkup(<AssistantPanel controller={live} camera={camera()} />);
    expect(html).toContain("You are live. Everyone hears and sees you.");
    expect(html).toContain("Hand back to the AI teacher");
    expect(html).toContain("Turn my camera off");
    expect(html).not.toContain("Go live");
    // Their own picture stands in the teacher's place, marked as live.
    expect(renderToStaticMarkup(<SpeakerTile controller={live} label />)).toContain("You are live");
    // Nothing to skip while a person has the room.
    expect(html).toContain("Skip and say it again work while the AI teacher is explaining something.");
  });

  it("lists the topics, with where the AI teacher is and a way to send her to another one", () => {
    const outline = { outline: [{ title: "Force" }, { title: "Examples" }, { title: "" }], topic_index: 1, going_to: null };
    const html = renderToStaticMarkup(<AssistantPanel controller={controller(state(staff, { ...desk, ...outline }))} camera={camera()} />);
    expect(html).toContain("Lesson steps");
    expect(html).toContain("Force");
    expect(html).toContain("Topic 3");
    // Done, teaching now (start it again), and not yet taught (teach it next).
    expect(html.match(/Done/g)).toHaveLength(1);
    expect(html.match(/Teaching now/g)).toHaveLength(1);
    expect(html.match(/Start again/g)).toHaveLength(1);
    expect(html.match(/Teach this next/g)).toHaveLength(2);
    // Once a topic is picked, it says so until she gets there, and nothing is "now".
    const sent = renderToStaticMarkup(
      <AssistantPanel controller={controller(state(staff, { ...desk, ...outline, going_to: 0 }))} camera={camera()} />,
    );
    expect(sent).toContain("Up next");
    expect(sent).not.toContain("Teaching now");
    expect(sent.match(/Teach this next/g)).toHaveLength(2);
    // A server that sends no list: the panel is as it was.
    expect(renderToStaticMarkup(<AssistantPanel controller={controller(state(staff, desk))} camera={camera()} />)).not.toContain("Teach this next");
  });

  const steps = {
    type: "outline", t: 6_000,
    topics: [
      { title: "Force", steps: [{ i: 0, title: "Push and pull", quiz: true, done: true }, { i: 2, title: "Units", quiz: false, done: false }] },
      { title: "Examples", steps: [{ i: 0, title: "Kicking a ball", quiz: true, done: false }] },
    ],
  };
  const panel = (s: ClassState, assist: Partial<ClassAssist> = {}) =>
    renderToStaticMarkup(<AssistantPanel controller={controller(s, assist)} camera={camera()} />);

  it("lists the steps of a topic, with where the class is, and offers to go on from any of them", () => {
    const html = panel(state(staff, { ...desk, at: [0, 2], going_to_step: null }, steps));
    for (const text of ["Push and pull", "Units", "Examples", "Teaching now", "Carry on from Push and pull", "I will lead from here"]) {
      expect(html).toContain(text);
    }
    // The other topic stays folded; nobody is called in a class the AI teacher leads.
    expect(html).not.toContain("Kicking a ball");
    expect(html).not.toContain("Teach the whole topic");
    // Whoever is live is told where she carries on, and can pick another place while handing back.
    const live = { type: "control", t: 1, seq: 11, paused: false, ending: false, speaker: RAVI };
    const mine = panel(state(staff, { ...desk, at: [0, 2], going_to_step: null }, steps, live), { floor: "mine" });
    expect(mine).toContain("She carries on from: Units");
    expect(mine).toContain("Hand back at another step");
    expect(mine).toContain("You were here");
    expect(panel(state(staff, { ...desk, at: [0, 2], going_to_step: [1, 0] }, steps, live), { floor: "mine" })).toContain("She carries on from: Kicking a ball");
  });

  it("where a person leads, offers to call the AI teacher, says what she is doing, and stops her", () => {
    const led = (over: object = {}) => ({ type: "control", t: 1, seq: 11, paused: false, ending: false, led: true, ...over });
    const lesson = [{ ...desk, at: [0, 0], going_to_step: null, can_answer: true, more_to_teach: true }, steps];
    const idle = panel(state(staff, ...lesson, led()));
    for (const text of ["Have the AI teacher explain Units", "Have the AI teacher ask the question on Push and pull", "Teach the whole topic",
      "Answer learners&#x27; questions", "Teach the rest of the lesson", "Speak to the class"]) expect(idle).toContain(text);
    // A step without a question offers none; and there is nothing to pause, or to hand back.
    expect(idle).not.toContain("ask the question on Units");
    expect(idle).not.toContain(">Pause<");
    expect(idle).not.toContain("I will lead from here");
    const live = panel(state(staff, ...lesson, led({ speaker: RAVI, call: { what: "step", title: "Units", on: false } })), { floor: "mine", comesBack: true });
    expect(live).toContain("Keep talking until she starts.");
    expect(live).toContain("Turn my microphone off");
    expect(live).not.toContain("Hand back");
    const busy = panel(state(staff, ...lesson, led({ call: { what: "step", title: "Units", on: true } })), { comesBack: true });
    expect(busy).toContain("The AI teacher is explaining: Units");
    expect(busy).toContain("Stop the AI teacher");
    expect(busy).not.toContain("Go live with my voice");
    // Before the bell: one press starts the class and makes them live.
    expect(panel(state({ ...staff, phase: "lobby", led: true }))).toContain("Start the class and go live");
  });

  it("says what the rest of the lesson ends with: the class where it is hers, the class given back beside a person in a meeting", () => {
    const led = { type: "control", t: 1, seq: 11, paused: false, ending: false, led: true };
    const card = (more: boolean, meeting: boolean, theirs = meeting) => {
      const base = controller(state(staff, { ...desk, at: [0, 0], going_to_step: null, more_to_teach: more }, steps, led));
      const details = { ...(base.details as object), led: theirs };
      return renderToStaticMarkup(<LeadCard controller={{ ...base, details, ...(meeting ? { meeting: {} } : {}) } as AiClassController} />);
    };
    expect(card(true, false)).toContain(en.assist.lead.restHint);
    expect(card(true, true)).toContain(en.assist.lead.restHintMeeting);
    expect(card(true, true)).not.toContain(en.assist.lead.restHint);
    expect(card(false, true)).toContain(en.assist.lead.restDone);
    // A class that was set up as hers ends with its lesson in a meeting too, whoever leads it for a while. And on her own
    // screen a class that a person leads does.
    for (const more of [true, false]) {
      expect(card(more, true, false)).toContain(en.assist.lead.restHint);
      expect(card(more, true, false)).not.toContain(en.assist.lead.restHintMeeting);
      expect(card(more, false, true)).toContain(en.assist.lead.restHint);
    }
  });

  it("puts a shared screen in the board's place, and tells whoever shares it that it is on", () => {
    const speaking = { type: "control", t: 1, seq: 11, paused: false, ending: false, speaker: RAVI };
    const watching = { ...controller(state({}, speaking)), speakerView: { ...NO_SPEAKER_VIEW, screen: true } } as AiClassController;
    expect(screenShared(watching)).toBe("theirs");
    expect(renderToStaticMarkup(<ScreenStage controller={watching} shared="theirs" />)).toContain("Screen shared by Ravi");
    expect(screenShared(controller(state({}, speaking)))).toBeNull();

    const mine = controller(state(staff, { ...speaking, speaker: { ...RAVI, identity: "u_me" } }), {
      floor: "mine", publishing: { mic: true, camera: false, screen: true, problem: null },
    });
    expect(screenShared(mine)).toBe("mine");
    const html = renderToStaticMarkup(<ScreenStage controller={mine} shared="mine" />);
    expect(html).toContain("You are sharing your screen");
    expect(html).toContain("Stop sharing");
    expect(html).not.toContain("<video");
    // Whoever has the room is told when the browser gave no screen.
    const refused = controller(state(staff), { floor: "mine", publishing: { mic: true, camera: false, screen: false, problem: "screen" } });
    expect(renderToStaticMarkup(<AssistantPanel controller={refused} camera={camera()} />)).toContain("Your screen is not being shared.");
  });

  it("shows the camera as a private preview first, and names the button after what goes live", () => {
    const off = renderToStaticMarkup(<AssistantPanel controller={controller(state(staff))} camera={camera()} />);
    expect(off).toContain("Go live with my voice");
    expect(off).not.toContain("<video");
    const on = renderToStaticMarkup(<AssistantPanel controller={controller(state(staff))} camera={camera({ on: true })} />);
    expect(on).toContain("Go live with voice and camera");
    expect(on).toContain("<video");
    expect(on).toContain("Only you see this until you go live");
    const none = renderToStaticMarkup(<AssistantPanel controller={controller(state(staff))} camera={camera({ supported: false })} />);
    expect(none).not.toContain("My camera");
    const failed = renderToStaticMarkup(<AssistantPanel controller={controller(state(staff))} camera={camera({ failed: true })} />);
    expect(failed).toContain("You can still go live with your voice.");
  });

  it("explains a refusal and a browser that gave no microphone", () => {
    const refused = state(staff, { type: "control_refused", t: 1, action: "take_floor", reason: "someone_is_speaking" });
    expect(renderToStaticMarkup(<AssistantPanel controller={controller(refused)} camera={camera()} />)).toContain("Someone else is speaking to the class right now.");
    const unknown = state(staff, { type: "control_refused", t: 1, action: "x", reason: "a new reason" });
    expect(renderToStaticMarkup(<AssistantPanel controller={controller(unknown)} camera={camera()} />)).toContain("The AI teacher could not do that just now.");
    const noMic = controller(state(staff), { problem: "mic" });
    expect(renderToStaticMarkup(<AssistantPanel controller={noMic} camera={camera()} />)).toContain("We could not open your microphone.");
    const silent = controller(state(staff), { problem: "no_answer" });
    expect(renderToStaticMarkup(<AssistantPanel controller={silent} camera={camera()} />)).toContain("The class did not answer. Please try again.");
  });
});

describe("what learners are shown of it", () => {
  beforeAll(async () => {
    if (!i18n.isInitialized) await i18n.use(initReactI18next).init({ lng: "en", resources: { en: { aiClass: en } } });
  });

  it("shows whoever the teacher names as speaking, and nobody otherwise", () => {
    expect(renderToStaticMarkup(<SpeakerTile controller={controller(state({}))} label />)).toBe("");
    const html = renderToStaticMarkup(<SpeakerTile controller={controller(state({ speaker: RAVI }), {}, true)} label />);
    expect(html).toContain("Ravi");
    expect(html).toContain("Speaking to the class");
    // Without a picture yet, their initial stands in.
    expect(renderToStaticMarkup(<SpeakerTile controller={controller(state({ speaker: RAVI }))} />)).toContain(">R<");
  });

  it("tells a waiting class that its teacher will start it, and gives a learner no start button", () => {
    const waiting = state({ phase: "lobby", waiting: true });
    const html = renderToStaticMarkup(<LobbyCard controller={controller(waiting)} camera={null} />);
    expect(html).toContain("Waiting for your teacher to start the class");
    expect(html).not.toContain("Start the class");
    const mine = renderToStaticMarkup(<LobbyCard controller={controller(state({ ...staff, phase: "lobby", waiting: true }))} camera={null} />);
    expect(mine).toContain("Start the class");
  });

  it("lets a learner be given a turn to speak only while this person is live", () => {
    const person = { hand: true, answered: 0, correct: 0, points: 0, now: false };
    const roster = {
      type: "roster", t: 6_000, here: 1, left: 1,
      people: [{ ...person, identity: "u_a", name: "Amit", here: true }, { ...person, identity: "u_c", name: "Chetan", here: false }],
    };
    const panel = (assist: Partial<ClassAssist>, ...events: object[]) =>
      renderToStaticMarkup(<AssistantPanel controller={controller(state(staff, desk, roster, ...events), assist)} camera={camera()} />);
    expect(panel({})).not.toContain("Let speak");
    expect(panel({})).toContain(en.assist.guest.hint);
    const live: Partial<ClassAssist> = { floor: "mine", publishing: { mic: true, camera: false, screen: false, problem: null } };
    // Beside the raised hand and beside the name; never beside somebody who has left.
    expect(panel(live).match(/Let Amit speak to the class/g)).toHaveLength(2);
    expect(panel(live)).not.toContain(en.assist.guest.letName.replace("{{name}}", "Chetan"));
    const control = (on: boolean) => ({
      type: "control", t: 1, seq: 11, paused: false, ending: false, speaker: { ...RAVI, identity: "u_me" }, guest: { identity: "u_a", name: "Amit", on },
    });
    expect(panel(live, control(false))).toContain(en.assist.guest.waiting.replace("{{name}}", "Amit"));
    expect(panel(live, control(true))).toContain(en.assist.guest.speaking.replace("{{name}}", "Amit"));
    expect(panel(live, control(true))).toContain(en.assist.guest.stop);
    expect(panel(live, control(true))).not.toContain(en.assist.guest.letName.replace("{{name}}", "Amit"));
  });

  it("tells a learner about their own turn, and the others who is speaking", () => {
    const control = { type: "control", t: 1, seq: 11, paused: false, ending: false, speaker: RAVI, guest: { identity: "u_a", name: "Amit", on: true } };
    const strip = (own: Partial<ClassOwnTurn>, ...events: object[]) =>
      renderToStaticMarkup(<NoticeStrips controller={{ ...controller(state({}, ...events)), connection: "connected", ownTurn: { ...NO_TURN, ...own } } as AiClassController} />);
    expect(strip({ status: "asked" })).toContain(en.turn.asked);
    expect(strip({ status: "asked" })).toContain(en.turn.decline);
    expect(strip({ status: "asked", problem: true })).toContain(en.turn.noMic);
    expect(strip({ status: "live" })).toContain(en.turn.live);
    expect(strip({ status: "live" })).toContain(en.turn.done);
    expect(strip({}, control)).toContain(en.turn.other.replace("{{name}}", "Amit"));
    expect(strip({}, { ...control, guest: { ...control.guest, on: false } })).not.toContain("Amit");
  });

  it("shows the summary of a class: what is still open first, then how it went", () => {
    const over = (more: object) =>
      renderToStaticMarkup(<ClassSummaryCard controller={{ ...controller(state(staff)), summary: null, summaryStatus: "none", ...more } as unknown as AiClassController} />);
    const html = over({
      summaryStatus: "ready",
      summary: {
        state: "ended", started_at_ms: 1, ended_at_ms: 600_001, live_ms: 120_000,
        topics: [{ title: "Force", taught: "all" }, { title: "Friction", taught: "none" }],
        learners: [{ user_id: "a", name: "Amit Shah", result: { correct: 1, answered: 1, questions: 2, present_ms: 540_000 } }],
        rounds: [{ round_id: "1", prompt: "What is g?", graded: true, answered: 3, correct: 1 }],
        doubts: [{ id: "1", text: "How much is it?", by_name: "Bela", votes: 2, answered: false }],
      },
    });
    for (const text of ["How the class went", "1 of 1", "10 minutes", "2 minutes", "33%", "How much is it?", "Bela asked · 2 votes", "Friction", "Not taught",
      "1 of 3 right", "Go over again", "Amit Shah", "9 minutes · 1 of 2 right", "Copy summary"]) expect(html).toContain(text);
    expect(html.indexOf("How much is it?")).toBeLessThan(html.indexOf("Amit Shah"));
    expect(over({ summaryStatus: "loading" })).toContain("Getting the summary ready");
    expect(over({})).toBe("");
  });

  it("says what helps when the line is weak: the camera for whoever is live, light mode for the others", () => {
    const strip = (over: object, assist: Partial<ClassAssist> = {}) =>
      renderToStaticMarkup(<NoticeStrips controller={{ ...controller(state(staff), assist), connection: "connected", ...over } as AiClassController} />);
    expect(strip({ signal: "good" })).not.toContain("weak");
    expect(strip({ signal: "weak" })).toContain("Switch to light mode");
    const live = { mic: true, camera: true, screen: false, problem: null };
    expect(strip({ signal: "weak" }, { floor: "mine", publishing: live })).toContain("Turn my camera off");
    expect(strip({ signal: "weak" }, { floor: "mine", publishing: { ...live, camera: false } })).toContain("Learners may lose some of your words");
    expect(strip({ signal: "speaker" })).toContain("Your teacher&#x27;s internet is weak");
    expect(strip({ signal: "weak", connection: "reconnecting" })).not.toContain("light mode");
  });

  it("lists each device once", () => {
    const d = (deviceId: string, kind: MediaDeviceKind, label = deviceId) => ({ deviceId, kind, label });
    const list = sortDevices([d("default", "audioinput"), d("a", "audioinput"), d("a", "audioinput"), d("", "videoinput"), d("b", "audiooutput")]);
    expect(list).toEqual({ audioinput: [{ id: "a", label: "a" }], videoinput: [], audiooutput: [{ id: "b", label: "b" }] });
  });
});
