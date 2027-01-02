import { beforeEach, describe, expect, it, vi } from "vitest";

const native = vi.hoisted(() => ({ on: false }));
const info = vi.hoisted(() => vi.fn());
vi.mock("@capacitor/core", () => ({ Capacitor: { isNativePlatform: () => native.on } }));
vi.mock("sonner", () => ({ toast: { info } }));
vi.mock("@/i18n", () => ({ default: { t: (k: string) => k, loadNamespaces: async () => undefined } }));

import { isPastedZoomLink, openClassLink } from "./class-link";

const LINK = "https://us06web.zoom.us/j/1?pwd=a";
const pasted = { link_type: "zoom", session_streaming_service_type: "redirect", meeting_link: LINK };

describe("isPastedZoomLink", () => {
  it("is a Zoom link without a meeting of ours", () => {
    expect(isPastedZoomLink(pasted)).toBe(true);
    expect(isPastedZoomLink({ ...pasted, meeting_link: "", custom_meeting_link: LINK })).toBe(true);
  });
  it("is not a meeting we created, one still being created, an embedded one or another provider", () => {
    expect(isPastedZoomLink({ ...pasted, provider_meeting_id: "9" })).toBe(false);
    expect(isPastedZoomLink({ ...pasted, meeting_link: null })).toBe(false);
    expect(isPastedZoomLink({ ...pasted, session_streaming_service_type: "embed" })).toBe(false);
    expect(isPastedZoomLink({ ...pasted, link_type: "google meet" })).toBe(false);
  });
});

describe("openClassLink", () => {
  beforeEach(() => {
    native.on = false;
    info.mockReset();
  });
  it("opens a tab and cuts it off from this page", async () => {
    const tab = { opener: {} as unknown };
    vi.stubGlobal("window", { open: vi.fn(() => tab) });
    await openClassLink(LINK);
    expect(tab.opener).toBeNull();
    expect(info).not.toHaveBeenCalled();
  });
  it("offers a button when the browser blocked the tab", async () => {
    const open = vi.fn(() => null);
    vi.stubGlobal("window", { open });
    await openClassLink(LINK);
    expect(info).toHaveBeenCalledTimes(1);
    info.mock.calls[0]![1].action.onClick();
    expect(open).toHaveBeenLastCalledWith(LINK, "_blank", "noopener,noreferrer");
  });
  it("uses the app's own opener inside the app", async () => {
    native.on = true;
    vi.stubGlobal("window", {});
    const opener = vi.fn();
    await openClassLink(LINK, opener);
    expect(opener).toHaveBeenCalledWith(LINK);
    expect(info).not.toHaveBeenCalled();
  });
});
