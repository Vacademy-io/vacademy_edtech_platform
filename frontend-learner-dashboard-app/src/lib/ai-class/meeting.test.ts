import { describe, expect, it, vi } from "vitest";

import { createHostedApi } from "./api";
import { FROM_MEETING, FROM_PAGE, linkToMeeting } from "./meeting";

vi.mock("@/lib/auth/axiosInstance", () => ({ default: {} }));
vi.mock("@/constants/urls", () => ({ AI_SERVICE_BASE_URL: "https://x.test/ai-service" }));

type Hear = (event: { source: unknown; data: unknown }) => void;

function inMeeting() {
  const ears = new Set<Hear>();
  const around = { postMessage: vi.fn() };
  const page = {
    parent: around,
    addEventListener: (_: string, ear: Hear) => ears.add(ear), removeEventListener: (_: string, ear: Hear) => ears.delete(ear),
  };
  const link = linkToMeeting(page as unknown as Window);
  return { link, around, ears, say: (data: unknown, source: unknown = around) => ears.forEach((ear) => ear({ source, data })) };
}

describe("the meeting around a class page", () => {
  it("is believed about the microphone, the shared screen, the raised hand and what is in view, and nobody else is", () => {
    const { link, say } = inMeeting();
    const close = link.open();
    const listener = vi.fn();
    link.subscribe(listener);
    const nothing = { mic: false, sharing: false, visible: false, main: false, lent: false, closable: false, hand: null, backdrop: null };
    expect(link.now()).toEqual(nothing);
    say({ from: FROM_MEETING, mic: true, sharing: false }, { other: "window" });
    say({ from: "somebody", mic: true });
    say("mic");
    say(null);
    expect(listener).not.toHaveBeenCalled();
    say({ from: FROM_MEETING, mic: true, sharing: "yes" });
    expect(link.now()).toEqual({ ...nothing, mic: true });
    say({ from: FROM_MEETING, mic: true, sharing: false }); // the same again: nobody is woken
    expect(listener).toHaveBeenCalledTimes(1);
    say({ from: FROM_MEETING, mic: false, sharing: false, visible: true, main: true, lent: true, closable: true });
    expect(link.now()).toEqual({ ...nothing, visible: true, main: true, lent: true, closable: true });
    for (const hand of [true, false]) {
      say({ from: FROM_MEETING, hand });
      expect(link.now()).toEqual({ ...nothing, hand });
    }
    say({ from: FROM_MEETING, hand: "up" }); // it does not tell
    expect(link.now()).toEqual(nothing);
    say({ from: FROM_MEETING, visible: true });
    close();
    say({ from: FROM_MEETING, visible: false });
    expect(link.now().visible).toBe(true);
  });

  it("lends the page its colour, when it is one that white words can be read on", () => {
    const { link, say } = inMeeting();
    link.open();
    const at = (backdrop: unknown) => {
      say({ from: FROM_MEETING, backdrop });
      return link.now().backdrop;
    };
    for (const dark of ["rgb(6, 23, 42)", "rgb(0, 0, 0)", "rgb(120, 40, 60)"]) expect(at(dark)).toBe(dark);
    for (const other of ["rgb(255, 255, 255)", "rgb(120, 120, 120)", "rgba(6, 23, 42, 0.5)", "url(x)", "rgb(6, 23, 42); color: red", "navy", 6, null]) {
      expect(at(other)).toBeNull();
    }
  });

  it("is told how the page stands, once for each change, and nothing about anybody", () => {
    const { link, around } = inMeeting();
    const quiet = { stage: "in", aside: false, staged: false, wanted: null, waiting: 0, done: false } as const;
    link.tell(quiet);
    link.tell({ ...quiet });
    link.tell({ stage: "in", aside: true, staged: false, wanted: "question r1", waiting: 2, done: false });
    expect(around.postMessage.mock.calls).toEqual([
      [{ from: FROM_PAGE, ...quiet }, "*"], [{ from: FROM_PAGE, stage: "in", aside: true, staged: false, wanted: "question r1", waiting: 2, done: false }, "*"],
    ]);
  });

  it("is told each time that somebody wants the page closed", () => {
    const { link, around } = inMeeting();
    link.close();
    link.close();
    expect(around.postMessage.mock.calls).toEqual([[{ from: FROM_PAGE, close: true }, "*"], [{ from: FROM_PAGE, close: true }, "*"]]);
  });

  it("is told each time that she has called somebody whose hand is up there", () => {
    const { link, around } = inMeeting();
    link.lowerHand();
    link.lowerHand();
    expect(around.postMessage.mock.calls).toEqual([[{ from: FROM_PAGE, lower: true }, "*"], [{ from: FROM_PAGE, lower: true }, "*"]]);
  });

  it("is not there when the page is opened by itself", () => {
    const page = { addEventListener: vi.fn(), removeEventListener: vi.fn() } as unknown as Window & { parent: unknown };
    page.parent = page;
    const link = linkToMeeting(page);
    link.open();
    expect(() => link.tell({ stage: "in", aside: false, staged: false, wanted: null, waiting: 0, done: false })).not.toThrow();
    expect(() => link.close()).not.toThrow();
    expect(() => link.lowerHand()).not.toThrow();
    expect(link.now().mic).toBe(false);
  });
});

describe("the calls of a class inside a meeting", () => {
  it("carry the ticket and the name of this browser, each to its own address", async () => {
    const post = vi.fn<(url: string, body: unknown) => Promise<unknown>>(async () => ({ data: { transcript: " so force " } }));
    const api = createHostedApi("tick", { post } as never, "this-browser");
    await api.status("s");
    await api.join("s");
    await api.myReport("s");
    await api.replay!("s");
    await api.speechToText("s", new Blob(["x"], { type: "audio/webm" }));
    expect(await api.listen!(new Blob(["x"], { type: "audio/webm" }))).toBe("so force");
    await api.classSummary!("s");
    const base = "https://x.test/ai-service/tutor-class/v1/";
    expect(post.mock.calls.map(([url]) => url)).toEqual(
      ["hosted/status", "hosted/join", "hosted/my-report", "hosted/replay", "hosted/speech-to-text", "assist/listen", "assist/report"].map((c) => base + c),
    );
    for (const [url, body] of post.mock.calls) {
      const said = body instanceof FormData ? { ticket: body.get("ticket"), device: body.get("device") ?? undefined } : (body as object);
      expect(said).toMatchObject(url.includes("/hosted/") ? { ticket: "tick", device: "this-browser" } : { ticket: "tick" });
    }
  });
});
