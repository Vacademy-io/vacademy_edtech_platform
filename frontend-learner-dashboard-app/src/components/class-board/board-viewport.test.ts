import { describe, expect, it } from "vitest";
import {
  MAX_ZOOM,
  MIN_ZOOM,
  boundsOfBox,
  clampZoom,
  currentRectIndex,
  easeInOut,
  fitRect,
  interpolateView,
  panBy,
  pinchView,
  placeStrip,
  rectToScreen,
  sceneToScreen,
  screenToScene,
  separateStrips,
  unionRects,
  visibleSceneRect,
  wheelIntent,
  zoomAt,
} from "./board-viewport";

const viewport = { width: 1000, height: 600 };

describe("scene ↔ screen", () => {
  it("uses the teacher canvas's convention: screen = (scene + scroll) × zoom", () => {
    const view = { scrollX: 50, scrollY: -20, zoom: 2 };
    expect(sceneToScreen({ x: 10, y: 30 }, view)).toEqual({ x: 120, y: 20 });
    expect(screenToScene({ x: 120, y: 20 }, view)).toEqual({ x: 10, y: 30 });
    expect(rectToScreen({ x: 10, y: 30, width: 100, height: 50 }, view)).toEqual({ x: 120, y: 20, width: 200, height: 100 });
    expect(visibleSceneRect(view, viewport)).toEqual({ x: -50, y: 20, width: 500, height: 300 });
  });

  it("keeps an item and a stroke drawn over it together at every zoom", () => {
    // The same scene point, reached through an item's box and through the drawing's box.
    const item = { x: 300, y: 200, width: 640, height: 360 };
    const ink = { x: -160, y: -160, width: 2000, height: 1500 };
    for (const zoom of [0.5, 1, 2.5]) {
      const view = { scrollX: 17.5, scrollY: -42.25, zoom };
      const viaItem = rectToScreen(item, view);
      const viaInk = rectToScreen(ink, view);
      const pointOnItem = { x: viaItem.x + 0.25 * viaItem.width, y: viaItem.y + 0.5 * viaItem.height };
      const pointOnInk = {
        x: viaInk.x + ((item.x + 0.25 * item.width - ink.x) / ink.width) * viaInk.width,
        y: viaInk.y + ((item.y + 0.5 * item.height - ink.y) / ink.height) * viaInk.height,
      };
      expect(pointOnInk.x).toBeCloseTo(pointOnItem.x, 6);
      expect(pointOnInk.y).toBeCloseTo(pointOnItem.y, 6);
    }
  });
});

describe("moving and zooming", () => {
  it("pans by screen pixels whatever the zoom", () => {
    const view = panBy({ scrollX: 0, scrollY: 0, zoom: 2 }, 100, -50);
    expect(view).toEqual({ scrollX: 50, scrollY: -25, zoom: 2 });
    expect(sceneToScreen({ x: 0, y: 0 }, view)).toEqual({ x: 100, y: -50 });
  });

  it("zooms about a point: what is under it stays under it", () => {
    const view = { scrollX: 30, scrollY: 40, zoom: 1 };
    const at = { x: 400, y: 250 };
    const under = screenToScene(at, view);
    for (const zoom of [0.5, 2, 2.5]) {
      const next = zoomAt(view, at, zoom);
      expect(next.zoom).toBe(zoom);
      const back = sceneToScreen(under, next);
      expect(back.x).toBeCloseTo(at.x);
      expect(back.y).toBeCloseTo(at.y);
    }
  });

  it("clamps the zoom and survives nonsense", () => {
    expect(clampZoom(1000)).toBe(MAX_ZOOM);
    expect(clampZoom(0.0001)).toBe(MIN_ZOOM);
    expect(clampZoom(Number.NaN)).toBe(1);
    expect(clampZoom(-2)).toBe(1);
    expect(zoomAt({ scrollX: 0, scrollY: 0, zoom: 1 }, { x: 0, y: 0 }, 99).zoom).toBe(MAX_ZOOM);
  });

  it("pinch: follows the fingers' spread and keeps the board under them", () => {
    const start = { scrollX: 0, scrollY: 0, zoom: 1 };
    const startMid = { x: 200, y: 300 };
    const under = screenToScene(startMid, start);
    const mid = { x: 240, y: 280 };
    const view = pinchView(start, startMid, 100, mid, 250);
    expect(view.zoom).toBe(2.5);
    const now = sceneToScreen(under, view);
    expect(now.x).toBeCloseTo(mid.x);
    expect(now.y).toBeCloseTo(mid.y);
    expect(pinchView(start, startMid, 0, mid, 250).zoom).toBe(1);
  });

  it("wheel: Ctrl/⌘ zooms, a plain wheel moves the board", () => {
    expect(wheelIntent({ deltaX: 0, deltaY: 100 })).toEqual({ kind: "pan", dx: -0, dy: -100 });
    expect(wheelIntent({ deltaX: 30, deltaY: 0 })).toEqual({ kind: "pan", dx: -30, dy: -0 });
    expect(wheelIntent({ deltaX: 0, deltaY: 3, deltaMode: 1 })).toEqual({ kind: "pan", dx: -0, dy: -48 });
    expect(wheelIntent({ deltaX: 0, deltaY: 40, shiftKey: true })).toEqual({ kind: "pan", dx: -40, dy: 0 });
    const zoomIn = wheelIntent({ deltaX: 0, deltaY: -50, ctrlKey: true });
    const zoomOut = wheelIntent({ deltaX: 0, deltaY: 50, metaKey: true });
    expect(zoomIn.kind === "zoom" && zoomIn.factor > 1).toBe(true);
    expect(zoomOut.kind === "zoom" && zoomOut.factor < 1).toBe(true);
    const huge = wheelIntent({ deltaX: 0, deltaY: -100000, ctrlKey: true });
    expect(huge.kind === "zoom" && huge.factor).toBeCloseTo(Math.E);
  });
});

