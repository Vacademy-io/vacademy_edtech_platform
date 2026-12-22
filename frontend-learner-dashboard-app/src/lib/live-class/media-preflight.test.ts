import { afterEach, describe, expect, it, vi } from "vitest";

vi.mock("@capacitor/core", () => ({
  Capacitor: { isNativePlatform: () => false },
}));

import { blockedMediaDevices, detectBrowser } from "./media-preflight";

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
