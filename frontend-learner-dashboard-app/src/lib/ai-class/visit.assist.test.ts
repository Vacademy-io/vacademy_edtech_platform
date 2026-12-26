import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import recording from "./__fixtures__/class-events.json";
import type { AiClassApi } from "./api";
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
    publish: ReturnType<typeof vi.fn>; setSpeaker: ReturnType<typeof vi.fn>; mountSpeaker: ReturnType<typeof vi.fn>;
    mountOwn: ReturnType<typeof vi.fn>; connected: boolean;
  };
  let visit: ClassVisit;
  let seq: number;

  const wait = (ms = 0) => vi.advanceTimersByTimeAsync(ms);
  const now = () => visit.get();
  const hear = (event: object) => line.onEvent(event as ClassEvent);
  const controls = () => sent.filter((m) => m.type === "control").map(({ type: _type, ...rest }) => rest);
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
    gives = { mic: true, camera: true, screen: false, problem: null };
    const api: AiClassApi = {
      status: vi.fn(async () => ({ ...openDoors, role: "assistant" as const })), join: vi.fn(async () => pass),
      myReport: vi.fn(async () => Promise.reject(new Error("none"))), speechToText: vi.fn(async () => Promise.reject(new Error("none"))),
    };
    visit = new ClassVisit({
      scheduleId: "s1", api,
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
          setSpeaker: vi.fn(), mountSpeaker: vi.fn(), mountOwn: vi.fn(), mountScreen: vi.fn(),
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
    await wait(8_000); // more than the room lets one device send at once: the last one waits its turn
    expect(controls()).toEqual([
      { action: "start" }, { action: "pause" }, { action: "resume" }, { action: "skip" }, { action: "repeat" },
      { action: "answer_doubt", doubt_id: "d1" }, { action: "remove_doubt", doubt_id: "d2" }, { action: "goto", topic: 2 },
    ]);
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
});
