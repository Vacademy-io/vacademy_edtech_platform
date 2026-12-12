import { describe, expect, it, vi } from "vitest";
import {
  DEFAULT_STROKE_WIDTH,
  FALLBACK_STROKE_COLOR,
  HIGHLIGHTER_OPACITY,
  MAX_STROKE_WIDTH,
  buildInkPages,
  drawStrokes,
  mapPointsToFit,
  mapPointsToRect,
  parseStrokesJson,
  strokeWidthPx,
} from "./ink-renderer";

// Stroke colours are ink data in the wire format, not UI colours.
const RED = "#ff0000"; // design-lint-ignore
const YELLOW_UPPER = "#FFEE00"; // design-lint-ignore
const YELLOW = "#ffee00"; // design-lint-ignore
const BLACK = "#000000"; // design-lint-ignore
const NAVY = "#123456"; // design-lint-ignore
const BLUE = "#0000ff"; // design-lint-ignore

const doc = (strokes: unknown[], v: unknown = 1) => JSON.stringify({ v, strokes });

describe("parseStrokesJson", () => {
  it("reads a well-formed document", () => {
    const strokes = parseStrokesJson(
      doc([
        { t: "pen", c: RED, w: 0.004, p: [0.1, 0.2, 0.3, 0.4] },
        { t: "hl", c: YELLOW_UPPER, w: 0.02, p: [0, 0, 1, 1] },
      ])
    );
    expect(strokes).toEqual([
      { t: "pen", c: RED, w: 0.004, p: [0.1, 0.2, 0.3, 0.4] },
      { t: "hl", c: YELLOW_UPPER, w: 0.02, p: [0, 0, 1, 1] },
    ]);
  });

  it("returns nothing, without throwing, for anything unreadable", () => {
    const bad: unknown[] = [
      undefined,
      null,
      "",
      "   ",
      "{not json",
      "null",
      "42",
      '"text"',
      "[]",
      "{}",
      '{"v":1}',
      '{"v":1,"strokes":"nope"}',
      doc([{ t: "pen", c: BLACK, w: 0.004, p: [0, 0] }], 2),
      42,
      { v: 1, strokes: [] },
    ];
    for (const raw of bad) {
      expect(() => parseStrokesJson(raw)).not.toThrow();
      expect(parseStrokesJson(raw)).toEqual([]);
    }
  });

  it("drops broken strokes and keeps the good ones", () => {
    const strokes = parseStrokesJson(
      doc([
        null,
        "stroke",
        { t: "eraser", c: BLACK, w: 0.004, p: [0, 0, 1, 1] },
        { t: "pen", c: BLACK, w: 0.004 },
        { t: "pen", c: BLACK, w: 0.004, p: [0.5] },
        { t: "pen", c: BLACK, w: 0.004, p: ["a", "b"] },
        { t: "pen", c: NAVY, w: 0.004, p: [0.5, 0.5] },
      ])
    );
    expect(strokes).toEqual([{ t: "pen", c: NAVY, w: 0.004, p: [0.5, 0.5] }]);
  });

  it("repairs what it safely can: odd tail, bad pairs, bad width, bad colour", () => {
    const [stroke] = parseStrokesJson(
      doc([{ t: "pen", c: "red", w: -1, p: [0.1, 0.2, null, 0.3, 0.4, 0.5, 0.9] }])
    );
    expect(stroke).toEqual({
      t: "pen",
      c: FALLBACK_STROKE_COLOR,
      w: DEFAULT_STROKE_WIDTH,
      p: [0.1, 0.2, 0.4, 0.5],
    });
    const [wide] = parseStrokesJson(doc([{ t: "hl", c: BLACK, w: 5, p: [0, 0, 1, 1] }]));
    expect(wide?.w).toBe(MAX_STROKE_WIDTH);
  });
});

