// @vitest-environment jsdom
import { act } from "react";
import { createRoot } from "react-dom/client";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { LearnerAssessmentFolder } from "@/services/assessment-folders";
import { AssessmentFolderGrid } from "./AssessmentFolderGrid";

(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;

vi.mock("react-i18next", () => ({
  useTranslation: () => ({
    t: (key: string, opts?: { count?: number }) =>
      opts?.count === undefined ? key : `${key}:${opts.count}`,
  }),
}));

const folder = (
  id: string,
  name: string,
  extra: Partial<LearnerAssessmentFolder> = {}
): LearnerAssessmentFolder => ({
  id,
  name,
  description: null,
  image_url: null,
  display_order: 0,
  assessment_count: 2,
  ...extra,
});

let container: HTMLDivElement | null = null;
afterEach(() => {
  container?.remove();
  container = null;
});

const render = (folders: LearnerAssessmentFolder[], onOpen = vi.fn()) => {
  container = document.createElement("div");
  document.body.appendChild(container);
  act(() => {
    createRoot(container!).render(<AssessmentFolderGrid data={{ folders }} onOpen={onOpen} />);
  });
  return Array.from(container.querySelectorAll("button"));
};

describe("AssessmentFolderGrid", () => {
  it("puts folders with a live test first and keeps the admin order inside each group", () => {
    const rows = render([
      folder("a", "Alpha"),
      folder("b", "Bravo", { live_count: 1 }),
      folder("c", "Charlie", { upcoming_count: 2 }),
      folder("d", "Delta", { live_count: 3 }),
    ]);
    expect(rows.map((r) => r.querySelector("p")?.textContent)).toEqual([
      "Bravo",
      "Delta",
      "Alpha",
      "Charlie",
    ]);
  });

  it("shows the whole folder name, never clamped", () => {
    const longName = "Quantitative Aptitude and Logical Reasoning - Batch 2026";
    const [row] = render([folder("a", longName)]);
    const name = row.querySelector("p");
    expect(name?.textContent).toBe(longName);
    expect(name?.className).not.toContain("line-clamp");
  });

  it("badges live and upcoming; no badge when neither", () => {
    const rows = render([
      folder("a", "Alpha", { live_count: 1, upcoming_count: 2 }),
      folder("b", "Bravo"),
    ]);
    expect(rows[0].textContent).toContain("scheduleTest.folders.live:1");
    expect(rows[0].textContent).toContain("scheduleTest.folders.upcoming:2");
    expect(rows[1].textContent).not.toContain("scheduleTest.folders.live");
    expect(rows[1].textContent).not.toContain("scheduleTest.folders.upcoming");
  });

  it("an older server (no live / upcoming numbers) keeps its order and shows no badge", () => {
    const rows = render([folder("a", "Alpha"), folder("b", "Bravo")]);
    expect(rows.map((r) => r.querySelector("p")?.textContent)).toEqual(["Alpha", "Bravo"]);
  });

  it("opens the tapped folder", () => {
    const onOpen = vi.fn();
    const rows = render([folder("a", "Alpha"), folder("b", "Bravo")], onOpen);
    act(() => rows[1].click());
    expect(onOpen).toHaveBeenCalledWith("b");
  });
});
