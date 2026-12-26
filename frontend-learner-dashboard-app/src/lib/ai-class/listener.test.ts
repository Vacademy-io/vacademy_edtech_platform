import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { ClassRefusedError, ClassRequestError } from "./api";
import { CLIP_MS, Listener, type ListenProblem } from "./listener";

vi.mock("@/lib/auth/axiosInstance", () => ({ default: {} }));
vi.mock("@/constants/urls", () => ({ AI_SERVICE_BASE_URL: "https://x.test/ai-service" }));

/** A recorder that gives one chunk when it is stopped, as a browser does. */
class FakeRecorder {
  static all: FakeRecorder[] = [];
  static isTypeSupported = (type: string) => type === "audio/mp4";
  state = "inactive";
  mimeType: string;
  ondataavailable: ((e: { data: Blob }) => void) | null = null;
  onstop: (() => void) | null = null;
  constructor(readonly stream: { tracks: unknown[] }, options: { mimeType?: string }) {
    this.mimeType = options.mimeType ?? "";
    FakeRecorder.all.push(this);
  }
  start() {
    this.state = "recording";
  }
  stop() {
    this.state = "inactive";
    this.ondataavailable?.({ data: new Blob(["sound"]) });
    this.onstop?.();
  }
}
const track = () => ({ readyState: "live" }) as unknown as MediaStreamTrack;

describe("listening to an assistant", () => {
  let read: ReturnType<typeof vi.fn<(b: Blob) => Promise<string>>>;
  let words: string[];
  let problems: (ListenProblem | null)[];
  let listener: Listener;
  const wait = (ms: number) => vi.advanceTimersByTimeAsync(ms);

  beforeEach(() => {
    vi.useFakeTimers();
    FakeRecorder.all = [];
    vi.stubGlobal("MediaRecorder", FakeRecorder);
    vi.stubGlobal("MediaStream", class { constructor(readonly tracks: unknown[]) {} });
    read = vi.fn(async () => "a push is a force");
    words = [];
    problems = [];
    listener = new Listener({ read, onWords: (w) => words.push(w), onProblem: (p) => problems.push(p) });
  });
  afterEach(() => {
    listener.close();
    vi.unstubAllGlobals();
    vi.useRealTimers();
  });

  it("cuts the sound into clips that are whole files, and reads the last one when they stop", async () => {
    const mine = track();
    listener.hear(mine);
    listener.hear(mine); // the same sound: nothing starts again
    await wait(CLIP_MS * 2);
    expect(FakeRecorder.all).toHaveLength(3);
    expect(read).toHaveBeenCalledTimes(2);
    expect(read.mock.calls[0]?.[0].type).toBe("audio/mp4");
    await wait(5_000);
    listener.hear(null);
    await wait(CLIP_MS * 2);
    expect(read).toHaveBeenCalledTimes(3);
    expect(FakeRecorder.all).toHaveLength(3);
    expect(words).toHaveLength(3);
  });

  it("reads nothing of a moment's sound, and nothing at all once closed", async () => {
    listener.hear(track());
    await wait(500);
    listener.hear(null);
    listener.hear(track());
    await wait(10_000);
    listener.close();
    await wait(CLIP_MS);
    expect(read).not.toHaveBeenCalled();
  });

  it("says so when it does not get through, goes on trying, and stops when it is told no for good", async () => {
    read.mockRejectedValue(new ClassRequestError(null));
    listener.hear(track());
    await wait(CLIP_MS * 3);
    expect(problems).toEqual(["failing"]);
    read.mockResolvedValue("");
    await wait(CLIP_MS);
    expect(problems).toEqual(["failing", null]);
    expect(words).toEqual([]);
    read.mockRejectedValue(new ClassRefusedError({ reason: "voice_busy" }, 429));
    await wait(CLIP_MS);
    read.mockRejectedValue(new ClassRequestError(422, "Not in this language."));
    await wait(CLIP_MS);
    expect(problems).toEqual(["failing", null, "unavailable"]);
    const before = read.mock.calls.length;
    await wait(CLIP_MS * 3);
    expect(read).toHaveBeenCalledTimes(before);
  });
});
