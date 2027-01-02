import { beforeEach, describe, expect, it, vi } from "vitest";

import { cameraConstraints, chooseDevices, deviceChoice, forgetDeviceChoice, looksAway, micConstraints, onDeviceChoice } from "./devices";
import { LineWatch, WEAK_AFTER_MS, WELL_AFTER_MS } from "./signal";

const store = new Map<string, string>();

describe("the devices a person chose", () => {
  beforeEach(() => {
    store.clear();
    vi.stubGlobal("localStorage", { getItem: (k: string) => store.get(k) ?? null, setItem: (k: string, v: string) => void store.set(k, v) });
    forgetDeviceChoice();
  });

  it("are kept on the device, told once per change, and asked for as a wish", () => {
    const told = vi.fn();
    const stop = onDeviceChoice(told);
    expect(micConstraints(deviceChoice())).toEqual({ channelCount: 1, echoCancellation: true, noiseSuppression: true, autoGainControl: true });
    expect(cameraConstraints(deviceChoice())).toEqual({ facingMode: "user" });
    chooseDevices({ micId: "usb", studioSound: true, cameraId: "cam" });
    chooseDevices({ micId: "usb" });
    expect(told).toHaveBeenCalledTimes(1);
    stop();
    forgetDeviceChoice(); // the page is opened again
    expect(micConstraints(deviceChoice())).toMatchObject({ deviceId: { ideal: "usb" }, echoCancellation: false, noiseSuppression: false });
    expect(cameraConstraints(deviceChoice())).toEqual({ deviceId: { ideal: "cam" } });
  });

  it("starts from nothing when what was kept cannot be read, and light when the phone saves data", () => {
    store.set("ai-class-devices", "{broken");
    expect(deviceChoice()).toEqual({ micId: null, cameraId: null, speakerId: null, studioSound: false, light: false });
    forgetDeviceChoice();
    vi.stubGlobal("navigator", { connection: { saveData: true } });
    expect(deviceChoice().light).toBe(true);
    chooseDevices({ light: false });
    forgetDeviceChoice();
    expect(deviceChoice().light).toBe(false);
    vi.unstubAllGlobals();
  });

  it("does not turn round what a back camera sees", () => {
    const camera = (label: string, facingMode?: string) => ({ label, getSettings: () => ({ facingMode }) }) as unknown as MediaStreamTrack;
    expect(looksAway(camera("Back Camera"))).toBe(true);
    expect(looksAway(camera("camera2 0", "environment"))).toBe(true);
    expect(looksAway(camera("FaceTime HD Camera", "user"))).toBe(false);
    expect(looksAway(null)).toBe(false);
  });
});

describe("a weak line", () => {
  it("is only called weak after a while, and well again after a longer one", () => {
    const line = new LineWatch();
    line.hear(true, 0);
    expect(line.look(WEAK_AFTER_MS - 1)).toBe(false);
    line.hear(false, WEAK_AFTER_MS - 1);
    line.hear(true, WEAK_AFTER_MS);
    expect(line.look(WEAK_AFTER_MS + 1)).toBe(false); // the count began afresh
    expect(line.look(2 * WEAK_AFTER_MS)).toBe(true);
    line.hear(false, 20_000);
    expect(line.look(20_000 + WELL_AFTER_MS - 1)).toBe(true);
    expect(line.look(20_000 + WELL_AFTER_MS)).toBe(false);
  });
});
