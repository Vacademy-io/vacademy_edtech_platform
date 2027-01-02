// @vitest-environment jsdom
/**
 * A home page draws its first sections at once and the rest one by one
 * (SectionsInSteps), without drawing a finished section twice.
 */
import React, { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { SectionsInSteps } from "./SectionsInSteps";

(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;

let host: HTMLDivElement;
let root: Root;
let draws: Record<string, number>;

const Section = ({ name }: { name: string }) => {
  draws[name] = (draws[name] || 0) + 1;
  return React.createElement("section", { id: name }, name);
};
const make = (count: number) =>
  Array.from({ length: count }, (_, i) => React.createElement(Section, { key: i, name: `s${i}` }));
const render = (sections: React.ReactNode[]) =>
  act(async () => root.render(React.createElement(SectionsInSteps, { sections })));
const shown = () => Array.from(host.querySelectorAll("section"), (el) => el.id);
const spacer = () => host.querySelector(".min-h-screen");

beforeEach(() => {
  vi.useFakeTimers();
  draws = {};
  host = document.createElement("div");
  document.body.appendChild(host);
  root = createRoot(host);
});

afterEach(() => {
  act(() => root.unmount());
  host.remove();
  window.location.hash = "";
  vi.useRealTimers();
});

describe("SectionsInSteps", () => {
  it("draws three at once, then one more at a time, each only once", async () => {
    await render(make(6));
    expect(shown()).toEqual(["s0", "s1", "s2"]);
    expect(spacer()).not.toBeNull();

    await act(async () => void vi.advanceTimersByTime(0));
    expect(shown()).toEqual(["s0", "s1", "s2", "s3"]);

    for (let i = 0; i < 5; i++) await act(async () => void vi.advanceTimersByTime(0));
    expect(shown()).toEqual(["s0", "s1", "s2", "s3", "s4", "s5"]);
    expect(spacer()).toBeNull();
    expect(Object.values(draws)).toEqual([1, 1, 1, 1, 1, 1]);
    expect(vi.getTimerCount()).toBe(0);
  });

  it("draws a short page at once", async () => {
    await render(make(3));
    expect(shown()).toHaveLength(3);
    expect(spacer()).toBeNull();
    expect(vi.getTimerCount()).toBe(0);
  });

  it("draws everything at once when the address names a section", async () => {
    window.location.hash = "#s5";
    await render(make(6));
    expect(shown()).toHaveLength(6);
  });

  it("has every section in place before a click is handled", async () => {
    await render(make(6));
    let atClick: string[] = [];
    host.addEventListener("click", () => (atClick = shown()));
    await act(async () => host.querySelector("section")!.click());
    expect(atClick).toHaveLength(6);
  });

  it("stops when the page is left", async () => {
    await render(make(6));
    await act(async () => root.render(null));
    expect(vi.getTimerCount()).toBe(0);
  });
});
