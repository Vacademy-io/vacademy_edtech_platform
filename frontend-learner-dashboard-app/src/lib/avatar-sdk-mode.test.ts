import { beforeEach, describe, expect, it, vi } from "vitest";

const load = async () => {
  vi.resetModules(); // a new page load
  return import("./avatar-sdk-mode");
};

describe("avatar SDK mode", () => {
  beforeEach(() => {
    const kept = new Map<string, string>();
    vi.stubGlobal("sessionStorage", { getItem: (k: string) => kept.get(k) ?? null, setItem: (k: string, v: string) => void kept.set(k, v) });
  });

  it("lets the first one in, and the same one again", async () => {
    const m = await load();
    const reload = vi.fn();
    expect(m.freeAvatarSdkMode("rtc", reload)).toBe("ok");
    expect(m.claimAvatarSdkMode("direct", reload)).toBe("ok");
    expect(m.claimAvatarSdkMode("direct", reload)).toBe("ok");
    expect(m.avatarSdkModeClashes("rtc")).toBe(true);
    expect(reload).not.toHaveBeenCalled();
  });

  it("reloads once for the other mode, never in a loop", async () => {
    const reload = vi.fn();
    const first = await load();
    first.claimAvatarSdkMode("direct", reload);
    expect(first.freeAvatarSdkMode("rtc", reload)).toBe("reloading");
    expect(reload).toHaveBeenCalledTimes(1);
    const second = await load(); // the page after the reload
    expect(second.claimAvatarSdkMode("rtc", reload)).toBe("ok");
    expect(second.claimAvatarSdkMode("direct", reload)).toBe("blocked");
    expect(reload).toHaveBeenCalledTimes(1);
  });
});
