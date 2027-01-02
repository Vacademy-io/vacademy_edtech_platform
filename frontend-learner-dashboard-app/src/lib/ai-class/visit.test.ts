import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import recording from "./__fixtures__/class-events.json";
import { ClassRefusedError, ClassRequestError, type AiClassApi } from "./api";
import type { ClassFaceStatus } from "./controller";
import type { ClassEvent, ClassJoin, ClassOutgoing, ClassStatus, MyClassReport } from "./protocol";
import type { ClassRoomEvents, RoomFacePlayer } from "./room";
import { ClassVisit, type VisitFace, type VisitRoom } from "./visit";

vi.mock("@/lib/auth/axiosInstance", () => ({ default: {} }));
vi.mock("@/constants/urls", () => ({ AI_SERVICE_BASE_URL: "https://x.test/ai-service" }));

const http = recording.http;
const openDoors = http.status_doors_open.body as unknown as ClassStatus;
const pass = http.join.body as unknown as ClassJoin;
const withFace: ClassJoin = { ...pass, face: { provider: "spatius", app_id: "app", avatar_id: "av" } };
const reportOf = (seat: "amit" | "bela") => http.my_report_after_the_class[seat].body as unknown as MyClassReport;
const refusal = (reason: string, status: number) => new ClassRefusedError({ reason: reason as never, message: `no: ${reason}` }, status);
const later = <T>() => {
  let resolve!: (v: T) => void;
  const promise = new Promise<T>((r) => (resolve = r));
  return { promise, resolve };
};

