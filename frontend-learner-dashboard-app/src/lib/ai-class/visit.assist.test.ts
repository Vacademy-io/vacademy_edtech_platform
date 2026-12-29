import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import recording from "./__fixtures__/class-events.json";
import type { AiClassApi } from "./api";
import { chooseDevices } from "./devices";
import { listeningKept, type ListenerOptions } from "./listener";
import type { LookEvents } from "./look";
import type { ClassEvent, ClassJoin, ClassOutgoing, ClassStatus } from "./protocol";
import type { ClassRoomEvents, Publishing } from "./room";
import { ClassVisit, type VisitRoom } from "./visit";

vi.mock("@/lib/auth/axiosInstance", () => ({ default: {} }));
vi.mock("@/constants/urls", () => ({ AI_SERVICE_BASE_URL: "https://x.test/ai-service" }));

const openDoors = recording.http.status_doors_open.body as unknown as ClassStatus;
const pass = { ...(recording.http.join.body as unknown as ClassJoin), role: "assistant" as const };
const ME = pass.identity;
const me = (camera = false) => ({ identity: ME, name: "Asha", camera });
const RAVI = { identity: "u_ravi", name: "Ravi", camera: true };

describe("a member of staff running the class", () => {
  let line: ClassRoomEvents;
  let sent: ClassOutgoing[];
  let gives: Publishing;
  let room: VisitRoom & {
    publish: ReturnType<typeof vi.fn>; setSpeaker: ReturnType<typeof vi.fn>; setGuest: ReturnType<typeof vi.fn>; mountSpeaker: ReturnType<typeof vi.fn>;
    mountOwn: ReturnType<typeof vi.fn>; connected: boolean;
  };
  let look: { events: LookEvents; watch: ReturnType<typeof vi.fn>; mount: ReturnType<typeof vi.fn>; close: ReturnType<typeof vi.fn> } | null;
  let visit: ClassVisit;
  let seq: number;
  let ears: ListenerOptions | null;
  let heardOf: (MediaStreamTrack | null)[];
  let earsClosed: number;
  const sound = { id: "my-mic" } as MediaStreamTrack;
  const classSummary = vi.fn();

  const wait = (ms = 0) => vi.advanceTimersByTimeAsync(ms);
  const now = () => visit.get();
  const hear = (event: object) => line.onEvent(event as ClassEvent);
  const controls = () => sent.filter((m) => m.type === "control").map((said) => ({ ...said, type: undefined }));
  const snapshot = (over: object = {}) =>
    hear({
      ...(recording.seats.amit.events.find(([, e]) => (e as { type: string }).type === "snapshot")![1] as object),
      t: Date.now(), server_ms: Date.now(), phase: "teaching", staff: true, assistant: true, seq: seq++, ...over,
    });
  const control = (over: object = {}) => hear({ type: "control", t: Date.now(), seq: seq++, paused: false, ending: false, ...over });
  const comeIn = async (over: object = {}) => {
    visit.start();
    await wait();
    void now().join();
    await wait();
    snapshot(over);
    sent.length = 0;
  };

  beforeEach(() => {
    vi.useFakeTimers({ now: openDoors.server_ms });
    vi.spyOn(Math, "random").mockReturnValue(0);
    sent = [];
    seq = 50;
    classSummary.mockReset().mockResolvedValue({ state: "ended", started_at_ms: 1, ended_at_ms: 2 });
    gives = { mic: true, camera: true, screen: false, problem: null };
    const api: AiClassApi = {
      status: vi.fn(async () => ({ ...openDoors, role: "assistant" as const })), join: vi.fn(async () => pass),
      myReport: vi.fn(async () => Promise.reject(new Error("none"))), speechToText: vi.fn(async () => Promise.reject(new Error("none"))),
    };
    api.classSummary = classSummary;
    api.listen = vi.fn(async () => "");
    [ears, look] = [null, null];
    heardOf = [];
    earsClosed = 0;
    visit = new ClassVisit({
      scheduleId: "s1", api,
      makeLook: (events) => (look = { events, watch: vi.fn(async () => true), mount: vi.fn(), close: vi.fn() }) as never,
      makeListener: (options) => {
        ears = options;
        return { hear: (track) => void heardOf.push(track), close: () => void (earsClosed += 1) };
      },
      makeRoom: (events) => {
        line = events;
        room = {
          prepare: vi.fn(), setPlayer: vi.fn(), unblockSound: vi.fn(async () => undefined), connected: false,
          connect: vi.fn(async () => {
            room.connected = true;
            line.onConnected();
            line.onTeacherSeat(true);
          }),
          send: vi.fn(async (m: ClassOutgoing) => (sent.push(m), true)),
          leave: vi.fn(async () => void (room.connected = false)),
          ownSound: vi.fn(() => sound), setSpeaker: vi.fn(), setGuest: vi.fn(), mountSpeaker: vi.fn(), mountOwn: vi.fn(), mountScreen: vi.fn(),
          shareScreen: vi.fn(async (on: boolean) => {
            const sending = { mic: true, camera: false, screen: on, problem: null };
            line.onPublishing?.(sending);
            return sending;
          }),
          // What the browser really gave: asked for the camera and refused it, the class is told "no camera".
          publish: vi.fn(async (want: { mic: boolean; camera: boolean }) => {
            // As the real room does it: the browser is asked first, and what is being sent is told afterwards.
            await Promise.resolve();
            const sending = {
              mic: want.mic && gives.mic, camera: want.camera && gives.camera, screen: false,
              problem: want.mic || want.camera ? gives.problem : null,
            };
            line.onPublishing?.(sending);
            return sending;
          }),
        } as never;
        return room;
      },
      makeFace: () => ({ load: vi.fn(async () => true), mount: vi.fn(), fail: vi.fn(), dispose: vi.fn(), attach: vi.fn(), detach: vi.fn() }) as never,
    });
  });
  afterEach(() => {
    visit.stop();
    vi.useRealTimers();
    vi.restoreAllMocks();
  });

  it("sends each thing the panel can do, as the teacher expects it", async () => {
    await comeIn();
    const { assist } = now();
    assist.start();
    assist.pause();
    assist.resume();
    assist.skip();
    assist.repeat();
    assist.answerDoubt("d1");
    assist.removeDoubt("d2");
    assist.goTo(2);
    assist.replyDoubt("d3", `  Yes, ${"very ".repeat(200)}`);
    assist.replyDoubt("d3", "   "); // nothing written: nothing sent
    assist.replyDoubt("d5", "For all of you.", "all");
    assist.replyDoubt("d5", "For you alone.", "one");
    assist.sendDrafts([]); // none on the screen: nothing sent
    assist.sendDrafts(["d6", "d7"]);
    assist.takeCare("d4");
    assist.setAnswers("draft");
    await wait(8_000); // more than the room lets one device send at once: the last ones wait their turn
    expect(controls()).toEqual([
      { action: "start" }, { action: "pause" }, { action: "resume" }, { action: "skip" }, { action: "repeat" },
      { action: "answer_doubt", doubt_id: "d1" }, { action: "remove_doubt", doubt_id: "d2" }, { action: "goto", topic: 2 },
      { action: "reply_doubt", doubt_id: "d3", text: `Yes, ${"very ".repeat(200)}`.slice(0, 600) },
      { action: "reply_doubt", doubt_id: "d5", text: "For all of you.", all: true }, { action: "reply_doubt", doubt_id: "d5", text: "For you alone.", one: true },
      { action: "send_drafts", doubt_ids: ["d6", "d7"] },
      { action: "care_doubt", doubt_id: "d4" }, { action: "answers", mode: "draft" },
    ]);
  });

  it("keeps a reply written while the class moves to another server, and sends it to the new one", async () => {
    await comeIn();
    line.onTeacherSeat(false);
    await wait(2_000);
    expect(now().state.oneMoment).toBe(true);
    now().assist.replyDoubt("d1", "Because of gravity.");
    now().assist.sendDrafts(["d2"]);
    now().assist.skip();
    await wait(3_000);
    // Nobody hears this device now. A command that would come as a surprise later on is not kept.
    expect(controls()).toEqual([{ action: "skip" }]);
    line.onTeacherSeat(true);
    snapshot({ seq: 100_001 });
    await wait(3_000);
    expect(now().state.oneMoment).toBe(false);
    expect(controls().slice(1)).toEqual([{ action: "reply_doubt", doubt_id: "d1", text: "Because of gravity." }, { action: "send_drafts", doubt_ids: ["d2"] }]);
  });

  it("has the learners on the screen, and one of them live, only in a class that asks for cameras", async () => {
    await comeIn();
    expect(now().assist.wall.available).toBe(false);
    visit.stop();
    vi.stubGlobal("URL", { createObjectURL: () => "blob:1", revokeObjectURL: () => undefined });
    pass.class = { ...pass.class, camera: "on" };
    await comeIn();
    const amit = { identity: "u_amit", name: "Amit", here: true, hand: false, answered: 0, correct: 0, points: 0, now: null };
    hear({ type: "roster", t: Date.now(), here: 1, left: 0, people: [amit] });
    const { wall } = now().assist;
    wall.setOpen(true);
    await wait(300);
    expect(now().assist.wall).toMatchObject({ available: true, open: true });
    expect(controls()).toEqual([{ action: "watch", on: true }]);
    const jpeg = new Uint8Array(200);
    jpeg.set([0xff, 0xd8, 0xff]);
    line.onPhoto?.("u_amit", jpeg);
    line.onPhoto?.("u_nobody", jpeg); // no learner of this class
    expect([wall.photo("u_amit")?.url, wall.photo("u_nobody")]).toEqual(["blob:1", null]);
    wall.lookAt("u_amit");
    hear({ type: "looking", t: Date.now(), id: "L1", identity: "u_amit", name: "Amit", token: "p" });
    expect(look!.watch).toHaveBeenCalledWith(expect.objectContaining({ url: pass.room.url, token: "p" }), "u_amit");
    look!.events.onPicture?.(true);
    expect(now().assist.wall.look).toEqual({ identity: "u_amit", name: "Amit", on: true });
    now().leave();
    expect(look!.close).toHaveBeenCalled();
    expect(now().assist.wall).toMatchObject({ open: false, look: null });
    expect(wall.photo("u_amit")).toBeNull();
    pass.class = { ...pass.class, camera: undefined };
    vi.unstubAllGlobals();
  });

  it("asks a question on the spot: with choices, as a poll, or for a typed answer", async () => {
    await comeIn();
    const { assist } = now();
    assist.askNow({ prompt: " 2 + 2? ", options: ["3", " 4 "], correct: 1, seconds: 20 });
    assist.askNow({ prompt: "Tea or coffee?", options: ["tea", "coffee"] });
    assist.askNow({ prompt: "Why?", options: [], correct: 0 });
    assist.askNow({ prompt: "   ", options: [] });
    await wait(2_000);
    expect(controls()).toEqual([
      { action: "ask_now", prompt: "2 + 2?", options: ["3", "4"], correct: 1, seconds: 20 },
      { action: "ask_now", prompt: "Tea or coffee?", options: ["tea", "coffee"] },
      { action: "ask_now", prompt: "Why?", options: [] },
    ]);
  });

  it("listens only while they are live and want suggestions, and hands the words to the teacher", async () => {
    vi.stubGlobal("MediaRecorder", class {});
    vi.stubGlobal("MediaStream", class {});
    const kept = new Map<string, string>();
    vi.stubGlobal("sessionStorage", {
      getItem: (k: string) => kept.get(k) ?? null, setItem: (k: string, v: string) => void kept.set(k, v), removeItem: (k: string) => void kept.delete(k),
    });
    await comeIn({ led: true });
    expect(now().assist.suggest).toEqual({ available: true, on: false, problem: null });
    await now().assist.takeFloor(false);
    control({ led: true, speaker: me() });
    await wait(500);
    expect(ears).toBeNull(); // not switched on: nothing is listened to
    now().assist.setSuggest(true);
    expect(heardOf.at(-1)).toBe(sound);
    ears!.onWords("a push is a force");
    now().assist.pickSuggestion("s1");
    now().assist.dropSuggestion("s2");
    await wait(500);
    expect(controls().slice(-3)).toEqual([
      { action: "heard", text: "a push is a force" }, { action: "suggestion", id: "s1" }, { action: "drop_suggestion", id: "s2" },
    ]);
    control({ led: true, speaker: null });
    now().assist.setComesBack(false);
    await wait(500);
    expect(heardOf.at(-1)).toBeNull(); // off the air: nothing is listened to
    // The page opened again: this class is still listened to, another one is not.
    expect([listeningKept("s1"), listeningKept("another-class")]).toEqual([true, false]);
    ears!.onProblem("unavailable");
    await wait(500);
    expect(listeningKept("s1")).toBe(false);
    expect(now().assist.suggest).toMatchObject({ on: false, problem: "unavailable" });
    expect(earsClosed).toBe(1);
    vi.unstubAllGlobals();
  });

  it("speaks to the class: microphone first, then the room, and never plays itself back", async () => {
    await comeIn();
    await now().assist.takeFloor(true);
    expect(room.publish).toHaveBeenLastCalledWith({ mic: true, camera: true });
    expect(now().assist).toMatchObject({ floor: "asking", publishing: { mic: true, camera: true } });
    await wait(300);
    expect(controls()).toEqual([{ action: "take_floor", camera: true }]);
    control({ speaker: me(true) });
    expect(now().assist.floor).toBe("mine");
    expect(room.setSpeaker).toHaveBeenLastCalledWith(null);
    await wait(20_000);
    expect(now().assist.floor).toBe("mine");

    sent.length = 0;
    await now().assist.setCamera(false);
    await wait(300);
    expect(room.publish).toHaveBeenLastCalledWith({ mic: true, camera: false });
    expect(controls()).toEqual([{ action: "take_floor", camera: false }]);

    sent.length = 0;
    now().assist.giveBack();
    await wait(300);
    expect(controls()).toEqual([{ action: "give_back" }]);
    expect(room.publish).toHaveBeenLastCalledWith({ mic: false, camera: false });
    expect(now().assist).toMatchObject({ floor: "none", publishing: { mic: false, camera: false } });
  });

  it("shares a screen only while this person has the room, and shows a screen somebody else shares", async () => {
    await comeIn();
    await now().assist.setScreen(true);
    expect(room.shareScreen).not.toHaveBeenCalled();
    await now().assist.takeFloor(false);
    await wait(300);
    control({ speaker: me(false) });
    await now().assist.setScreen(true);
    expect(room.shareScreen).toHaveBeenLastCalledWith(true);
    expect(now().assist.publishing.screen).toBe(true);
    await now().assist.setScreen(false);
    expect(now().assist.publishing.screen).toBe(false);

    // On everybody else's device: the screen of whoever is speaking, as the room says it arrived.
    expect(now().speakerView.screen).toBe(false);
    line.onSpeakerScreen?.(true);
    expect(now().speakerView.screen).toBe(true);
    const stage = {} as HTMLElement;
    now().speakerView.mountScreen(stage);
    expect(room.mountScreen).toHaveBeenLastCalledWith(stage);
  });

  it("tells the class there is no camera when the browser gave none", async () => {
    await comeIn();
    gives = { mic: true, camera: false, screen: false, problem: "camera" };
    await now().assist.takeFloor(true);
    await wait(300);
    expect(controls()).toEqual([{ action: "take_floor", camera: false }]);
    expect(now().assist.publishing).toMatchObject({ mic: true, camera: false, problem: "camera" });
  });

  it("does not take the room without a microphone", async () => {
    await comeIn();
    gives = { mic: false, camera: false, screen: false, problem: "mic" };
    await now().assist.takeFloor(false);
    await wait(300);
    expect(controls()).toEqual([]);
    expect(room.publish).toHaveBeenLastCalledWith({ mic: false, camera: false });
    // Why is still said after the device reports that it sends nothing (and has no problem doing so).
    expect(now().assist).toMatchObject({ floor: "none", problem: "mic", publishing: { mic: false, problem: null } });
    await wait(30_000);
    expect(now().assist.problem).toBe("mic");
    // The next try starts clean.
    gives = { mic: true, camera: false, screen: false, problem: null };
    await now().assist.takeFloor(false);
    expect(now().assist).toMatchObject({ floor: "asking", problem: null });
  });

  it("lets go when the teacher refuses, or never answers", async () => {
    await comeIn();
    await now().assist.takeFloor(false);
    hear({ type: "control_refused", t: Date.now(), action: "take_floor", reason: "someone_is_speaking" });
    expect(now().assist.floor).toBe("none");
    expect(room.publish).toHaveBeenLastCalledWith({ mic: false, camera: false });
    expect(now().state.controlNote).toMatchObject({ reason: "someone_is_speaking" });

    await wait(7_000);
    await now().assist.takeFloor(false);
    expect(now().assist.floor).toBe("asking");
    await wait(8_500);
    expect(now().assist).toMatchObject({ floor: "none", problem: "no_answer" });
    expect(room.publish).toHaveBeenLastCalledWith({ mic: false, camera: false });
  });

  it("stops sending when the class takes the room back", async () => {
    await comeIn();
    await now().assist.takeFloor(true);
    control({ speaker: me(true) });
    control({ speaker: null });
    expect(now().assist.floor).toBe("none");
    expect(room.publish).toHaveBeenLastCalledWith({ mic: false, camera: false });
  });

  it("hands the room back when the class still names this seat and nothing is being sent", async () => {
    // The page was loaded again in the middle of speaking.
    visit.start();
    await wait();
    void now().join();
    await wait();
    snapshot({ speaker: me(true) });
    await wait(300);
    expect(sent.filter((m) => m.type === "control")).toEqual([{ type: "control", action: "give_back" }]);
    expect(now().assist.floor).toBe("none");
  });

  it("plays another member of staff only while the teacher names them", async () => {
    await comeIn();
    control({ speaker: RAVI });
    expect(room.setSpeaker).toHaveBeenLastCalledWith("u_ravi");
    // One person at a time: no asking while somebody else has the room.
    await now().assist.takeFloor(false);
    expect(now().assist.floor).toBe("none");
    expect(room.publish).not.toHaveBeenCalled();
    line.onSpeakerVideo?.(true);
    expect(now().speakerView.video).toBe(true);
    control({ speaker: null });
    expect(room.setSpeaker).toHaveBeenLastCalledWith(null);
  });

  it("gives a learner nothing to run the class with", async () => {
    await comeIn({ staff: false, assistant: false });
    const { assist } = now();
    assist.start();
    assist.pause();
    assist.end();
    assist.askNow({ prompt: "Why?", options: [] });
    await assist.takeFloor(true);
    await wait(2_000);
    expect(controls()).toEqual([]);
    expect(room.publish).not.toHaveBeenCalled();
    expect(now().assist.floor).toBe("none");
    // They still hear and see whoever the teacher names.
    control({ speaker: RAVI });
    expect(room.setSpeaker).toHaveBeenLastCalledWith("u_ravi");
  });

  describe("a learner's turn to speak aloud", () => {
    const learner = { staff: false, assistant: false };
    const guest = (on: boolean, identity = ME) => ({ speaker: RAVI, guest: { identity, name: "Asha", on } });
    const mics = () => sent.filter((m) => m.type === "guest_mic");

    it("opens the microphone only on the learner's own tap, tells the teacher, and closes it when the turn is taken back", async () => {
      await comeIn(learner);
      control(guest(false));
      await wait(1_000);
      expect(now().ownTurn.status).toBe("asked");
      expect(room.publish).not.toHaveBeenCalled();
      await now().ownTurn.accept();
      await wait(1_000);
      expect(room.publish).toHaveBeenLastCalledWith({ mic: true, camera: false });
      expect(now().ownTurn.status).toBe("live");
      expect(mics()).toEqual([{ type: "guest_mic", on: true }]);
      control(guest(true));
      // Their own device does not play them back.
      expect(room.setGuest).not.toHaveBeenCalledWith(ME);
      control({ speaker: RAVI, guest: null });
      expect(now().ownTurn.status).toBe("none");
      expect(room.publish).toHaveBeenLastCalledWith({ mic: false, camera: false });
      expect(mics()).toHaveLength(1);
    });

    it("stops at once when the learner is done, and says no without ever opening the microphone", async () => {
      await comeIn(learner);
      control(guest(false));
      await now().ownTurn.accept();
      await wait(1_000);
      now().ownTurn.finish();
      expect(now().ownTurn.status).toBe("none");
      expect(room.publish).toHaveBeenLastCalledWith({ mic: false, camera: false });
      await wait(1_000);
      expect(mics().at(-1)).toEqual({ type: "guest_mic", on: false });
      control({ speaker: RAVI, guest: null });
      room.publish.mockClear();
      control(guest(false));
      now().ownTurn.finish();
      await wait(1_000);
      expect(room.publish).not.toHaveBeenCalled();
      expect(mics().at(-1)).toEqual({ type: "guest_mic", on: false });
    });

    it("says so when the browser gives no microphone, and lets them try again", async () => {
      await comeIn(learner);
      gives = { mic: false, camera: false, screen: false, problem: "mic" };
      control(guest(false));
      await now().ownTurn.accept();
      await wait(1_000);
      expect(now().ownTurn).toMatchObject({ status: "asked", problem: true });
      expect(mics()).toEqual([]);
      gives = { mic: true, camera: false, screen: false, problem: null };
      await now().ownTurn.accept();
      expect(now().ownTurn.status).toBe("live");
    });

    it("closes the microphone if the turn was taken back while the browser was still asking", async () => {
      await comeIn(learner);
      control(guest(false));
      const opening = now().ownTurn.accept();
      control({ speaker: RAVI, guest: null });
      await opening;
      await wait(1_000);
      expect(now().ownTurn.status).toBe("none");
      expect(room.publish).toHaveBeenLastCalledWith({ mic: false, camera: false });
      expect(mics()).toEqual([]);
    });

    it("plays another learner only while their microphone is on, and is asked nothing itself", async () => {
      await comeIn(learner);
      control(guest(false, "u_divya"));
      expect(room.setGuest).not.toHaveBeenCalledWith("u_divya");
      control(guest(true, "u_divya"));
      expect(room.setGuest).toHaveBeenLastCalledWith("u_divya");
      expect(now().ownTurn.status).toBe("none");
      control({ speaker: null, guest: null });
      expect(room.setGuest).toHaveBeenLastCalledWith(null);
    });

    it("lets the assistant give a turn and end it", async () => {
      await comeIn();
      now().assist.letSpeak("u_divya");
      now().assist.stopSpeak();
      await wait(3_000);
      expect(controls()).toEqual([{ action: "let_speak", identity: "u_divya" }, { action: "stop_speak" }]);
    });
  });

  describe("the summary, once the class is over", () => {
    const over = () => hear({ type: "ended", t: Date.now(), seq: seq++, podium: [], people: 1, questions: 0, reason: "completed", given: true });

    it("is fetched for staff, waiting until it has been written down", async () => {
      await comeIn();
      classSummary.mockResolvedValueOnce({ state: "live", started_at_ms: 1 });
      over();
      expect(now()).toMatchObject({ stage: "over", summary: null, summaryStatus: "loading" });
      await wait(3_100);
      expect(now().summaryStatus).toBe("loading");
      await wait(3_100);
      expect(now()).toMatchObject({ summary: { state: "ended" }, summaryStatus: "ready" });
      expect(classSummary).toHaveBeenCalledTimes(2);
    });

    it("can be asked for again when it could not be fetched, and says nothing when nothing was taught", async () => {
      await comeIn();
      classSummary.mockRejectedValue(new Error("offline"));
      over();
      await wait(30_000);
      expect(now().summaryStatus).toBe("error");
      classSummary.mockResolvedValue({ state: "ended", started_at_ms: null });
      now().retry();
      await wait();
      expect(now()).toMatchObject({ summary: null, summaryStatus: "missing" });
    });

    it("is never asked for by a learner", async () => {
      pass.role = "learner" as never;
      try {
        await comeIn({ staff: false, assistant: false });
        over();
        await wait(20_000);
        expect(classSummary).not.toHaveBeenCalled();
        expect(now().summaryStatus).toBe("none");
      } finally {
        pass.role = "assistant";
      }
    });
  });

  describe("in a class this person leads", () => {
    const take = async (camera = false) => {
      await now().assist.takeFloor(camera);
      control({ led: true, speaker: me(camera) });
      await wait();
      sent.length = 0;
    };
    const call = (on: boolean) => ({ call: { what: "step", title: "Units", on } });

    it("goes on speaking until the AI teacher is ready, is off while she works, and is live again after", async () => {
      await comeIn({ led: true });
      await take(true);
      now().assist.call("step", 0, 2);
      await wait();
      expect(controls()).toEqual([{ action: "call", what: "step", topic: 0, step: 2 }]);
      control({ led: true, speaker: me(true), ...call(false) });
      await wait();
      expect(now().assist).toMatchObject({ floor: "mine", comesBack: true });
      control({ led: true, speaker: null, ...call(true) });
      await wait();
      expect(now().assist.floor).toBe("none");
      expect(room.publish).toHaveBeenLastCalledWith({ mic: false, camera: false });
      control({ led: true, speaker: null, call: null });
      await wait();
      expect(room.publish).toHaveBeenLastCalledWith({ mic: true, camera: true });
      expect(controls().at(-1)).toEqual({ action: "take_floor", camera: true });
      control({ led: true, speaker: me(true) });
      await wait();
      expect(now().assist.floor).toBe("mine");
    });

    it("stays off when they switched their microphone off, chose to, or gave her the rest of the lesson", async () => {
      await comeIn({ led: true });
      await take();
      now().assist.giveBack();
      control({ led: true, speaker: null });
      await wait(20_000);
      expect(now().assist).toMatchObject({ floor: "none", comesBack: false });

      await take();
      control({ led: true, speaker: null, ...call(true) });
      now().assist.setComesBack(false);
      control({ led: true, speaker: null, call: null });
      await wait(20_000);
      expect(now().assist.floor).toBe("none");

      await take();
      now().assist.call("rest");
      control({ led: false, speaker: null, call: null });
      await wait(20_000);
      expect(now().assist).toMatchObject({ floor: "none", comesBack: false });
    });

    it("does not turn a refused microphone on again and again", async () => {
      await comeIn({ led: true });
      gives = { mic: false, camera: false, screen: false, problem: "mic" };
      await now().assist.takeFloor(false);
      await wait(20_000);
      expect(room.publish.mock.calls.filter(([want]) => want.mic)).toHaveLength(1);
      expect(now().assist).toMatchObject({ floor: "none", problem: "mic", comesBack: false });
    });

    it("never goes live by itself in a class the AI teacher leads", async () => {
      await comeIn();
      await now().assist.takeFloor(false);
      control({ speaker: me() });
      await wait();
      control({ speaker: null });
      await wait();
      expect(now().assist).toMatchObject({ floor: "none", comesBack: false });
      // Taking the lead later does not open their microphone either.
      control({ led: true, speaker: null });
      await wait(20_000);
      expect(now().assist.floor).toBe("none");
    });
  });

  it("tells of a weak line after some seconds, and lets the face go in the light form", async () => {
    await comeIn();
    line.onLine?.("own", true);
    await wait(3_000);
    expect(now().signal).toBe("good");
    await wait(4_000);
    expect(now().signal).toBe("weak");
    line.onLine?.("own", false);
    line.onLine?.("speaker", true);
    await wait(13_000);
    expect(now().signal).toBe("speaker");
    chooseDevices({ light: true });
    expect(now().face.status).toBe("none");
    chooseDevices({ light: false });
    if (pass.face) expect(now().face.status).not.toBe("none");
  });

  it("follows a chosen device while in the class, and not after leaving the page", async () => {
    await comeIn();
    const followed = vi.fn(async () => undefined);
    room.devicesChanged = followed;
    chooseDevices({ micId: "usb" });
    expect(followed).toHaveBeenCalledTimes(1);
    visit.stop();
    chooseDevices({ micId: null });
    expect(followed).toHaveBeenCalledTimes(1);
  });
});
