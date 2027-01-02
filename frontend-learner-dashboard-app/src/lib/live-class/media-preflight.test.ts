import { afterEach, describe, expect, it, vi } from "vitest";

vi.mock("@capacitor/core", () => ({
  Capacitor: { isNativePlatform: () => false },
}));

import { blockedMediaDevices, detectBrowser, detectOs, probeMediaDevices } from "./media-preflight";

const UA = {
  edge: "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36 Edg/131.0.0.0",
  chrome: "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
  firefox: "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:133.0) Gecko/20100101 Firefox/133.0",
  safari: "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Safari/605.1.15",
};

function stubNavigator(ua: string, states?: Record<string, PermissionState> | "throws") {
  vi.stubGlobal("window", {});
  vi.stubGlobal("navigator", {
    userAgent: ua,
    permissions:
      states === undefined
        ? undefined
        : {
            query: async ({ name }: { name: string }) => {
              if (states === "throws") throw new TypeError("unsupported");
              return { state: states[name] ?? "prompt", addEventListener() {}, removeEventListener() {} };
            },
          },
  });
}

afterEach(() => vi.unstubAllGlobals());

describe("detectBrowser", () => {
  it.each(Object.entries(UA))("detects %s", (kind, ua) => {
    stubNavigator(ua);
    expect(detectBrowser()).toBe(kind);
  });
});

describe("blockedMediaDevices", () => {
  it("lists only denied devices", async () => {
    stubNavigator(UA.edge, { camera: "denied", microphone: "granted" });
    expect(await blockedMediaDevices()).toEqual(["camera"]);
  });

  it("treats prompt as fine", async () => {
    stubNavigator(UA.edge, { camera: "prompt", microphone: "prompt" });
    expect(await blockedMediaDevices()).toEqual([]);
  });

  it("never blocks when the browser can't answer", async () => {
    stubNavigator(UA.firefox, "throws");
    expect(await blockedMediaDevices()).toEqual([]);
    stubNavigator(UA.safari);
    expect(await blockedMediaDevices()).toEqual([]);
  });
});

type Failure = { name: string; message?: string };

function stubDevices(
  states: Record<string, PermissionState>,
  outcome: Partial<Record<"audio" | "video", Failure | "hang">>,
  extra: { userAgent?: string; maxTouchPoints?: number } = {}
) {
  const stopped: string[] = [];
  const getUserMedia = vi.fn((c: MediaStreamConstraints) => {
    const kind = c.video ? "video" : "audio";
    const result = outcome[kind];
    if (result === "hang") return new Promise<never>(() => undefined);
    if (result) {
      return Promise.reject(Object.assign(new Error(result.message ?? result.name), { name: result.name }));
    }
    return Promise.resolve({ getTracks: () => [{ stop: () => stopped.push(kind) }] });
  });
  vi.stubGlobal("window", {});
  vi.stubGlobal("navigator", {
    userAgent: extra.userAgent ?? UA.chrome,
    maxTouchPoints: extra.maxTouchPoints ?? 0,
    permissions: {
      query: async ({ name }: { name: string }) => ({
        state: states[name] ?? "prompt",
        addEventListener() {},
        removeEventListener() {},
      }),
    },
    mediaDevices: { getUserMedia },
  });
  return { getUserMedia, stopped };
}

const BOTH: Record<string, PermissionState> = { camera: "granted", microphone: "granted" };

describe("probeMediaDevices", () => {
  it("never opens a device the site was not allowed yet (no prompt of its own)", async () => {
    const { getUserMedia } = stubDevices({ camera: "prompt", microphone: "prompt" }, {});
    expect(await probeMediaDevices()).toBeNull();
    expect(getUserMedia).not.toHaveBeenCalled();
  });

  it("is fine when both devices open, and releases them at once", async () => {
    const { stopped } = stubDevices(BOTH, {});
    expect(await probeMediaDevices()).toBeNull();
    expect(stopped.sort()).toEqual(["audio", "video"]);
  });

  it("reports a computer-level block when the browser says so", async () => {
    stubDevices(BOTH, { video: { name: "NotAllowedError", message: "Permission denied by system" } });
    expect(await probeMediaDevices()).toEqual({ reason: "osBlocked", devices: ["camera"] });
  });

  it("does not guess a block from a refusal without a reason (Safari)", async () => {
    stubDevices(BOTH, { video: { name: "NotAllowedError", message: "The request is not allowed" } });
    expect(await probeMediaDevices()).toBeNull();
  });

  it("reports a device that cannot be started (another app has it)", async () => {
    stubDevices(BOTH, { audio: { name: "NotReadableError" } });
    expect(await probeMediaDevices()).toEqual({ reason: "inUse", devices: ["microphone"] });
  });

  it("lists every device with the same problem, and a block before one in use", async () => {
    stubDevices(BOTH, { audio: { name: "NotReadableError" }, video: { name: "NotReadableError" } });
    expect(await probeMediaDevices()).toEqual({ reason: "inUse", devices: ["camera", "microphone"] });
    stubDevices(BOTH, {
      audio: { name: "NotReadableError" },
      video: { name: "NotAllowedError", message: "Permission denied by system" },
    });
    expect(await probeMediaDevices()).toEqual({ reason: "osBlocked", devices: ["camera"] });
  });

  it("lets a learner without a camera join as before", async () => {
    stubDevices(BOTH, { video: { name: "NotFoundError" } });
    expect(await probeMediaDevices()).toBeNull();
  });

  it("does not stop the class on an error it does not understand", async () => {
    stubDevices({ camera: "granted", microphone: "denied" }, { video: { name: "SomethingNew" } });
    expect(await probeMediaDevices()).toBeNull();
  });

  it("does not hold the class up when a device never answers", async () => {
    vi.useFakeTimers();
    try {
      stubDevices(BOTH, { audio: "hang" });
      const result = probeMediaDevices();
      await vi.advanceTimersByTimeAsync(5_000);
      expect(await result).toBeNull();
    } finally {
      vi.useRealTimers();
    }
  });
});

describe("detectOs", () => {
  it("tells Mac, Windows and an iPad apart", () => {
    stubDevices({}, {}, { userAgent: UA.safari, maxTouchPoints: 0 });
    expect(detectOs()).toBe("mac");
    stubDevices({}, {}, { userAgent: UA.safari, maxTouchPoints: 5 });
    expect(detectOs()).toBe("other");
    stubDevices({}, {}, { userAgent: UA.edge });
    expect(detectOs()).toBe("windows");
  });
});