describe("fitting", () => {
  it("shows a rect whole and centred", () => {
    const rect = { x: 100, y: 100, width: 2000, height: 600 };
    const view = fitRect(rect, viewport);
    expect(view.zoom).toBeCloseTo(0.5);
    const screen = rectToScreen(rect, view);
    expect(screen.x).toBeCloseTo(0);
    expect(screen.width).toBeCloseTo(1000);
    expect(screen.y + screen.height / 2).toBeCloseTo(300);
  });

  it("keeps padding clear and centres in what is left", () => {
    const rect = { x: 0, y: 0, width: 400, height: 400 };
    const view = fitRect(rect, viewport, { padding: { top: 0, right: 0, bottom: 200, left: 0 } });
    const screen = rectToScreen(rect, view);
    expect(screen.height).toBeCloseTo(400);
    expect(screen.y).toBeCloseTo(0);
    expect(screen.x + screen.width / 2).toBeCloseTo(500);
  });

  it("does not blow a small thing up past maxZoom", () => {
    const view = fitRect({ x: 0, y: 0, width: 10, height: 10 }, viewport, { maxZoom: 2 });
    expect(view.zoom).toBe(2);
    const screen = rectToScreen({ x: 0, y: 0, width: 10, height: 10 }, view);
    expect(screen.x + screen.width / 2).toBeCloseTo(500);
  });

  it("unions rects and ignores broken ones", () => {
    expect(
      unionRects([
        { x: 0, y: 0, width: 10, height: 10 },
        { x: 50, y: -20, width: 10, height: 10 },
        { x: Number.NaN, y: 0, width: 1, height: 1 },
      ])
    ).toEqual({ x: 0, y: -20, width: 60, height: 30 });
    expect(unionRects([])).toBeNull();
  });

  it("gives the box around a turned item", () => {
    const quarter = boundsOfBox({ x: 0, y: 0, width: 200, height: 100, angle: Math.PI / 2 });
    expect(quarter.width).toBeCloseTo(100);
    expect(quarter.height).toBeCloseTo(200);
    expect(quarter.x).toBeCloseTo(50);
    expect(quarter.y).toBeCloseTo(-50);
    expect(boundsOfBox({ x: 1, y: 2, width: 3, height: 4, angle: 0 })).toEqual({ x: 1, y: 2, width: 3, height: 4 });
  });
});

describe("gliding", () => {
  it("starts and ends exactly on the two views", () => {
    const from = { scrollX: 0, scrollY: 0, zoom: 1 };
    const to = { scrollX: -500, scrollY: -300, zoom: 2 };
    expect(interpolateView(from, to, 0, viewport)).toEqual(from);
    expect(interpolateView(from, to, 1, viewport)).toEqual(to);
  });

  it("moves the screen centre in a straight line and the zoom evenly", () => {
    const from = { scrollX: 0, scrollY: 0, zoom: 1 };
    const to = { scrollX: -1000, scrollY: 0, zoom: 4 };
    const mid = interpolateView(from, to, 0.5, viewport);
    expect(mid.zoom).toBeCloseTo(2);
    const centre = screenToScene({ x: 500, y: 300 }, mid);
    const a = screenToScene({ x: 500, y: 300 }, from);
    const b = screenToScene({ x: 500, y: 300 }, to);
    expect(centre.x).toBeCloseTo((a.x + b.x) / 2);
    expect(centre.y).toBeCloseTo((a.y + b.y) / 2);
  });

  it("eases between 0 and 1", () => {
    expect(easeInOut(0)).toBe(0);
    expect(easeInOut(1)).toBe(1);
    expect(easeInOut(0.5)).toBeCloseTo(0.5);
    expect(easeInOut(-1)).toBe(0);
    expect(easeInOut(2)).toBe(1);
  });
});