describe("ClassVisit", () => {
  let api: { [K in keyof AiClassApi]: ReturnType<typeof vi.fn> };
  let line: ClassRoomEvents;
  let room: VisitRoom & { connected: boolean; [k: string]: unknown };
  let sent: ClassOutgoing[];
  let unreachable: boolean;
  let faceStatus: (s: ClassFaceStatus) => void;
  let face: VisitFace & { load: ReturnType<typeof vi.fn> };
  let onJoined: ReturnType<typeof vi.fn>;
  let looks: { send: ReturnType<typeof vi.fn>; close: ReturnType<typeof vi.fn> }[];
  let visit: ClassVisit;

  const wait = (ms = 0) => vi.advanceTimersByTimeAsync(ms);
  const now = () => visit.get();
  const hear = (event: Partial<ClassEvent> & { type: string }) => line.onEvent(event as ClassEvent);
  const said = (type: string) => sent.filter((m) => m.type === type);
  const snapshot = (over: object = {}) =>
    hear({
      ...(recording.seats.amit.events.find(([, e]) => (e as { type: string }).type === "snapshot")![1] as object),
      t: Date.now(), server_ms: Date.now(), phase: "teaching", ...over,
    } as never);
  const ask = (over: object = {}) =>
    hear({
      type: "quiz_open", t: Date.now(), seq: 3, round_id: "q1", kind: "mcq", prompt: "?", options: ["a", "b"], number: 1,
      opens_at_ms: Date.now(), closes_at_ms: Date.now() + 10_000, seconds: 10, remaining_ms: 10_000, ...over,
    } as never);
  const comeIn = async () => {
    visit.start();
    await wait();
    void now().join();
    await wait();
    snapshot();
    sent.length = 0;
  };

  beforeEach(() => {
    vi.useFakeTimers({ now: openDoors.server_ms });
    vi.spyOn(Math, "random").mockReturnValue(0);
    [sent, looks] = [[], []];
    unreachable = false;
    api = {
      status: vi.fn(async () => openDoors), join: vi.fn(async () => pass), myReport: vi.fn(async () => reportOf("amit")),
      speechToText: vi.fn(async () => ({ transcript: " hello ", language: "en" })),
    };
    onJoined = vi.fn();
    face = {
      load: vi.fn(async () => true), mount: vi.fn(), fail: vi.fn(() => faceStatus("failed")), dispose: vi.fn(),
      attach: vi.fn(async () => undefined), detach: vi.fn(async () => undefined),
    } as never;
    const connect = vi.fn<(pass: unknown, player: RoomFacePlayer | null) => Promise<void>>(async () => {
      if (unreachable) throw new Error("no way in");
      room.connected = true;
      line.onConnected();
      line.onTeacherSeat(true);
    });
    visit = new ClassVisit({
      scheduleId: "s1", api: api as unknown as AiClassApi, onJoined: onJoined as never,
      makeRoom: (events) => {
        line = events;
        room = {
          prepare: vi.fn(), connect, setPlayer: vi.fn(), unblockSound: vi.fn(async () => undefined), connected: false,
          send: vi.fn(async (m: ClassOutgoing) => (sent.push(m), true)), sendPhoto: vi.fn(),
          leave: vi.fn(async () => void (room.connected = false)),
        } as never;
        return room;
      },
      openEye: () => ({ photo: async () => new Uint8Array([1]), someoneThere: async () => true, close: () => undefined }),
      makeLook: () => {
        looks.push({ send: vi.fn(async () => true), close: vi.fn() });
        return looks.at(-1) as never;
      },
      makeFace: (_boot, onStatus) => {
        faceStatus = onStatus;
        return face;
      },
    });
  });
  afterEach(() => {
    visit.stop();
    vi.useRealTimers();
    vi.restoreAllMocks();
  });

  describe("at the door", () => {
    it("waits until the doors open, then offers to come in", async () => {
      const early = { ...(http.status_before_the_doors_open.body as unknown as ClassStatus), opens_at_ms: openDoors.server_ms + 10_000, server_ms: openDoors.server_ms };
      api.status.mockResolvedValueOnce(early);
      visit.start();
      await wait();
      expect(now()).toMatchObject({ stage: "waiting", door: { opensAtMs: early.opens_at_ms }, details: { teacherName: "Riya", minutes: 6 } });
      await now().join();
      expect(api.join).not.toHaveBeenCalled();
      await wait(10_500);
      expect(now().stage).toBe("ready");
    });

    it.each([
      ["not for this person", () => api.status.mockRejectedValue(refusal("not_yours", 403)), { stage: "refused", refusal: { reason: "not_yours", message: "no: not_yours" } }],
      ["called off", () => api.status.mockResolvedValue({ ...openDoors, state: "cancelled" }), { stage: "refused", refusal: { reason: "cancelled" } }],
      ["called off before it began", () => api.status.mockResolvedValue({ ...openDoors, state: "cancelled", given: false }), { stage: "refused", refusal: { reason: "cancelled" } }],
      ["called off in the middle", () => (api.status.mockResolvedValue({ ...openDoors, state: "cancelled", given: true }), api.myReport.mockResolvedValue({ ...reportOf("amit"), end_reason: "cancelled", given: true })), { stage: "over", reportStatus: "ready", state: { phase: "ended", report: { points: 3715 }, ended: { reason: "cancelled", given: true } } }],
      ["taken off the timetable after it was given", () => api.status.mockResolvedValue({ ...openDoors, state: "cancelled", end_reason: "completed", given: true }), { stage: "over", reportStatus: "ready", state: { phase: "ended", ended: { reason: "completed", given: true } } }],
      ["closed in its lobby", () => (api.status.mockResolvedValue({ ...openDoors, state: "ended", end_reason: "ended_by_staff", given: false }), api.myReport.mockRejectedValue(refusal("not_found", 404))), { stage: "over", reportStatus: "missing", state: { ended: { reason: "ended_by_staff", given: false } } }],
      ["without a lesson", () => api.status.mockResolvedValue({ ...openDoors, state: "unavailable", reason: "no_lesson" }), { stage: "refused", refusal: { reason: "no_lesson" } }],
      ["missed by everyone", () => api.status.mockResolvedValue({ ...openDoors, state: "missed" }), { stage: "over", reportStatus: "missing", state: { ended: { reason: "missed", given: false } } }],
      ["over already", () => api.status.mockResolvedValue({ ...openDoors, state: "ended" }), { stage: "over", reportStatus: "ready", state: { phase: "ended", report: { points: 3715 } } }],
      ["out of reach", () => api.status.mockRejectedValue(new ClassRequestError(null)), { stage: "error", problem: "unreachable" }],
    ])("a class %s", async (_name, arrange, want) => {
      arrange();
      visit.start();
      await wait();
      expect(now()).toMatchObject(want);
    });

    it("can be asked again after a refusal that staff can put right", async () => {
      visit.start();
      await wait();
      api.join.mockRejectedValueOnce(refusal("credits", 409));
      await now().join();
      expect(now()).toMatchObject({ stage: "refused", refusal: { reason: "credits" } });
      now().retry();
      await wait();
      expect(now()).toMatchObject({ stage: "ready", refusal: null });
    });

    it("can be asked again after an error", async () => {
      api.status.mockRejectedValueOnce(new ClassRequestError(502));
      visit.start();
      await wait();
      now().retry();
      await wait();
      expect(now()).toMatchObject({ stage: "ready", problem: null });
    });
  });

  describe("coming in", () => {
    it("unlocks sound in the tap, comes in, says so once, and asks until the class arrives", async () => {
      visit.start();
      await wait();
      void now().join();
      expect(room.prepare).toHaveBeenCalledTimes(1); // before anything was awaited
      expect(now().stage).toBe("joining");
      await wait();
      expect(now()).toMatchObject({ stage: "in", connection: "connected", myName: "Amit Shah", role: "learner" });
      expect(onJoined).toHaveBeenCalledTimes(1);
      await wait(2_100);
      expect(said("hello")).toHaveLength(3);
      snapshot();
      await wait(3_000);
      expect(said("hello")).toHaveLength(3);
      expect(now().state.snapshotSeen).toBe(true);
    });

    it("stays at the door when the pass cannot be fetched, and waits again when it is too early", async () => {
      api.join.mockRejectedValueOnce(new ClassRequestError(500));
      visit.start();
      await wait();
      await now().join();
      expect(now()).toMatchObject({ stage: "ready", problem: "unreachable" });
      expect(room.leave).toHaveBeenCalled();
      api.join.mockRejectedValueOnce(refusal("not_open", 409));
      await now().join();
      expect(now().stage).toBe("waiting");
      expect(onJoined).not.toHaveBeenCalled();
    });

    it("attaches a face that is ready in time, and never waits long for one that is not", async () => {
      api.join.mockResolvedValue(withFace);
      visit.start();
      await wait();
      const place = {} as HTMLElement;
      now().face.mount(place);
      void now().join();
      await wait();
      expect(face.mount).toHaveBeenCalledWith(place);
      expect(room.connect).toHaveBeenCalledWith(expect.anything(), face);
      now().leave();

      const slow = later<boolean>();
      face.load.mockReturnValue(slow.promise);
      void now().join();
      await wait(2_600);
      expect(room.connect).toHaveBeenLastCalledWith(expect.anything(), null);
      expect(now()).toMatchObject({ stage: "in", connection: "connected", face: { status: "loading" } });
      snapshot();
      ask();
      slow.resolve(true);
      await wait(1_000);
      expect(room.setPlayer).not.toHaveBeenCalled(); // not in the middle of a question
      hear({ type: "quiz_close", t: Date.now(), seq: 4, round_id: "q1", void: true } as never);
      await wait(300);
      expect(room.setPlayer).toHaveBeenCalledWith(face);
    });

    it("goes on without a face that failed", async () => {
      api.join.mockResolvedValue(withFace);
      await comeIn();
      faceStatus("failed");
      expect(room.setPlayer).toHaveBeenCalledWith(null);
      expect(now()).toMatchObject({ stage: "in", connection: "connected", face: { status: "failed" } });
    });
  });

  describe("in the class", () => {
    it("sends an answer at once, again until it is confirmed, and only once locked", async () => {
      await comeIn();
      ask();
      now().answer({ choice: 1 });
      expect(said("answer")).toEqual([{ type: "answer", round_id: "q1", choice: 1 }]);
      await wait(1_300);
      expect(said("answer")).toHaveLength(2);
      now().answer({ choice: 0 });
      hear({ type: "quiz_ack", t: Date.now(), round_id: "q1", status: "ok", choice: 1, text: null } as never);
      await wait(4_000);
      expect(said("answer")).toHaveLength(2);
      expect(now().state.question?.answer).toMatchObject({ status: "locked", choice: 1 });
    });

    it("stops sending an answer when the question closes", async () => {
      await comeIn();
      ask();
      now().answer({ text: "  ten  ", spoken: true });
      expect(said("answer")).toEqual([{ type: "answer", round_id: "q1", text: "ten", spoken: true }]);
      hear({ type: "quiz_close", t: Date.now(), seq: 4, round_id: "q1", void: false } as never);
      await wait(3_000);
      expect(said("answer")).toHaveLength(1);
    });

    it("asks for the class again after a gap, at most once a second", async () => {
      await comeIn();
      hear({ type: "people", t: Date.now(), seq: 40, count: 9 } as never);
      hear({ type: "people", t: Date.now(), seq: 60, count: 9 } as never);
      await wait(900);
      expect(said("hello").length).toBeLessThanOrEqual(2);
      snapshot({ seq: 60 });
      sent.length = 0;
      await wait(3_000);
      expect(said("hello")).toHaveLength(0);
    });

    it("asks a doubt, votes once, raises a hand, speaks once on the floor, and does not flood reactions", async () => {
      await comeIn();
      now().askDoubt(`  ${"why ".repeat(100)} `);
      const [asked] = said("doubt") as { text: string; reply?: true; ref?: string }[];
      expect(asked.text).toHaveLength(240);
      expect(asked).toMatchObject({ reply: true, ref: expect.stringMatching(/^[\w-]{1,40}$/) });
      now().upvote("d9");
      now().upvote("d9");
      expect(said("upvote")).toEqual([{ type: "upvote", doubt_id: "d9", reply: true }]);
      now().setHand(true);
      expect(now().state.hand.asking).toBe(true);
      now().sayOnFloor("not my turn");
      hear({ type: "floor_yours", t: Date.now(), seconds: 25 } as never);
      now().sayOnFloor("Can speed be negative?");
      now().sayOnFloor("again");
      expect(said("floor_say")).toEqual([{ type: "floor_say", text: "Can speed be negative?", reply: true }]);
      now().react("👍"); // no room for it after all that: dropped
      expect(said("reaction")).toHaveLength(0);
      await wait(6_000);
      now().react("👍");
      now().react("👍");
      expect(said("reaction")).toHaveLength(1);
      expect(await now().transcribe(new Blob([]))).toBe("hello");
    });

    it("has a question answered in writing: read, not clear, explained once more, closed", async () => {
      await comeIn();
      now().askDoubt("Why is the sky blue?");
      const { ref } = said("doubt")[0] as { ref: string };
      const mine = (over: object) => hear({ type: "my_doubt", t: Date.now(), id: "d1", text: "Why is the sky blue?", ref, ...over } as never);
      const own = () => now().state.doubts.own.map(({ id, state, unread, closed }) => ({ id, state, unread, closed: Boolean(closed) }));
      mine({ state: "reading" });
      expect(now().state.doubts.outgoing).toBeNull();
      expect(own()).toEqual([{ id: "d1", state: "reading", unread: false, closed: false }]);
      mine({ state: "answered", answer: "Blue light scatters most.", by: "ai", name: "Riya", more: true });
      expect(own()).toEqual([{ id: "d1", state: "answered", unread: true, closed: false }]);
      now().readAnswer("d1");
      expect(own()[0].unread).toBe(false);
      now().askAgain("d1");
      now().askAgain("d1"); // once is enough
      await wait(500);
      expect(said("doubt_again")).toEqual([{ type: "doubt_again", doubt_id: "d1" }]);
      now().closeAnswer("d1");
      expect(own()[0].closed).toBe(true);
    });
  });

  describe("when things go wrong", () => {
    it("sends a question until the class has it, always under the same name", async () => {
      await comeIn();
      now().askDoubt("Why?");
      const refs = () => (said("doubt") as { ref: string }[]).map((m) => m.ref);
      const [ref] = refs();
      await wait(5_500);
      expect(now().heard).toBe(true);
      expect(refs()).toEqual([ref, ref, ref]);
      await wait(1_000);
      expect(now().state.doubts.outgoing).toMatchObject({ status: "not_taken", ref });
      await wait(6_000);
      expect(refs()).toHaveLength(3); // told so, and not sent behind their back
      now().tryAgain(ref!);
      expect(refs()).toEqual([ref, ref, ref, ref]);
      hear({ type: "my_doubt", t: Date.now(), id: "d1", text: "Why?", state: "reading", ref } as never);
      await wait(6_000);
      expect(refs()).toHaveLength(4);
      expect(now().state.doubts).toMatchObject({ outgoing: null, own: [{ id: "d1" }] });
    });

    it("holds a question back while nobody hears it, and until the class has said what it has", async () => {
      await comeIn();
      const refs = () => (said("doubt") as { ref: string }[]).map((m) => m.ref);
      line.onTeacherSeat(false);
      now().askDoubt("Why?");
      await wait(20_000);
      expect([refs(), now().heard, now().state.doubts.outgoing?.status]).toEqual([[], false, "sending"]);
      line.onTeacherSeat(true);
      await wait(2_000);
      expect(refs()).toEqual([]);
      snapshot({ t: Date.now(), seq: 100_001, my_questions: [], got: [] });
      expect(refs()).toHaveLength(1);
      await wait(250);
      expect(now().heard).toBe(true);
      // The line goes just as it was sent, for longer than the class may take: that is no failure ...
      room.connected = false;
      line.onReconnecting();
      await wait(10_000);
      expect([refs().length, now().heard, now().state.doubts.outgoing?.status]).toEqual([1, false, "sending"]);
      room.connected = true;
      line.onConnected();
      expect(refs()).toHaveLength(1);
      // ... and what had arrived does not go again.
      const got = refs();
      snapshot({ t: Date.now(), seq: 100_002, my_questions: [{ id: "d1", text: "Why?", state: "reading" }], got });
      await wait(6_000);
      expect(refs()).toHaveLength(1);
      expect(now().state.doubts.outgoing).toBeNull();
      // Not on its way at all: the six seconds do not run.
      room.send = vi.fn(async () => false) as never;
      now().askDoubt("How?");
      await wait(10_000);
      expect(now().state.doubts.outgoing).toMatchObject({ status: "sending", leftAt: null });
    });

    it("sends what is private only to a server that keeps it so", async () => {
      await comeIn(); // an older one
      hear({ type: "my_doubt", text: "", state: "care", say: "Call 112.", t: Date.now(), id: "d1" } as never);
      now().askDoubt("yes", false, "d1");
      await wait(5_000);
      expect(said("doubt")).toEqual([]);
      snapshot({ t: Date.now(), seq: 100_001, my_questions: [], got: [] });
      expect(said("doubt")).toMatchObject([{ text: "yes", about: "d1" }]);
    });

    it("tells the class again that a private message was put away, for as long as the class speaks of it", async () => {
      await comeIn();
      const care = { id: "d1", text: "", state: "care", say: "Call 112." };
      snapshot({ t: Date.now(), seq: 100_001, my_questions: [care], got: [] });
      now().closeAnswer("d1");
      expect(said("doubt_close")).toHaveLength(1);
      await wait(1_000);
      snapshot({ t: Date.now(), seq: 100_002, my_questions: [care], got: [] });
      expect(said("doubt_close")).toHaveLength(2);
      // Written under it, put away before the class had it: that goes with the rest.
      hear({ ...care, type: "my_doubt", t: Date.now(), id: "d2" } as never);
      now().askDoubt("yes", false, "d2");
      const { ref } = said("doubt")[0] as unknown as { ref: string };
      now().closeAnswer("d2");
      hear({ ...care, type: "my_doubt", t: Date.now(), id: "d3", ref } as never);
      expect(said("doubt_close").slice(2)).toEqual([{ type: "doubt_close", doubt_id: "d2", answered: false }, { type: "doubt_close", doubt_id: "d3", answered: false }]);
      expect(now().state.doubts.own.filter((q) => !q.closed)).toEqual([]);
      await wait(1_000);
      snapshot({ t: Date.now(), seq: 100_003, my_questions: [], got: [ref] });
      expect(said("doubt_close")).toHaveLength(4);
      expect(now().state.doubts.own).toEqual([]);
    });

    it("writes on under a private message, and says when it is put away", async () => {
      await comeIn();
      snapshot({ t: Date.now(), seq: 100_001, my_questions: [], got: [] });
      const care = { type: "my_doubt", text: "", state: "care", say: "Call 112." };
      hear({ ...care, t: Date.now(), id: "d1" } as never);
      now().askDoubt("yes", false, "d1");
      await wait();
      const [message] = said("doubt") as unknown as { ref: string }[];
      expect(message).toEqual({ type: "doubt", text: "yes", reply: true, ref: message.ref, about: "d1" });
      expect(now().state.doubts).toMatchObject({ outgoing: null, aside: { about: "d1", status: "sending" } });
      hear({ ...care, t: Date.now(), id: "d2", ref: message.ref, answer: "I am here.", by: "staff", name: "Asha" } as never);
      expect(now().state.doubts.aside).toMatchObject({ status: "sent" });
      now().closeAnswer("d1");
      now().closeAnswer("d2");
      await wait(1_000);
      expect(said("doubt_close")).toEqual([{ type: "doubt_close", doubt_id: "d1", answered: false }, { type: "doubt_close", doubt_id: "d2", answered: true }]);
      snapshot({ t: Date.now() + 1, seq: 100_010, my_questions: [{ id: "d3", text: "", state: "care", say: "Call 112.", folded: true }] });
      expect(now().state.doubts.own.at(-1)).toMatchObject({ id: "d3", folded: true });
      now().openPrivate();
      expect(now().state.doubts.own.at(-1)).toMatchObject({ id: "d3", folded: false });
      await wait(50_000);
      now().keepPrivate(false);
      await wait(100_000);
      expect(now().state.doubts.own.at(-1)).toMatchObject({ id: "d3", folded: false });
      await wait(501_000);
      expect(now().state.doubts.own.at(-1)).toMatchObject({ id: "d3", folded: true });
      now().openPrivate();
      now().keepPrivate(false);
      now().keepPrivate(true); // all of it gone again
      await wait(61_000);
      expect(now().state.doubts.own.at(-1)).toMatchObject({ id: "d3", folded: true });
    });

    it("shows one moment when the teacher's seat goes, and says hello when she is back", async () => {
      await comeIn();
      line.onTeacherSeat(false);
      expect(now().state).toMatchObject({ oneMoment: true, paused: false });
      expect(now().connection).toBe("connected");
      line.onTeacherSeat(true);
      await wait(1_000);
      expect(said("hello").length).toBeGreaterThan(0);
      snapshot({ seq: 100_002, handover: true });
      expect(now().state.oneMoment).toBe(true);
      hear({ type: "control", t: Date.now(), seq: 100_003, paused: false, ending: false, handover: false } as never);
      expect(now().state.oneMoment).toBe(false);
    });

    it("asks whether the class is over when one moment gets long", async () => {
      await comeIn();
      api.status.mockClear();
      line.onTeacherSeat(false);
      await wait(19_000);
      expect(api.status).not.toHaveBeenCalled();
      await wait(12_000);
      expect(api.status.mock.calls.length).toBeGreaterThanOrEqual(1);
      expect(api.status.mock.calls.length).toBeLessThanOrEqual(2);
      expect(now().stage).toBe("in");
      api.status.mockResolvedValue({ ...openDoors, state: "ended", end_reason: "room_down" });
      await wait(10_500);
      expect(now()).toMatchObject({ stage: "over", reportStatus: "ready", state: { oneMoment: false, report: { rank: 1 } } });
      expect(room.leave).toHaveBeenCalled();
    });

    it("is told a class was called off, by its door, when the teacher never said so", async () => {
      await comeIn();
      line.onTeacherSeat(false);
      // called off in the middle: the door has no end reason of its own
      api.status.mockResolvedValue({ ...openDoors, state: "cancelled", given: true });
      api.myReport.mockResolvedValue({ ...reportOf("amit"), end_reason: "cancelled", given: true });
      await wait(42_000);
      expect(now()).toMatchObject({ stage: "over", state: { phase: "ended", ended: { reason: "cancelled", given: true } } });
    });

    it("asks the same when nobody has ever answered in the room", async () => {
      visit.start();
      await wait();
      void now().join();
      await wait();
      api.status.mockClear();
      await wait(19_000);
      expect(api.status).not.toHaveBeenCalled();
      api.status.mockResolvedValue({ ...openDoors, state: "ended", end_reason: "room_down" });
      await wait(3_000);
      expect(now()).toMatchObject({ stage: "over", state: { snapshotSeen: false } });
    });

    it("keeps trying when the room is only busy", async () => {
      api.join.mockRejectedValueOnce(refusal("busy", 503));
      visit.start();
      await wait();
      await now().join();
      expect(now()).toMatchObject({ stage: "ready", problem: "unreachable" });
      void now().join();
      await wait();
      snapshot();
      api.join.mockRejectedValueOnce(refusal("busy", 503));
      room.connected = false;
      line.onLost("dropped");
      await wait(4_000);
      expect(now()).toMatchObject({ stage: "in", connection: "connected" });
    });

    it("comes back with a fresh pass after the line is lost, without marking attendance again", async () => {
      await comeIn();
      ask();
      now().answer({ choice: 1 });
      sent.length = 0;
      room.connected = false;
      line.onLost("dropped");
      expect(now()).toMatchObject({ stage: "in", connection: "reconnecting", state: { question: { answer: { status: "sending" } } } });
      await wait(1_100);
      expect(api.join).toHaveBeenCalledTimes(2);
      expect(now().connection).toBe("connected");
      expect(sent.map((m) => m.type).sort()).toEqual(["answer", "hello"]); // goes out on the new line
      expect(onJoined).toHaveBeenCalledTimes(1);
    });

    it("tries 1, 2, 5, 10, then every 15 seconds, and gives up after about two minutes", async () => {
      await comeIn();
      room.connected = false;
      unreachable = true;
      const tries: number[] = [];
      const from = Date.now();
      api.join.mockImplementation(async () => (tries.push((Date.now() - from) / 1000), pass));
      line.onLost("dropped");
      await wait(150_000);
      expect(tries.slice(0, 6)).toEqual([1, 3, 8, 18, 33, 48]);
      expect(tries.at(-1)).toBeLessThanOrEqual(135);
      expect(now()).toMatchObject({ stage: "in", connection: "lost", problem: "lost" });
      const before = tries.length;
      await wait(60_000);
      expect(tries).toHaveLength(before);
      unreachable = false;
      now().retry();
      await wait();
      expect(now()).toMatchObject({ connection: "connected", problem: null });
    });

    it("shows the ending when the server says the class is over", async () => {
      await comeIn();
      room.connected = false;
      api.join.mockRejectedValue(refusal("ended", 410));
      line.onLost("dropped");
      await wait(1_100);
      expect(now()).toMatchObject({ stage: "over", connection: "idle", reportStatus: "ready" });
      await wait(30_000);
      expect(api.join).toHaveBeenCalledTimes(2);
    });

    it("shows whoever was in the class how it ended, also when it was called off while their line was down", async () => {
      await comeIn();
      room.connected = false;
      line.onLost("dropped");
      now().askDoubt("Why?");
      for (const call of [api.join, api.myReport]) call.mockRejectedValue(refusal("cancelled", 410));
      await wait(1_100);
      expect(now()).toMatchObject({
        stage: "over", connection: "idle", refusal: null, reportStatus: "missing",
        state: { ended: { reason: "cancelled" }, doubts: { outgoing: { status: "not_taken" } } },
      });
      await wait(30_000);
      expect(api.join).toHaveBeenCalledTimes(2);
    });

    it.each([["teaching", true], ["lobby", null]] as const)(
      "says of a class that was called off (%s) while their line was down what it says to whoever was there",
      async (phase, given) => {
        await comeIn();
        snapshot({ seq: 900, phase });
        room.connected = false;
        line.onLost("dropped");
        api.join.mockRejectedValue(refusal("cancelled", 410));
        api.myReport.mockResolvedValue(http.my_report_while_live.body as unknown as MyClassReport); // still being written down
        await wait(1_100);
        // Begun: "ended early", and that their report is on its way. Not begun: only that it was called off.
        expect(now()).toMatchObject({ stage: "over", reportStatus: "loading", state: { ended: { reason: "cancelled", given } } });
        await wait(20_000);
        expect(now()).toMatchObject({ reportStatus: "error", state: { ended: { given } } });
        api.myReport.mockResolvedValue({ ...reportOf("amit"), end_reason: "cancelled", given: true });
        now().retry();
        await wait();
        expect(now()).toMatchObject({ reportStatus: "ready", state: { report: { points: 3715 }, ended: { given: true } } });
      },
    );

    it("says at the door that the class was called off, to whoever was never in it", async () => {
      api.join.mockRejectedValue(refusal("cancelled", 410));
      visit.start();
      await wait();
      await now().join();
      expect(now()).toMatchObject({ stage: "refused", refusal: { reason: "cancelled" } });
    });

    it("does not fight another tab for the seat", async () => {
      await comeIn();
      line.onLost("elsewhere");
      await wait(60_000);
      expect(api.join).toHaveBeenCalledTimes(1);
      expect(now()).toMatchObject({ connection: "lost", problem: "elsewhere" });
    });
  });

  describe("the end", () => {
    const end = () =>
      hear({ type: "ended", t: Date.now(), seq: 3, podium: [], people: 1, questions: 4, reason: "completed" } as never);

    it("stays for the goodbye, then leaves", async () => {
      await comeIn();
      end();
      hear({ type: "report", t: Date.now(), name: "Amit", points: 5, rank: 1, of: 1 } as never);
      expect(now()).toMatchObject({ stage: "over", reportStatus: "ready", state: { report: { points: 5 } } });
      expect(line.isOver()).toBe(true);
      await wait(14_000);
      expect(room.leave).not.toHaveBeenCalled();
      hear({ type: "say", t: Date.now(), seq: 4, text: "Well done, everyone.", index: 0, count: 1, concept_id: null } as never);
      expect(now().state.caption?.text).toBe("Well done, everyone.");
      await wait(1_500);
      expect(room.leave).toHaveBeenCalledTimes(1);
      expect(now()).toMatchObject({ stage: "over", connection: "idle" });
      expect(api.myReport).not.toHaveBeenCalled();
    });

    it("fetches a report that did not come through the room, waiting until it is written", async () => {
      await comeIn();
      api.myReport.mockResolvedValueOnce(http.my_report_while_live.body as unknown as MyClassReport);
      end();
      expect(now().reportStatus).toBe("loading");
      await wait(3_100);
      expect(now().reportStatus).toBe("loading");
      await wait(3_100);
      expect(now()).toMatchObject({ reportStatus: "ready", state: { report: { points: 3715 }, ended: { reason: "completed" } } });
    });

    it("a line that drops during the goodbye is not a problem", async () => {
      await comeIn();
      end();
      line.onLost("dropped");
      await wait(20_000);
      expect(now()).toMatchObject({ stage: "over", connection: "idle", problem: null });
      expect(api.join).toHaveBeenCalledTimes(1);
    });
  });

  describe("the learner's own camera, in a class that asks for one", () => {
    const cameras = () => said("camera");
    const open = { getVideoTracks: () => [{ id: "cam" }] } as unknown as MediaStream;
    const watched = { to: ["u_asha"], every_s: 20, spread_s: 2 };
    beforeEach(() => {
      api.join.mockResolvedValue({ ...pass, class: { ...pass.class, camera: "required", show_names: true } });
    });

    it("says whether it is open, once, and again to a class that meets this seat anew", async () => {
      await comeIn();
      expect(now().details).toMatchObject({ camera: "required", showNames: true });
      now().tellCamera(null, true);
      now().tellCamera(null, true);
      await wait(1_000);
      expect(cameras()).toEqual([{ type: "camera", on: false, ask: true }]);
      expect(now().state.cameraOk).toBe(false);
      hear({ type: "camera_ok", t: Date.now() });
      expect(now().state.cameraOk).toBe(true);
      now().tellCamera(open, false);
      snapshot({ seq: 900, camera_ok: true });
      await wait(1_000);
      expect(cameras().at(-1)).toEqual({ type: "camera", on: true });
      expect(cameras().length).toBeGreaterThan(2);
    });

    it("says nothing and shows nothing where the class asks for none", async () => {
      api.join.mockResolvedValue(pass);
      await comeIn();
      now().tellCamera(open, false);
      hear({ type: "watched", t: Date.now(), seq: 901, ...watched });
      hear({ type: "look", t: Date.now(), id: "L1", on: true, token: "p" });
      await wait(30_000);
      expect([cameras(), said("here"), looks, now().seen]).toEqual([[], [], [], false]);
      expect(room.sendPhoto).not.toHaveBeenCalled();
    });

    it("is seen by whoever runs the class while they look, and by nobody once the class is over", async () => {
      await comeIn();
      now().tellCamera(open, false);
      snapshot({ seq: 900 });
      await wait(1_000);
      expect(said("here")).toEqual([{ type: "here", screen: true, face: null }]);
      hear({ type: "watched", t: Date.now(), seq: 901, ...watched });
      await wait(1_000);
      expect(room.sendPhoto).toHaveBeenCalledWith(["u_asha"], new Uint8Array([1]));
      hear({ type: "look", t: Date.now(), id: "L1", on: true, token: "p" });
      expect(now().seen).toBe(true);
      expect(looks[0]!.send).toHaveBeenCalledWith(expect.objectContaining({ url: pass.room.url, token: "p" }), { id: "cam" }, false);
      // The class moves to another server: nobody can see them until it is back and asks again.
      line.onTeacherSeat(false);
      await wait(300);
      expect([now().seen, looks[0]!.close.mock.calls.length]).toEqual([false, 1]);
      line.onTeacherSeat(true);
      snapshot({ seq: 902, watched });
      const before = vi.mocked(room.sendPhoto!).mock.calls.length;
      await wait(1_000);
      expect(vi.mocked(room.sendPhoto!).mock.calls.length).toBeGreaterThan(before);
      hear({ type: "ended", t: Date.now(), seq: 903, podium: [], people: 1, questions: 0, reason: "completed" });
      const last = vi.mocked(room.sendPhoto!).mock.calls.length;
      await wait(60_000);
      expect(room.sendPhoto).toHaveBeenCalledTimes(last);
    });

    it("keeps the names of who is here", async () => {
      await comeIn();
      expect(now().state.names).toEqual([]);
      hear({ type: "names", t: Date.now(), seq: 901, names: ["Amit Shah", "Bela Rao"] });
      expect(now().state.names).toEqual(["Amit Shah", "Bela Rao"]);
    });
  });

  it("releases everything when it is left or stopped, and can be started again", async () => {
    await comeIn();
    now().leave();
    expect(now().stage).toBe("left");
    expect(room.leave).toHaveBeenCalledTimes(1);
    expect(vi.getTimerCount()).toBe(0);
    visit.stop();
    visit.start();
    await wait();
    expect(now()).toMatchObject({ stage: "ready", state: { snapshotSeen: false } });
    visit.stop();
    expect(vi.getTimerCount()).toBe(0);
  });

  it("lives through the whole recorded class", async () => {
    visit.start();
    await wait();
    void now().join();
    await wait();
    let last = 0;
    for (const [seconds, event] of recording.seats.bela.events as unknown as [number, ClassEvent][]) {
      await wait(Math.max(0, seconds - last) * 1000);
      last = seconds;
      line.onEvent(event);
    }
    expect(now()).toMatchObject({ stage: "over", reportStatus: "ready", state: { report: { points: 100, rank: 3 }, snapshotNeeded: false } });
    expect(now().state.leaderboard.top[0]?.name).toBe("Amit");
  });

  it("keeps the same functions while the state changes", async () => {
    visit.start();
    const { join, face: { mount }, serverNow } = now();
    await wait();
    expect([now().join, now().face.mount, now().serverNow]).toEqual([join, mount, serverNow]);
    expect(Math.abs(serverNow() - openDoors.server_ms)).toBeLessThan(5);
  });
});
