import { describe, expect, it } from "vitest";
import { changeChoice, programmeName } from "./intake-choices";

describe("course choices on a lead form", () => {
  it("adds, changes and clears choices in order", () => {
    expect(changeChoice([], 0, "a")).toEqual(["a"]);
    expect(changeChoice(["a"], 1, "b")).toEqual(["a", "b"]);
    expect(changeChoice(["a", "b"], 0, "c")).toEqual(["c", "b"]);
    expect(changeChoice(["a", "b"], 0, "")).toEqual(["b"]);
    expect(changeChoice(["a", "b"], 0, "b")).toEqual(["b"]);
  });

  it("hides the placeholder level", () => {
    expect(programmeName({ id: "1", package_name: "B.Tech", level_name: "DEFAULT" })).toBe("B.Tech");
    expect(programmeName({ id: "1", package_name: "CBSE", level_name: "Class 6" })).toBe("CBSE · Class 6");
  });
});
