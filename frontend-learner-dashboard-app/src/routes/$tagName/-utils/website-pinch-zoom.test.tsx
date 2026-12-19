// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import React, { act } from "react";
import { createRoot, type Root } from "react-dom/client";

const native = vi.hoisted(() => ({ value: false }));
vi.mock("@capacitor/core", () => ({ Capacitor: { isNativePlatform: () => native.value } }));

import { useWebsitePinchZoom } from "./website-pinch-zoom";

declare global {
  var IS_REACT_ACT_ENVIRONMENT: boolean;
}
globalThis.IS_REACT_ACT_ENVIRONMENT = true;

const LOCKED =
  "width=device-width, initial-scale=1.0, maximum-scale=1, user-scalable=no, viewport-fit=cover";
const OPEN = "width=device-width, initial-scale=1.0, viewport-fit=cover";
const ANDROID = "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 Chrome/130.0 Mobile Safari/537.36";
const IPHONE = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 Version/18.0 Mobile/15E148 Safari/604.1";
const IPAD_AS_MAC = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 Version/18.0 Safari/605.1.15";

const device = (userAgent: string, platform = "Linux", maxTouchPoints = 5) => {
  for (const [key, value] of Object.entries({ userAgent, platform, maxTouchPoints })) {
    Object.defineProperty(window.navigator, key, { value, configurable: true });
  }
};
const viewport = () => document.querySelector('meta[name="viewport"]')!.getAttribute("content");
const Page = ({ active }: { active?: boolean }) => {
  useWebsitePinchZoom(active);
  return null;
};

let root: Root;
const render = (node: React.ReactNode) => act(() => root.render(node));

beforeEach(() => {
  root = createRoot(document.createElement("div"));
  native.value = false;
  document.head.innerHTML = `<meta name="viewport" content="${LOCKED}" />`;
});
afterEach(() => {
  act(() => root.unmount());
  document.head.innerHTML = "";
});

describe("useWebsitePinchZoom", () => {
  it("unlocks zoom while a website page is open and locks it again on leaving", () => {
    device(ANDROID);
    render(<Page />);
    expect(viewport()).toBe(OPEN);
    render(null);
    expect(viewport()).toBe(LOCKED);
  });

  it("stays unlocked when one website page replaces another", () => {
    device(ANDROID);
    render(<Page key="home" />);
    render(<Page key="blog" />);
    expect(viewport()).toBe(OPEN);
  });

  it("leaves a course page inside the learner app alone", () => {
    device(ANDROID);
    render(<Page active={false} />);
    expect(viewport()).toBe(LOCKED);
  });

  it("leaves iPhone and iPad alone", () => {
    device(IPHONE, "iPhone");
    render(<Page />);
    expect(viewport()).toBe(LOCKED);
    render(null);
    device(IPAD_AS_MAC, "MacIntel", 5);
    render(<Page />);
    expect(viewport()).toBe(LOCKED);
  });

  it("works on a Mac without a touch screen, and leaves the native apps alone", () => {
    device(IPAD_AS_MAC, "MacIntel", 0);
    render(<Page />);
    expect(viewport()).toBe(OPEN);
    render(null);
    native.value = true;
    device(ANDROID);
    render(<Page />);
    expect(viewport()).toBe(LOCKED);
  });
});
