// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { act } from "react";
import { createRoot } from "react-dom/client";

vi.mock("@capacitor/core", () => ({
  Capacitor: { isNativePlatform: () => false, getPlatform: () => "web" },
}));
vi.mock("react-device-detect", () => ({ isIOS: false, isMobileSafari: false }));

const { useExamFocusGuard, BLUR_SETTLE_MS, START_GRACE_MS, SAME_DEPARTURE_MS } =
  await import("./use-exam-focus-guard");
const { EXAM_FOCUS_LOST_EVENT } = await import("@/types/proctoring");

(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;

let hidden = false;
let focused = true;
let fsElement: Element | null = null;
const onViolation = vi.fn((_reason: string) => true);
let guard: ReturnType<typeof useExamFocusGuard>;

function Probe({ enabled }: { enabled: boolean }) {
  guard = useExamFocusGuard({ enabled, onViolation });
  return null;
}

let unmount: () => void = () => undefined;
const mount = (enabled = true) => {
  const root = createRoot(document.createElement("div"));
  act(() => root.render(<Probe enabled={enabled} />));
  unmount = () => act(() => root.unmount());
};

const pastGrace = () => act(() => vi.advanceTimersByTime(START_GRACE_MS + 1));
const nextDeparture = () => act(() => vi.advanceTimersByTime(SAME_DEPARTURE_MS + 1));

const blur = () => act(() => {
  focused = false;
  window.dispatchEvent(new Event("blur"));
});
const focus = () => act(() => {
  focused = true;
  window.dispatchEvent(new Event("focus"));
});
const hide = () => act(() => {
  hidden = true;
  document.dispatchEvent(new Event("visibilitychange"));
});
const show = () => act(() => {
  hidden = false;
  document.dispatchEvent(new Event("visibilitychange"));
});
const setFullscreen = (on: boolean) => act(() => {
  fsElement = on ? document.body : null;
  document.dispatchEvent(new Event("fullscreenchange"));
});

beforeEach(() => {
  vi.useFakeTimers();
  hidden = false;
  focused = true;
  fsElement = document.body;
  onViolation.mockReset();
  onViolation.mockImplementation(() => true);
  Object.defineProperty(document, "hidden", { configurable: true, get: () => hidden });
  Object.defineProperty(document, "fullscreenElement", { configurable: true, get: () => fsElement });
  Object.defineProperty(document, "fullscreenEnabled", { configurable: true, get: () => true });
  vi.spyOn(document, "hasFocus").mockImplementation(() => focused);
});

afterEach(() => {
  unmount();
  vi.restoreAllMocks();
  vi.useRealTimers();
});

describe("useExamFocusGuard", () => {
  it("counts focus lost to another window once it has not come back", () => {
    const seen: string[] = [];
    const listener = (e: Event) => seen.push((e as CustomEvent).detail.reason);
    window.addEventListener(EXAM_FOCUS_LOST_EVENT, listener);
    mount();
    pastGrace();

    blur();
    expect(onViolation).not.toHaveBeenCalled();
    act(() => vi.advanceTimersByTime(BLUR_SETTLE_MS));
    expect(onViolation).toHaveBeenCalledTimes(1);
    expect(onViolation).toHaveBeenCalledWith("window_blur");
    expect(seen).toEqual(["window_blur"]);
    window.removeEventListener(EXAM_FOCUS_LOST_EVENT, listener);
  });

  it("ignores a blur that comes back quickly", () => {
    mount();
    pastGrace();
    blur();
    act(() => vi.advanceTimersByTime(BLUR_SETTLE_MS / 2));
    focus();
    act(() => vi.advanceTimersByTime(BLUR_SETTLE_MS));
    expect(onViolation).not.toHaveBeenCalled();
  });

  it("ignores focus moving into a frame inside the test", () => {
    mount();
    pastGrace();
    act(() => window.dispatchEvent(new Event("blur"))); // document still has focus
    act(() => vi.advanceTimersByTime(BLUR_SETTLE_MS));
    expect(onViolation).not.toHaveBeenCalled();
  });

  it("ignores a native file picker", () => {
    const input = document.createElement("input");
    input.type = "file";
    document.body.appendChild(input);
    input.focus();
    mount();
    pastGrace();
    blur();
    act(() => vi.advanceTimersByTime(BLUR_SETTLE_MS));
    expect(onViolation).not.toHaveBeenCalled();
    input.remove();
  });

  it("counts a tab switch once even though it also blurs", () => {
    mount();
    pastGrace();
    blur();
    hide();
    act(() => vi.advanceTimersByTime(BLUR_SETTLE_MS));
    expect(onViolation).toHaveBeenCalledTimes(1);
    expect(onViolation).toHaveBeenCalledWith("tab_hidden");
  });

  it("counts every new departure after the learner came back", () => {
    mount();
    pastGrace();
    hide();
    show();
    focus();
    nextDeparture();
    blur();
    act(() => vi.advanceTimersByTime(BLUR_SETTLE_MS));
    expect(onViolation).toHaveBeenCalledTimes(2);
  });

  it("counts leaving fullscreen and covers the test until it is back", () => {
    mount();
    pastGrace();
    expect(guard.needsFullscreen).toBe(false);

    setFullscreen(false);
    expect(onViolation).toHaveBeenCalledWith("fullscreen_exit");
    expect(guard.needsFullscreen).toBe(true);

    setFullscreen(true);
    expect(guard.needsFullscreen).toBe(false);
  });

  it("counts Ctrl+Tab out of fullscreen (hidden + exit) as one departure", () => {
    mount();
    pastGrace();
    hide();
    setFullscreen(false);
    expect(onViolation).toHaveBeenCalledTimes(1);
  });

  it("does not count fullscreen dropping while the learner is already away", () => {
    mount();
    pastGrace();
    blur();
    act(() => vi.advanceTimersByTime(BLUR_SETTLE_MS));
    nextDeparture();
    setFullscreen(false);
    expect(onViolation).toHaveBeenCalledTimes(1);
    expect(onViolation).toHaveBeenCalledWith("window_blur");
    expect(guard.needsFullscreen).toBe(true);
  });

  it("logs nothing when the owner declines the strike (paper going in)", () => {
    const seen: string[] = [];
    const listener = (e: Event) => seen.push((e as CustomEvent).detail.reason);
    window.addEventListener(EXAM_FOCUS_LOST_EVENT, listener);
    onViolation.mockImplementation(() => false);
    mount();
    pastGrace();
    setFullscreen(false);
    expect(onViolation).toHaveBeenCalledTimes(1);
    expect(seen).toEqual([]);
    window.removeEventListener(EXAM_FOCUS_LOST_EVENT, listener);
  });

  it("re-reads fullscreen when it switches on", () => {
    mount(false);
    fsElement = null; // left fullscreen while the guard was still off
    unmount();
    mount(true);
    expect(guard.needsFullscreen).toBe(true);
    expect(onViolation).not.toHaveBeenCalled();
  });

  it("covers but does not count a test that opened without fullscreen (reload)", () => {
    fsElement = null;
    mount();
    pastGrace();
    expect(guard.needsFullscreen).toBe(true);
    expect(onViolation).not.toHaveBeenCalled();
  });

  it("stops requiring fullscreen when the browser refuses it", async () => {
    fsElement = null;
    const request = vi.fn(() => Promise.reject(new Error("denied")));
    Object.defineProperty(document.body, "requestFullscreen", { configurable: true, value: request });
    mount();
    expect(guard.needsFullscreen).toBe(true);
    await act(async () => {
      guard.enterFullscreen();
      await Promise.resolve();
    });
    expect(request).toHaveBeenCalled();
    expect(guard.needsFullscreen).toBe(false);
    delete (document.body as { requestFullscreen?: unknown }).requestFullscreen;
  });

  it("does nothing in the settling window or when off", () => {
    mount();
    hide();
    expect(onViolation).not.toHaveBeenCalled();
    unmount();

    fsElement = null;
    mount(false);
    pastGrace();
    hide();
    blur();
    act(() => vi.advanceTimersByTime(BLUR_SETTLE_MS));
    expect(onViolation).not.toHaveBeenCalled();
    expect(guard.needsFullscreen).toBe(false);
  });
});
