import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import recording from "./__fixtures__/class-events.json";
import { ClassRefusedError, type AiClassApi } from "./api";
import type { ClassMeeting } from "./controller";
import { keepListening } from "./listener";
import type { ClassEvent, ClassJoin, ClassOutgoing, ClassStatus } from "./protocol";
import type { ClassRoomEvents } from "./room";
import { ClassVisit, type VisitRoom } from "./visit";

vi.mock("@/lib/auth/axiosInstance", () => ({ default: {} }));
vi.mock("@/constants/urls", () => ({ AI_SERVICE_BASE_URL: "https://x.test/ai-service" }));
vi.stubGlobal("MediaRecorder", class {});
vi.stubGlobal("MediaStream", class {});

const doors = { ...(recording.http.status_doors_open.body as unknown as ClassStatus), role: "assistant" as const, host: "bbb" as const, led: true, open: true };
const joined = recording.http.join.body as unknown as ClassJoin;
const pass: ClassJoin = { ...joined, role: "assistant", class: { ...joined.class, host: "bbb", led: true, open: true } };
const ME = pass.identity;

describe("staff in a class given inside a meeting", () => {
  let line: ClassRoomEvents;
  let sent: ClassOutgoing[];
  let room: VisitRoom & { publish: ReturnType<typeof vi.fn>; shareScreen: ReturnType<typeof vi.fn>; connected: boolean };
  let visit: ClassVisit;
  let seq: number;
  let api: { [call in "status" | "join"]: ReturnType<typeof vi.fn> };
  let word: ClassMeeting;
  let told: () => void;
  let unsubscribed: number;
  let mics: { stop: ReturnType<typeof vi.fn>; readyState: string }[];
  let openMic: ReturnType<typeof vi.fn>;
  let heard: (MediaStreamTrack | null)[];

  const wait = (ms = 0) => vi.advanceTimersByTimeAsync(ms);
  const now = () => visit.get();
  const hear = (event: object) => line.onEvent(event as ClassEvent);
  const say = (next: Partial<typeof word>) => {
    word = { ...word, ...next };
    told();
  };
  const control = (over: object = {}) => hear({ type: "control", t: Date.now(), seq: seq++, paused: false, ending: false, ...over });
  const controls = () => sent.flatMap((m) => (m.type === "control" ? [{ ...m, type: undefined }] : []));
  const comeIn = async (over: object = {}, keepSent = false) => {
    visit.start();
    await wait();
    void now().join();
    await wait();
    hear({
      ...(recording.seats.amit.events.find(([, e]) => (e as { type: string }).type === "snapshot")![1] as object),
      t: Date.now(), server_ms: Date.now(), phase: "teaching", staff: true, assistant: true, seq: seq++, led: true, ...over,
    });
    if (!keepSent) sent.length = 0;
  };
  const listening = () => heard.at(-1) ?? null;

  beforeEach(() => {
    vi.useFakeTimers({ now: doors.server_ms });
    vi.spyOn(Math, "random").mockReturnValue(0);
    keepListening("s1", false);
    [sent, seq, word, told, unsubscribed, mics, heard] = [[], 50, { mic: false, sharing: false, visible: true, main: false, lent: false, closable: false, hand: null, backdrop: null }, () => undefined, 0, [], []];
    openMic = vi.fn(async () => {
      const track = { readyState: "live", stop: vi.fn(() => void (track.readyState = "ended")) };
      mics.push(track);
      return track as unknown as MediaStreamTrack;
    });
    api = { status: vi.fn(async () => doors), join: vi.fn(async () => pass) };
    const calls = {
      ...api, myReport: vi.fn(async () => Promise.reject(new Error("none"))),
      speechToText: vi.fn(async () => Promise.reject(new Error("none"))), listen: vi.fn(async () => "so force is mass times acceleration"),
    } as unknown as AiClassApi;
    visit = new ClassVisit({
      scheduleId: "s1", api: calls,
      meeting: { now: () => word, subscribe: (listener) => ((told = listener), () => void (unsubscribed += 1)), openMic: openMic as never },
      makeListener: () => ({ hear: (track) => void (track !== listening() && heard.push(track)), close: () => void heard.push(null) }),
      makeRoom: (events) => {
        line = events;
        room = {
          prepare: vi.fn(), setPlayer: vi.fn(), unblockSound: vi.fn(async () => undefined), connected: false,
          connect: vi.fn(async () => {
            room.connected = true;
            line.onConnected();
            line.onTeacherSeat(true);
          }),
          send: vi.fn(async (m: ClassOutgoing) => (sent.push(m), true)), leave: vi.fn(async () => void (room.connected = false)),
          publish: vi.fn(async () => ({ mic: false, camera: false, screen: false, problem: "mic" })), shareScreen: vi.fn(), setSpeaker: vi.fn(),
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

  it("knows what kind of class it is, and how this person stands in the meeting", async () => {
    await comeIn();
    expect(now().details).toMatchObject({ led: true, bare: true });
    expect(now().meeting).toEqual({ mic: false, sharing: false, visible: true, main: false, lent: false, closable: false, hand: null, backdrop: null });
    say({ mic: true, sharing: true });
    expect(now().meeting).toEqual({ mic: true, sharing: true, visible: true, main: false, lent: false, closable: false, hand: null, backdrop: null });
    visit.stop();
    expect(unsubscribed).toBe(1);
  });

  it.each(["off", "no_lesson", "credits"])("asks again by itself, now and then, after a refusal that staff can put right (%s)", async (reason) => {
    api.join.mockRejectedValue(new ClassRefusedError({ reason } as never, 409));
    visit.start();
    await wait();
    void now().join();
    await wait();
    expect(now()).toMatchObject({ stage: "refused", refusal: { reason } });
    const asked = api.status.mock.calls.length;
    await wait(45_000);
    expect(api.status.mock.calls.length).toBe(asked);
    await wait(30_000);
    expect(api.status.mock.calls.length).toBe(asked + 1);
    expect(now().stage).toBe("ready"); // the page comes in by itself from here
  });

  it("does not ask again where the answer will be the same", async () => {
    api.join.mockRejectedValue(new ClassRefusedError({ reason: "not_yours" } as never, 403));
    visit.start();
    await wait();
    void now().join();
    await wait();
    const asked = api.status.mock.calls.length;
    await wait(300_000);
    expect(api.status.mock.calls.length).toBe(asked);
    expect(now().stage).toBe("refused");
  });

  it("takes the class over and hands it back without ever sending sound, camera or screen from here", async () => {
    await comeIn({ led: false });
    await now().assist.takeFloor(true);
    await wait();
    expect(controls()).toEqual([{ action: "take_floor", camera: false }]);
    control({ speaker: { identity: ME, name: "Asha", camera: false } });
    await wait();
    expect(now().assist).toMatchObject({ floor: "mine", problem: null, comesBack: false });
    await now().assist.setCamera(true);
    await now().assist.setScreen(true);
    line.onConnected(); // the line came back while they had the class
    now().assist.giveBack();
    control({ speaker: null });
    await wait(20_000);
    expect(controls().at(-1)).toEqual({ action: "give_back" });
    expect(now().assist.floor).toBe("none");
    expect(room.publish).not.toHaveBeenCalled();
    expect(room.shareScreen).not.toHaveBeenCalled();
  });

  it("keeps the class for whoever took it over when their page is opened again", async () => {
    // The class still names them (they are speaking in the meeting), and this page has only just come in.
    await comeIn({ led: false, speaker: { identity: ME, name: "Asha", camera: false } }, true);
    await wait();
    expect(now().assist.floor).toBe("mine");
    expect(controls()).toEqual([]); // nothing is handed back for them
    now().assist.giveBack();
    await wait();
    expect(controls()).toEqual([{ action: "give_back" }]);
    expect(now().assist.floor).toBe("none"); // and it is not taken again while the class still names them
    control({ speaker: null });
    await wait();
    expect(now().assist.floor).toBe("none");
  });

  it("listens only when asked to, while their microphone is on in the meeting, and lets it go the moment it is off", async () => {
    await comeIn();
    say({ mic: true });
    await wait(5_000);
    expect(openMic).not.toHaveBeenCalled(); // nobody let her listen

    now().assist.setSuggest(true);
    await wait(500);
    expect(openMic).toHaveBeenCalledTimes(1);
    expect(listening()).toBe(mics[0]);

    say({ mic: false });
    expect(listening()).toBeNull();
    expect(mics[0]!.stop).toHaveBeenCalled();
    await wait(5_000);
    expect(openMic).toHaveBeenCalledTimes(1);

    say({ mic: true });
    await wait(500);
    expect(listening()).toBe(mics[1]);
    // The AI teacher is the one speaking: this is not their teaching.
    control({ led: true, call: { what: "step", title: "Units", on: true } });
    await wait(500);
    expect(listening()).toBeNull();
    expect(mics[1]!.stop).toHaveBeenCalled();
    control({ led: true, call: null });
    await wait(500);
    expect(listening()).toBe(mics[2]);
    now().assist.setSuggest(false);
    expect(mics[2]!.stop).toHaveBeenCalled();
  });

  it("where the AI teacher leads, it listens only while they have the class", async () => {
    await comeIn({ led: false });
    say({ mic: true });
    now().assist.setSuggest(true);
    await wait(1_000);
    expect(openMic).not.toHaveBeenCalled();
    await now().assist.takeFloor(false);
    control({ speaker: { identity: ME, name: "Asha", camera: false } });
    await wait(1_000);
    expect(listening()).toBe(mics[0]);
  });

  it("lets a microphone go that opened too late, and when the page goes away", async () => {
    await comeIn();
    let give: (track: unknown) => void = () => undefined;
    openMic.mockImplementationOnce(() => new Promise((resolve) => (give = resolve)));
    say({ mic: true });
    now().assist.setSuggest(true);
    await wait(500);
    say({ mic: false }); // off again before the browser gave it
    const late = { readyState: "live", stop: vi.fn() };
    give(late);
    await wait(500);
    expect(late.stop).toHaveBeenCalled();
    expect(listening()).toBeNull();

    say({ mic: true });
    await wait(500);
    expect(listening()).toBe(mics[0]);
    visit.stop();
    expect(mics[0]!.stop).toHaveBeenCalled();
  });

  it("says so when the browser gives no microphone, and does not ask again and again", async () => {
    await comeIn();
    openMic.mockResolvedValue(null);
    say({ mic: true });
    now().assist.setSuggest(true);
    await wait(10_000);
    expect(openMic).toHaveBeenCalledTimes(1);
    expect(now().assist.suggest).toMatchObject({ on: false, problem: "unavailable" });
  });
});
