import { describe, expect, it } from "vitest";
import { isLiveSidebarTab } from "./removed-sidebar-tabs";

describe("isLiveSidebarTab", () => {
  it("drops the removed Planning tab and keeps the rest", () => {
    const saved = [{ id: "planning" }, { id: "attendance" }, { id: "custom-abc" }];
    expect(saved.filter(isLiveSidebarTab).map((t) => t.id)).toEqual([
      "attendance",
      "custom-abc",
    ]);
  });
});
