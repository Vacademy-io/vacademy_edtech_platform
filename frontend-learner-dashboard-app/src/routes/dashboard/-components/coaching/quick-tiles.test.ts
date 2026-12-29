import { describe, expect, it } from "vitest";
import type { StudentSidebarTabConfig } from "@/types/student-display-settings";
import { menuPages, nameFromId, pageOf, tileColumns, type DataDrivenPage } from "./quick-tiles";

const NONE: Record<DataDrivenPage, boolean> = {
  chat: false,
  "daily-tasks": false,
  "my-syllabus": false,
  fees: false,
  surveys: false,
};
const tabs = [
  { id: "dashboard", route: "/dashboard", order: 1, visible: true },
  {
    id: "learning-center",
    order: 2,
    visible: true,
    subTabs: [
      { id: "study-library", route: "/study-library", order: 1, visible: true },
      { id: "attendance", route: "/learning-centre/attendance", order: 2, visible: true },
      { id: "live-classes", route: "/study-library/live-class", order: 3, visible: false },
    ],
  },
  { id: "referral", order: 3, visible: false },
  { id: "attendance", order: 4, visible: true },
  { id: "fees", order: 5, visible: true },
  { id: "site", label: "Our site", route: "https://example.org/a", order: 6, visible: true },
] as unknown as StudentSidebarTabConfig[];

describe("menuPages", () => {
  it("lists a group's pages once each, without the home or what the menu hides", () => {
    expect(menuPages(tabs, NONE).map((page) => page.route)).toEqual([
      "/study-library",
      "/learning-centre/attendance",
      "https://example.org/a",
    ]);
  });
  it("adds a page the app itself puts in the menu only when it has something", () => {
    const ids = menuPages(tabs, { ...NONE, fees: true, chat: true }).map((page) => page.id);
    expect(ids).toContain("fees");
    expect(ids).toContain("chat");
  });
});

describe("the grid", () => {
  it("knows the study library as the courses page it leads to", () => {
    expect(pageOf("/study-library/")).toBe("/study-library/courses");
    expect(pageOf("/study-library/courses?tab=x")).toBe("/study-library/courses");
    expect(pageOf("/study-library/live-class")).toBe("/study-library/live-class");
  });
  it("names an unnamed entry as the side menu does", () => {
    expect(nameFromId("homework-list")).toBe("Homework list");
  });
  it("never leaves one tile alone under a full row", () => {
    for (let count = 2; count <= 12; count += 1) {
      expect(count % tileColumns(count), `${count} tiles`).not.toBe(1);
    }
  });
});
