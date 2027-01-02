// @vitest-environment jsdom
import React, { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { afterEach, describe, expect, it, vi } from "vitest";

vi.mock("react-i18next", () => ({
  useTranslation: () => ({ t: (key: string) => key, i18n: { language: "en" } }),
  initReactI18next: { type: "3rdParty", init: () => {} },
}));
vi.mock("@/services/upload_file", () => ({ getPublicUrlWithoutLogin: async () => "" }));

import { HeroSubtitle } from "./CourseDetailsView";

(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
let root: Root | null = null;
let host: HTMLDivElement;

// jsdom does no layout: give the paragraph the heights a long / short text would have.
const sizes = (scrollHeight: number, clientHeight: number) => {
  vi.spyOn(HTMLElement.prototype, "scrollHeight", "get").mockReturnValue(scrollHeight);
  vi.spyOn(HTMLElement.prototype, "clientHeight", "get").mockReturnValue(clientHeight);
};
const mount = async (lines?: 3 | 4) => {
  host = document.createElement("div");
  document.body.appendChild(host);
  root = createRoot(host);
  await act(async () => root!.render(React.createElement(HeroSubtitle, { text: "A long course description", lines })));
};

afterEach(() => {
  act(() => root?.unmount());
  root = null;
  document.body.innerHTML = "";
  vi.restoreAllMocks();
});

describe("HeroSubtitle", () => {
  it("long text: clamped to 4 lines with View more, which opens and closes it", async () => {
    sizes(400, 112);
    await mount();
    const p = host.querySelector("p")!;
    const button = host.querySelector("button")!;
    expect(p.className).toContain("line-clamp-4");
    expect(button.textContent).toBe("common.viewMore");
    expect(button.getAttribute("aria-expanded")).toBe("false");
    await act(async () => button.click());
    expect(p.className).not.toContain("line-clamp");
    expect(button.textContent).toBe("common.viewLess");
    await act(async () => button.click());
    expect(p.className).toContain("line-clamp-4");
  });

  it("short text: no button", async () => {
    sizes(56, 56);
    await mount();
    expect(host.querySelector("button")).toBeNull();
  });

  it("beside a purchase card: 3 lines", async () => {
    sizes(400, 84);
    await mount(3);
    expect(host.querySelector("p")!.className).toContain("line-clamp-3");
  });
});
