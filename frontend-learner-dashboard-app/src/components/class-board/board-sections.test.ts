import { describe, expect, it } from "vitest";
import type { BoardEmbedItem, BoardFrame } from "./board-scene";
import { buildSections, neighbourSection, orderSections } from "./board-sections";

const at = (id: string, x: number, y: number, width = 400, height = 300) => ({ id, rect: { x, y, width, height } });
const ids = (list: { id: string }[]) => list.map((s) => s.id);

describe("orderSections", () => {
  it("reads top to bottom, then left to right", () => {
    expect(ids(orderSections([at("c", 0, 1000), at("b", 600, 0), at("a", 0, 0), at("d", 600, 1000)]))).toEqual(["a", "b", "c", "d"]);
  });

  it("treats things at roughly the same height as one row", () => {
    // "right" starts 40px higher than "left" but they sit side by side.
    expect(ids(orderSections([at("left", 0, 40), at("right", 600, 0), at("below", 0, 500)]))).toEqual(["left", "right", "below"]);
  });

  it("starts a new row once something is clearly lower", () => {
    expect(ids(orderSections([at("a", 600, 0), at("b", 0, 150)]))).toEqual(["a", "b"]);
  });

  it("is stable for identical positions and fine with nothing", () => {
    expect(ids(orderSections([at("x", 0, 0), at("y", 0, 0)]))).toEqual(["x", "y"]);
    expect(orderSections([])).toEqual([]);
  });
});

describe("buildSections", () => {
  const frame = (id: string, name: string | null, x: number, y: number): BoardFrame => ({ id, name, x, y, width: 800, height: 600, angle: 0 });
  const item = (id: string, kind: "deck" | "pdf" | "video" | null, title: string, x: number, y: number): BoardEmbedItem => ({
    id,
    title,
    x,
    y,
    width: 640,
    height: 360,
    angle: 0,
    data:
      kind === "deck"
        ? { kind, slide_id: "s", chapter_id: null, title, source: { base_url: "u" }, state: { index: 0 } }
        : kind === "pdf"
          ? { kind, slide_id: "s", chapter_id: null, title, source: { file_id: "f" }, state: { page: 0 } }
          : kind === "video"
            ? { kind, slide_id: "s", chapter_id: null, title, source: { url: "v", source_type: "FILE_ID" }, state: { t: 0 } }
            : null,
  });

  it("lists frames and placed items together in reading order, with their kind", () => {
    const sections = buildSections(
      [frame("f2", "Practice", 0, 900), frame("f1", "Theory", 0, 0)],
      [item("v", "video", "Demo", 1000, 950), item("d", "deck", "Forces", 1000, 20), item("p", "pdf", "", 2000, 0), item("x", null, "Lost", 0, 2000)]
    );
    expect(sections.map((s) => [s.id, s.kind, s.title])).toEqual([
      ["f1", "frame", "Theory"],
      ["d", "deck", "Forces"],
      ["p", "pdf", null],
      ["f2", "frame", "Practice"],
      ["v", "video", "Demo"],
      ["x", "item", "Lost"],
    ]);
  });

  it("is empty for a board with no frames and no placed items", () => {
    expect(buildSections([], [])).toEqual([]);
  });

  it("uses the box around a turned item", () => {
    const turned = { ...item("t", "deck", "T", 0, 0), angle: Math.PI / 2 };
    const [section] = buildSections([], [turned]);
    expect(section?.rect.width).toBeCloseTo(360);
    expect(section?.rect.height).toBeCloseTo(640);
  });
});

describe("neighbourSection", () => {
  it("steps and stops at the ends", () => {
    expect(neighbourSection(3, 0, 1)).toBe(1);
    expect(neighbourSection(3, 2, 1)).toBeNull();
    expect(neighbourSection(3, 0, -1)).toBeNull();
    expect(neighbourSection(3, 2, -1)).toBe(1);
  });

  it("from nowhere, next is the first and previous is the last", () => {
    expect(neighbourSection(3, -1, 1)).toBe(0);
    expect(neighbourSection(3, -1, -1)).toBe(2);
    expect(neighbourSection(0, -1, 1)).toBeNull();
  });
});
