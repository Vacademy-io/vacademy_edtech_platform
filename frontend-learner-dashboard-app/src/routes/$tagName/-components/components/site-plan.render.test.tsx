// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from "vitest";
import React, { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import en from "@/locales/en/coursePlayerB.json";

const api = vi.hoisted(() => ({ get: vi.fn() }));
vi.mock("../../-services/site-plan-service", () => ({ getSitePlan: api.get }));
const scene = vi.hoisted(() => ({ create: vi.fn() }));
vi.mock("../../-utils/site-plan-3d/scene", () => ({ createColony: scene.create }));
vi.mock("react-i18next", () => ({
  useTranslation: () => ({
    t: (key: string, vars: Record<string, unknown> = {}) => {
      const text = key.split(".").reduce<any>((o, k) => o?.[k], en);
      if (typeof text !== "string") throw new Error(`missing copy: ${key}`);
      return text.replace(/\{\{(\w+)\}\}/g, (_, k) => String(vars[k]));
    },
  }),
}));
import { SitePlanComponent } from "./SitePlanComponent";
import {
  irregularSides,
  matchesFilter,
  parseRoads,
  plotFromSearch,
  safeLink,
  telHref,
  whatsappHref,
} from "../../-utils/site-plan";

const unit = (code: string, x: number) => ({ code, d: `M${x} 0L${x + 9} 0L${x + 9} 20L${x} 20Z`, x: x + 4, y: 10 });
const PLAN = {
  id: "p",
  name: "Colony",
  drawing: { width: 100, height: 50, units: [unit("A-1", 0), unit("A-2", 10), unit("A-3", 20)] },
  units: [
    { code: "A-1", status: "AVAILABLE", dimensions: "25' × 50'", area_sqft: 1250 },
    { code: "A-2", status: "BOOKED", dimensions: "25' × 50'", area_sqft: 1250 },
    { code: "A-3", status: "ON_REQUEST", area_sqft: 920 },
  ],
};
(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
let root: Root;
let box: HTMLElement;
const show = async (props: React.ComponentProps<typeof SitePlanComponent>) => {
  box = document.body.appendChild(document.createElement("div"));
  root = createRoot(box);
  await act(async () => root.render(<SitePlanComponent {...props} />));
};
const pick = (code: string) =>
  act(async () => {
    box.querySelector(`svg [aria-label^="Plot ${code}"]`)!.dispatchEvent(new MouseEvent("click", { bubbles: true }));
  });
const links = () => [...box.querySelectorAll("a")].map((a) => a.getAttribute("href") || "");
afterEach(() => {
  act(() => root.unmount());
  box.remove();
});

describe("3D view", () => {
  const colony = () => ({
    hasGate: true,
    hasPark: false,
    intro: vi.fn(),
    view: vi.fn(),
    select: vi.fn(),
    showHouses: vi.fn(),
    tryHouse: vi.fn(),
    fromRoad: vi.fn(),
    highlight: vi.fn(),
    dispose: vi.fn(),
  });
  const button = (name: string) =>
    [...document.querySelectorAll("button")].find((b) => b.textContent?.trim() === name) as HTMLButtonElement;
  const press = (name: string) => act(async () => button(name).click());
  const view = () => document.querySelector("[data-site-plan-3d]");

  it("is offered only when switched on, and loads nothing before it is opened", async () => {
    api.get.mockResolvedValue(PLAN);
    await show({ planId: "p" });
    expect(button("See it in 3D")).toBeUndefined();
    act(() => root.unmount());
    box.remove();
    await show({ planId: "p", show3d: true });
    expect(button("See it in 3D")).toBeDefined();
    expect(scene.create).not.toHaveBeenCalled();
  });

  it("shares the picked plot and filters with the map, offers a house on free plots only, and cleans up", async () => {
    const c = colony();
    scene.create.mockResolvedValue(c);
    api.get.mockResolvedValue(PLAN);
    await show({ planId: "p", show3d: true, houses3d: false });
    await press("See it in 3D");
    await vi.waitFor(() => expect(c.intro).toHaveBeenCalled());
    const options = scene.create.mock.calls.at(-1)![2];
    expect(options.houses).toBe(false);
    expect(view()!.textContent).toContain("Artist's impression.");
    expect(button("Park")).toBeUndefined();

    await act(async () => options.onPick("A-1"));
    expect(c.select).toHaveBeenLastCalledWith("A-1");
    await press("See a house here");
    expect(c.tryHouse).toHaveBeenLastCalledWith(true);
    await act(async () => options.onPick("A-2"));
    expect(button("See a house here")).toBeUndefined();
    // the same plot again puts it down
    await act(async () => options.onPick("A-2"));
    expect(c.select).toHaveBeenLastCalledWith(null);

    await act(async () => view()!.querySelector<HTMLButtonElement>('button[aria-pressed="false"].rounded-full')!.click());
    expect([...c.highlight.mock.calls.at(-1)![0]]).toEqual(["A-1"]);

    await act(async () => document.dispatchEvent(new KeyboardEvent("keydown", { key: "Escape" })));
    expect(view()).toBeNull();
    expect(c.dispose).toHaveBeenCalledTimes(1);
    expect(document.body.style.overflow).toBe("");
  });

  it("opens from a ?view=3d link on its plot, and not where 3D is off", async () => {
    const c = colony();
    scene.create.mockResolvedValue(c);
    api.get.mockResolvedValue(PLAN);
    const writeText = vi.fn().mockResolvedValue(undefined);
    vi.stubGlobal("navigator", { clipboard: { writeText } });
    window.history.replaceState(null, "", "/plot-map?plot=a3&view=3D");
    await show({ planId: "p" });
    expect(view()).toBeNull();
    act(() => root.unmount());
    box.remove();
    await show({ planId: "p", show3d: true });
    await vi.waitFor(() => expect(c.select).toHaveBeenLastCalledWith("A-3"));
    expect(c.intro).not.toHaveBeenCalled();
    const share = [...view()!.querySelectorAll("button")].find((b) => b.textContent?.trim() === en.sitePlan.share)!;
    await act(async () => share.click());
    expect(writeText.mock.calls[0]![0]).toMatch(/\/plot-map\?plot=A-3&view=3d$/);
    await press("Close");
    expect(view()).toBeNull();
    window.history.replaceState(null, "", "/");
    vi.unstubAllGlobals();
  });

  it("sends the visitor back to the map when 3D cannot start", async () => {
    vi.spyOn(console, "warn").mockImplementation(() => undefined);
    scene.create.mockRejectedValue(new Error("no WebGL"));
    api.get.mockResolvedValue(PLAN);
    await show({ planId: "p", show3d: true });
    await press("See it in 3D");
    await vi.waitFor(() => expect(view()!.textContent).toContain("could not open"));
    await press("Back to the map");
    expect(view()).toBeNull();
  });
});

describe("sitePlan section", () => {
  it("offers contact for a free or unconfirmed plot, never for a booked one", async () => {
    api.get.mockResolvedValue(PLAN);
    await show({ planId: "p", phone: "88783 58630" });
    await pick("A-1");
    expect(links()[0]).toContain("https://wa.me/918878358630?text=");
    expect(decodeURIComponent(links()[0]!)).toContain("A-1 (25' × 50')");
    await pick("A-2");
    expect(links()).toEqual([]);
    expect(box.textContent).toContain("This plot is booked");
    await pick("A-3");
    expect(links()[1]).toBe("tel:+918878358630");
  });

  it("compares at most three plots and keeps price out until one is set", async () => {
    const more = ["A-4", "A-5"].map((code, i) => ({ code, status: "AVAILABLE", area_sqft: 900 + i }));
    api.get.mockResolvedValue({
      ...PLAN,
      drawing: { ...PLAN.drawing, units: [...PLAN.drawing.units, unit("A-4", 30), unit("A-5", 40)] },
      units: [{ ...PLAN.units[0], roads: "W:9,S:12" }, ...PLAN.units.slice(1), ...more],
    });
    await show({ planId: "p" });
    const press = (label: string) =>
      act(async () => [...box.querySelectorAll("button")].find((b) => b.textContent!.trim() === label)!.click());
    for (const code of ["A-1", "A-3", "A-4"]) {
      await pick(code);
      await press("Compare");
    }
    await pick("A-5");
    expect([...box.querySelectorAll("button")].find((b) => b.textContent!.trim() === "Compare")!.disabled).toBe(true);
    const table = box.querySelector("table")!.textContent!;
    expect(table).toContain("West and South");
    expect(table).toContain("9 m (30 ft), 12 m (39 ft)");
    expect(table).not.toContain("Price");
  });

  it("asks for a call back with the plot filled in, only when a lead list is set and the plot is free", async () => {
    api.get.mockResolvedValue(PLAN);
    const asked: unknown[] = [];
    const listen = (e: Event) => asked.push((e as CustomEvent).detail);
    window.addEventListener("openAudienceForm", listen);
    await show({ planId: "p", audienceId: "list" });
    const button = () => [...box.querySelectorAll("button")].find((b) => b.textContent!.includes("Request a call back"));
    await pick("A-1");
    await act(async () => button()!.click());
    expect(asked).toEqual([
      { audienceId: "list", title: "Plot A-1: request a call back", initialMessage: "Plot A-1" },
    ]);
    await pick("A-2");
    expect(button()).toBeUndefined();
    window.removeEventListener("openAudienceForm", listen);
  });

  it("opens a shared link on its plot", async () => {
    api.get.mockResolvedValue(PLAN);
    window.history.replaceState(null, "", "/plot-map?plot=a1");
    await show({ planId: "p" });
    expect(box.textContent).toContain("Call for the price");
    window.history.replaceState(null, "", "/");
  });

  it("reads roads and links safely, and measures only plots that are not rectangles", () => {
    expect(parseRoads("W:9,S,up:3")).toEqual([{ dir: "W", metres: 9 }, { dir: "S", metres: undefined }]);
    expect(plotFromSearch("?plot=Z-9", [{ code: "A-1", status: "BOOKED" }])).toBeNull();
    expect(safeLink("javascript:alert(1)")).toBe("");
    const slanted = {
      ...PLAN,
      drawing: { ...PLAN.drawing, units: [unit("A-1", 0), unit("A-2", 10), { code: "A-3", d: "M20 0L30 0L40 20L20 20Z", x: 25, y: 9 }] },
      units: [
        { code: "A-1", status: "AVAILABLE" as const, area_sqft: 180 },
        { code: "A-2", status: "AVAILABLE" as const, area_sqft: 180 },
        { code: "A-3", status: "AVAILABLE" as const, area_sqft: 300 },
      ],
    };
    expect(irregularSides(slanted, "A-1")).toEqual([]);
    expect(irregularSides(slanted, "A-3")).toEqual([10, 22, 20, 20]);
  });

  it("lists only available plots", async () => {
    api.get.mockResolvedValue(PLAN);
    await show({ planId: "p" });
    expect(box.textContent).toContain("Available plots (1)");
    expect(box.querySelectorAll("li")).toHaveLength(1);
  });

  it("gives the phone number when the layout cannot be read", async () => {
    api.get.mockRejectedValue(new Error("down"));
    await show({ planId: "p", phone: "88783 58630" });
    expect(box.querySelector("a")!.textContent).toBe("88783 58630");
  });

  it("shows nothing on a live site until a layout is chosen", async () => {
    await show({});
    expect(box.innerHTML).toBe("");
  });

  it("puts every size in one range and refuses an empty number", () => {
    const plot = { code: "x", status: "AVAILABLE" as const, area_sqft: 1000 };
    expect((["small", "medium", "large"] as const).filter((s) => matchesFilter(plot, null, s))).toEqual(["medium"]);
    expect(telHref("")).toBe("");
    expect(whatsappHref("", "hi", plot)).toBe("");
  });
});
