import { describe, expect, it } from "vitest";
import {
  ANCHOR_ID_A,
  INK_MARGIN,
  anchorElements,
  firstTranslate,
  inkExportBox,
  inkPlacement,
  looseElementBounds,
} from "./board-ink";
import { formatClock, createBoardRuntime, IDLE_STATUS } from "./board-runtime";

describe("looseElementBounds", () => {
  it("is the element's own box when it is not turned", () => {
    expect(looseElementBounds({ x: 10, y: 20, width: 100, height: 50 })).toEqual({ x: 10, y: 20, width: 100, height: 50 });
  });

  it("uses the points of a line or freehand stroke, which may run backwards from its origin", () => {
    const box = looseElementBounds({ x: 100, y: 100, width: 0, height: 0, points: [[0, 0], [-40, 30], [20, -10]] });
    expect(box).toEqual({ x: 60, y: 90, width: 60, height: 40 });
  });

  it("grows to the circle around a turned element, and by the stroke width", () => {
    const box = looseElementBounds({ x: 0, y: 0, width: 80, height: 60, angle: 1, strokeWidth: 4 });
    // Half-diagonal 50, plus the stroke.
    expect(box).toEqual({ x: 40 - 54, y: 30 - 54, width: 108, height: 108 });
  });

  it("handles a box drawn backwards and rejects an element with no position", () => {
    expect(looseElementBounds({ x: 100, y: 100, width: -30, height: -10 })).toEqual({ x: 70, y: 90, width: 30, height: 10 });
    expect(looseElementBounds({ width: 10, height: 10 })).toBeNull();
    expect(looseElementBounds({ x: "a", y: 0 })).toBeNull();
  });
});

describe("inkExportBox / anchors / placement", () => {
  const elements = [
    { x: 0, y: 0, width: 100, height: 100 },
    { x: 500, y: 300, width: 100, height: 100 },
    { nothing: true },
  ];

  it("covers everything drawn plus a margin, on whole pixels", () => {
    expect(inkExportBox(elements)).toEqual({
      x: -INK_MARGIN,
      y: -INK_MARGIN,
      width: 600 + INK_MARGIN * 2,
      height: 400 + INK_MARGIN * 2,
    });
    expect(inkExportBox([])).toBeNull();
    expect(inkExportBox([{ nothing: true }])).toBeNull();
  });

  it("puts invisible anchors on the box's two corners, the top-left one first", () => {
    const box = inkExportBox(elements)!;
    const [a, b] = anchorElements(box);
    expect(a).toMatchObject({ id: ANCHOR_ID_A, x: box.x, y: box.y, opacity: 0, strokeColor: "transparent" });
    expect((b!.x as number) + (b!.width as number)).toBe(box.x + box.width);
    expect((b!.y as number) + (b!.height as number)).toBe(box.y + box.height);
  });

  it("places the SVG on the export box when the exporter cropped to the anchors", () => {
    const box = { x: -160, y: -160, width: 920, height: 720 };
    expect(inkPlacement(box, 920, 720, { x: 0, y: 0 })).toEqual(box);
    expect(inkPlacement(box, 920, 720, null)).toEqual(box);
  });

  it("corrects itself from the anchor when the exporter cropped wider", () => {
    // Something reached 30px left and 12px above the box: the anchor is drawn at (30, 12) in the SVG.
    const box = { x: -160, y: -160, width: 920, height: 720 };
    expect(inkPlacement(box, 950, 732, { x: 30, y: 12 })).toEqual({ x: -190, y: -172, width: 950, height: 732 });
  });

  it("reads the first translate of a transform", () => {
    expect(firstTranslate("translate(30 12) rotate(0 0.5 0.5)")).toEqual({ x: 30, y: 12 });
    expect(firstTranslate("translate(-4.5, 1e-7)")).toEqual({ x: -4.5, y: 1e-7 });
    expect(firstTranslate("rotate(3)")).toBeNull();
    expect(firstTranslate("")).toBeNull();
  });
});

describe("board runtime", () => {
  it("keeps one status per item and tells only that item's listeners", () => {
    const runtime = createBoardRuntime();
    let a = 0;
    let b = 0;
    const offA = runtime.subscribe("a", () => (a += 1));
    runtime.subscribe("b", () => (b += 1));
    expect(runtime.getStatus("a")).toBe(IDLE_STATUS);
    runtime.publish("a", { ready: true, current: 2, total: 9 });
    runtime.publish("a", { ready: true, current: 2, total: 9 });
    expect([a, b]).toEqual([1, 0]);
    expect(runtime.getStatus("a")).toMatchObject({ ready: true, current: 2, total: 9, failed: false });
    offA();
    runtime.publish("a", { current: 3 });
    expect(a).toBe(1);
  });

  it("hands out and withdraws controls", () => {
    const runtime = createBoardRuntime();
    const controls = { step: () => undefined };
    runtime.setControls("a", controls);
    expect(runtime.getControls("a")).toBe(controls);
    runtime.setControls("a", null);
    expect(runtime.getControls("a")).toBeNull();
  });

  it("formats a video clock", () => {
    expect(formatClock(0)).toBe("0:00");
    expect(formatClock(75.9)).toBe("1:15");
    expect(formatClock(3725)).toBe("1:02:05");
    expect(formatClock(Number.NaN)).toBe("0:00");
  });
});
