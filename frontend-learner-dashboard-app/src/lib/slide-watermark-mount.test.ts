// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { mountWatermark } from "./slide-watermark-mount";

const marks = () => document.querySelectorAll("[data-slide-watermark]");

describe("mountWatermark", () => {
  let area: HTMLDivElement;
  beforeEach(() => {
    vi.useFakeTimers();
    area = document.createElement("div");
    document.body.appendChild(area);
  });
  afterEach(() => {
    vi.useRealTimers();
    document.body.innerHTML = "";
  });

  it("draws one mark on a video, never takes clicks, and cleans up", () => {
    const stop = mountWatermark(() => area, "Asha · ••3210", "moving");
    expect(marks()).toHaveLength(1);
    expect((marks()[0] as HTMLElement).style.pointerEvents).toBe("none");
    expect(area.textContent).toBe("Asha · ••3210");
    stop();
    vi.advanceTimersByTime(3000);
    expect(marks()).toHaveLength(0);
  });

  it("comes back when deleted or emptied", () => {
    const stop = mountWatermark(() => area, "Asha", "tiled");
    marks()[0]!.remove();
    vi.advanceTimersByTime(1100);
    expect(marks()).toHaveLength(1);
    marks()[0]!.innerHTML = "";
    vi.advanceTimersByTime(1100);
    expect(marks()).toHaveLength(1);
    expect(area.textContent).toContain("Asha");
    stop();
  });

  it("moves to a re-created slide area", () => {
    const stop = mountWatermark(() => area, "Asha", "tiled");
    area.remove();
    area = document.createElement("div");
    document.body.appendChild(area);
    vi.advanceTimersByTime(1100);
    expect(area.querySelectorAll("[data-slide-watermark]")).toHaveLength(1);
    stop();
  });

  it("follows a player into its full-page mode and back", () => {
    const stop = mountWatermark(() => area, "Asha", "moving");
    const player = document.createElement("div");
    player.className = "fixed inset-0 z-50 bg-black";
    player.appendChild(document.createElement("iframe"));
    area.appendChild(player);
    vi.advanceTimersByTime(1100);
    expect(marks()[0]!.parentElement).toBe(player);
    player.className = "relative";
    vi.advanceTimersByTime(1100);
    expect(marks()[0]!.parentElement).toBe(area);
    stop();
  });
});