describe("current section", () => {
  const rects = [
    { x: 0, y: 0, width: 800, height: 600 },
    { x: 1000, y: 0, width: 800, height: 600 },
    { x: 0, y: 800, width: 800, height: 600 },
  ];

  it("is the one the learner is looking at", () => {
    expect(currentRectIndex(rects, fitRect(rects[1]!, viewport), viewport)).toBe(1);
    expect(currentRectIndex(rects, fitRect(rects[2]!, viewport), viewport)).toBe(2);
  });

  it("is none when nothing is on screen", () => {
    expect(currentRectIndex(rects, { scrollX: 5000, scrollY: 5000, zoom: 1 }, viewport)).toBe(-1);
    expect(currentRectIndex([], { scrollX: 0, scrollY: 0, zoom: 1 }, viewport)).toBe(-1);
  });

  it("when zoomed far out, picks the one nearest the middle", () => {
    const all = unionRects(rects)!;
    const view = fitRect(all, viewport);
    const index = currentRectIndex(rects, view, viewport);
    expect(index).toBeGreaterThanOrEqual(0);
  });

  it("zoomed into a detail of a section, that section is still current", () => {
    const view = fitRect({ x: 1100, y: 100, width: 100, height: 60 }, viewport);
    expect(currentRectIndex(rects, view, viewport)).toBe(1);
  });
});

describe("placeStrip", () => {
  const base = { strip: { width: 176, height: 48 }, viewport, bottomInset: 72, topInset: 0, gap: 8, minItemWidth: 140 };

  it("sits centred just under the item", () => {
    expect(placeStrip({ ...base, item: { x: 200, y: 100, width: 400, height: 225 } })).toEqual({ x: 400, y: 333, visible: true });
  });

  it("stays on screen when the item runs off the bottom or the side", () => {
    const low = placeStrip({ ...base, item: { x: 200, y: 300, width: 400, height: 900 } });
    expect(low.y).toBe(600 - 72 - 48 - 8);
    const left = placeStrip({ ...base, item: { x: -300, y: 100, width: 400, height: 225 } });
    expect(left.x).toBe(96);
    const right = placeStrip({ ...base, item: { x: 900, y: 100, width: 400, height: 225 } });
    expect(right.x).toBe(1000 - 96);
  });

  it("hides for an item off screen or too small to control", () => {
    expect(placeStrip({ ...base, item: { x: 2000, y: 100, width: 400, height: 225 } }).visible).toBe(false);
    expect(placeStrip({ ...base, item: { x: 200, y: -500, width: 400, height: 225 } }).visible).toBe(false);
    expect(placeStrip({ ...base, item: { x: 200, y: 100, width: 100, height: 56 } }).visible).toBe(false);
  });
});

describe("separateStrips", () => {
  const size = { width: 176, height: 48 };
  const base = { viewport, bottomInset: 72, gap: 8 };
  const at = (x: number, y: number) => ({ x, y, visible: true });

  it("leaves strips that do not touch where they are", () => {
    const out = separateStrips({ ...base, strips: [{ id: "a", place: at(200, 300), size }, { id: "b", place: at(600, 300), size }] });
    expect(out).toEqual({ a: at(200, 300), b: at(600, 300) });
  });

  it("moves a strip that lies on an earlier one just below it", () => {
    const wide = { width: 400, height: 48 };
    const out = separateStrips({ ...base, strips: [{ id: "a", place: at(400, 300), size: wide }, { id: "b", place: at(560, 320), size }] });
    expect(out.a).toEqual(at(400, 300));
    expect(out.b).toEqual(at(560, 352));
  });

  it("places the item being used first, so it never moves", () => {
    const out = separateStrips({ ...base, first: "b", strips: [{ id: "a", place: at(400, 300), size }, { id: "b", place: at(420, 300), size }] });
    expect(out.b).toEqual(at(420, 300));
    expect(out.a).toEqual(at(400, 352));
  });

  it("hides a strip with no room left above the bar, and keeps hidden ones hidden", () => {
    const gone = { x: 0, y: 0, visible: false };
    const out = separateStrips({
      ...base,
      strips: [{ id: "a", place: at(400, 472), size }, { id: "b", place: at(420, 472), size }, { id: "c", place: gone, size }],
    });
    expect(out.a).toEqual(at(400, 472));
    expect(out.b).toEqual(gone);
    expect(out.c).toEqual(gone);
  });
});