describe("buildInkPages", () => {
  it("keys strokes by slide index and skips unusable pages", () => {
    const pages = buildInkPages([
      { page_key: 0, strokes_json: doc([{ t: "pen", c: BLACK, w: 0.004, p: [0, 0, 1, 1] }]) },
      { page_key: 3, strokes_json: "{broken" },
      { page_key: -1, strokes_json: doc([{ t: "pen", c: BLACK, w: 0.004, p: [0, 0] }]) },
      { page_key: "2", strokes_json: doc([{ t: "pen", c: BLACK, w: 0.004, p: [0, 0] }]) },
      { page_key: 5, strokes_json: doc([]) },
      null,
    ]);
    expect([...pages.keys()]).toEqual([0]);
    expect(pages.get(0)).toHaveLength(1);
  });

  it("returns an empty map for a missing or malformed list", () => {
    expect(buildInkPages(undefined).size).toBe(0);
    expect(buildInkPages(null).size).toBe(0);
    expect(buildInkPages("ink").size).toBe(0);
  });
});

describe("mapping normalized points to the slide rect", () => {
  it("scales fractions to the rect size", () => {
    expect(mapPointsToRect([0, 0, 0.5, 0.5, 1, 1], 800, 450)).toEqual([0, 0, 400, 225, 800, 450]);
  });

  it("offsets by the letterbox when mapping into the stage", () => {
    // A 16:9 slide letterboxed in a 1000×1000 stage: 1000×562.5, 218.75 from the top.
    const fit = { l: 0, t: 218.75, w: 1000, h: 562.5 };
    expect(mapPointsToFit([0, 0, 1, 1, 0.25, 0.5], fit)).toEqual([
      0, 218.75, 1000, 781.25, 250, 500,
    ]);
  });

  it("keeps the same slide position when the rect is resized", () => {
    const small = mapPointsToRect([0.25, 0.75], 400, 225);
    const large = mapPointsToRect([0.25, 0.75], 1600, 900);
    expect((small[0] as number) / 400).toBeCloseTo((large[0] as number) / 1600);
    expect((small[1] as number) / 225).toBeCloseTo((large[1] as number) / 900);
  });

  it("ignores a dangling coordinate", () => {
    expect(mapPointsToRect([0.5, 0.5, 0.9], 100, 100)).toEqual([50, 50]);
  });

  it("scales line width with the rect width, never thinner than a pixel", () => {
    expect(strokeWidthPx({ w: 0.004 }, 1000)).toBeCloseTo(4);
    expect(strokeWidthPx({ w: 0.004 }, 2000)).toBeCloseTo(8);
    expect(strokeWidthPx({ w: 0.004 }, 100)).toBe(1);
  });
});

describe("drawStrokes", () => {
  const fakeContext = () => {
    const alphas: number[] = [];
    const ctx = {
      globalAlpha: 1,
      strokeStyle: "",
      fillStyle: "",
      lineWidth: 0,
      lineCap: "",
      lineJoin: "",
      clearRect: vi.fn(),
      save: vi.fn(),
      restore: vi.fn(),
      beginPath: vi.fn(),
      moveTo: vi.fn(),
      lineTo: vi.fn(),
      arc: vi.fn(),
      fill: vi.fn(),
      stroke: vi.fn(() => alphas.push(ctx.globalAlpha)),
    };
    return { ctx, alphas };
  };

  it("draws a pen at full opacity, a highlighter at 35%, and a tap as a dot", () => {
    const { ctx, alphas } = fakeContext();
    drawStrokes(
      ctx as unknown as CanvasRenderingContext2D,
      [
        { t: "pen", c: RED, w: 0.01, p: [0, 0, 1, 1] },
        { t: "hl", c: YELLOW, w: 0.02, p: [0, 1, 1, 0] },
        { t: "pen", c: BLUE, w: 0.01, p: [0.5, 0.5] },
      ],
      800,
      450
    );
    expect(ctx.clearRect).toHaveBeenCalledWith(0, 0, 800, 450);
    expect(alphas).toEqual([1, HIGHLIGHTER_OPACITY]);
    expect(ctx.moveTo).toHaveBeenNthCalledWith(1, 0, 0);
    expect(ctx.lineTo).toHaveBeenNthCalledWith(1, 800, 450);
    expect(ctx.arc).toHaveBeenCalledWith(400, 225, 4, 0, Math.PI * 2);
    expect(ctx.fill).toHaveBeenCalledTimes(1);
  });
});
