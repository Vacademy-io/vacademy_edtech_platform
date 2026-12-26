// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from "vitest";
import React, { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import en from "@/locales/en/coursePlayerB.json";

const api = vi.hoisted(() => ({ get: vi.fn() }));
vi.mock("../../-services/site-plan-service", () => ({ getSitePlan: api.get }));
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
import { matchesFilter, telHref, whatsappHref } from "../../-utils/site-plan";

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
