/**
 * Viewport maths for the read-only board. Pure — see the tests.
 *
 * Same convention as the teacher's canvas, so a saved view means the same thing:
 *   screen = (scene + scroll) × zoom
 */
import type { BoardView, SceneBox } from "./board-scene";

export interface Rect {
  x: number;
  y: number;
  width: number;
  height: number;
}
export interface Size {
  width: number;
  height: number;
}
export interface Point {
  x: number;
  y: number;
}

export const MIN_ZOOM = 0.05;
export const MAX_ZOOM = 8;
/** Zoom buttons and keys move by this factor. */
export const ZOOM_STEP = 1.25;

export const DEFAULT_VIEW: BoardView = { scrollX: 0, scrollY: 0, zoom: 1 };

export function clampZoom(zoom: number): number {
  if (!Number.isFinite(zoom) || !(zoom > 0)) return 1;
  return Math.min(MAX_ZOOM, Math.max(MIN_ZOOM, zoom));
}

export function sceneToScreen(point: Point, view: BoardView): Point {
  return { x: (point.x + view.scrollX) * view.zoom, y: (point.y + view.scrollY) * view.zoom };
}

export function screenToScene(point: Point, view: BoardView): Point {
  return { x: point.x / view.zoom - view.scrollX, y: point.y / view.zoom - view.scrollY };
}

export function rectToScreen(rect: Rect, view: BoardView): Rect {
  return {
    x: (rect.x + view.scrollX) * view.zoom,
    y: (rect.y + view.scrollY) * view.zoom,
    width: rect.width * view.zoom,
    height: rect.height * view.zoom,
  };
}

/** The part of the scene the viewport shows. */
export function visibleSceneRect(view: BoardView, viewport: Size): Rect {
  return {
    x: -view.scrollX,
    y: -view.scrollY,
    width: viewport.width / view.zoom,
    height: viewport.height / view.zoom,
  };
}

/** Move the board by a drag of `dx`, `dy` screen pixels. */
export function panBy(view: BoardView, dx: number, dy: number): BoardView {
  return { ...view, scrollX: view.scrollX + dx / view.zoom, scrollY: view.scrollY + dy / view.zoom };
}

/** Zoom to `zoom`, keeping whatever is under the screen point `at` under it. */
export function zoomAt(view: BoardView, at: Point, zoom: number): BoardView {
  const next = clampZoom(zoom);
  const anchor = screenToScene(at, view);
  return { zoom: next, scrollX: at.x / next - anchor.x, scrollY: at.y / next - anchor.y };
}

/**
 * Two fingers: the scene point that was under the first midpoint stays under
 * the fingers as they move, and the zoom follows their distance.
 */
export function pinchView(
  start: BoardView,
  startMid: Point,
  startDistance: number,
  mid: Point,
  distance: number
): BoardView {
  const ratio = startDistance > 0 && distance > 0 ? distance / startDistance : 1;
  const zoom = clampZoom(start.zoom * ratio);
  const anchor = screenToScene(startMid, start);
  return { zoom, scrollX: mid.x / zoom - anchor.x, scrollY: mid.y / zoom - anchor.y };
}

/** The axis-aligned box around a (possibly turned) scene box. */
export function boundsOfBox(box: SceneBox): Rect {
  if (!box.angle) return { x: box.x, y: box.y, width: box.width, height: box.height };
  const cos = Math.abs(Math.cos(box.angle));
  const sin = Math.abs(Math.sin(box.angle));
  const width = box.width * cos + box.height * sin;
  const height = box.width * sin + box.height * cos;
  return {
    x: box.x + (box.width - width) / 2,
    y: box.y + (box.height - height) / 2,
    width,
    height,
  };
}

export function unionRects(rects: readonly Rect[]): Rect | null {
  let minX = Infinity;
  let minY = Infinity;
  let maxX = -Infinity;
  let maxY = -Infinity;
  for (const r of rects) {
    if (![r.x, r.y, r.width, r.height].every(Number.isFinite)) continue;
    minX = Math.min(minX, r.x);
    minY = Math.min(minY, r.y);
    maxX = Math.max(maxX, r.x + r.width);
    maxY = Math.max(maxY, r.y + r.height);
  }
  if (!Number.isFinite(minX) || !Number.isFinite(minY)) return null;
  return { x: minX, y: minY, width: maxX - minX, height: maxY - minY };
}

export function rectsIntersect(a: Rect, b: Rect): boolean {
  return a.x < b.x + b.width && a.x + a.width > b.x && a.y < b.y + b.height && a.y + a.height > b.y;
}

export function intersectionArea(a: Rect, b: Rect): number {
  const w = Math.min(a.x + a.width, b.x + b.width) - Math.max(a.x, b.x);
  const h = Math.min(a.y + a.height, b.y + b.height) - Math.max(a.y, b.y);
  return w > 0 && h > 0 ? w * h : 0;
}

export interface FitOptions {
  /** Screen pixels kept clear around the rect (each side). */
  padding?: number | { top: number; right: number; bottom: number; left: number };
  /** Never zoom in past this to fill the screen with something small. */
  maxZoom?: number;
}

/** The view that shows `rect` whole and centred in the viewport. */
export function fitRect(rect: Rect, viewport: Size, options: FitOptions = {}): BoardView {
  const pad =
    typeof options.padding === "number" || options.padding === undefined
      ? {
          top: options.padding ?? 0,
          right: options.padding ?? 0,
          bottom: options.padding ?? 0,
          left: options.padding ?? 0,
        }
      : options.padding;
  const roomW = Math.max(1, viewport.width - pad.left - pad.right);
  const roomH = Math.max(1, viewport.height - pad.top - pad.bottom);
  const w = Math.max(1, rect.width);
  const h = Math.max(1, rect.height);
  const zoom = clampZoom(Math.min(roomW / w, roomH / h, options.maxZoom ?? MAX_ZOOM));
  const centreX = pad.left + roomW / 2;
  const centreY = pad.top + roomH / 2;
  return {
    zoom,
    scrollX: centreX / zoom - (rect.x + rect.width / 2),
    scrollY: centreY / zoom - (rect.y + rect.height / 2),
  };
}

export function easeInOut(t: number): number {
  const x = Math.min(1, Math.max(0, t));
  return x < 0.5 ? 4 * x * x * x : 1 - Math.pow(-2 * x + 2, 3) / 2;
}

/**
 * A point on the way from one view to another (`t` 0..1): the centre of the
 * screen travels in a straight line across the board while the zoom changes
 * evenly on a log scale, so the move reads as one smooth glide.
 */
export function interpolateView(from: BoardView, to: BoardView, t: number, viewport: Size): BoardView {
  if (t <= 0) return from;
  if (t >= 1) return to;
  const mid = { x: viewport.width / 2, y: viewport.height / 2 };
  const a = screenToScene(mid, from);
  const b = screenToScene(mid, to);
  const zoom = clampZoom(from.zoom * Math.pow(to.zoom / from.zoom, t));
  const cx = a.x + (b.x - a.x) * t;
  const cy = a.y + (b.y - a.y) * t;
  return { zoom, scrollX: mid.x / zoom - cx, scrollY: mid.y / zoom - cy };
}

/**
 * Which rect the learner is looking at: the one that fills most of the screen,
 * or of which most is on screen, whichever is larger; ties go to the one whose
 * centre is nearest the middle. -1 when none is on screen.
 */
export function currentRectIndex(rects: readonly Rect[], view: BoardView, viewport: Size): number {
  const visible = visibleSceneRect(view, viewport);
  const visibleArea = visible.width * visible.height;
  const cx = visible.x + visible.width / 2;
  const cy = visible.y + visible.height / 2;
  let best = -1;
  let bestScore = 0;
  let bestDistance = Infinity;
  rects.forEach((rect, index) => {
    const overlap = intersectionArea(rect, visible);
    if (!(overlap > 0)) return;
    const area = rect.width * rect.height;
    const score = Math.max(area > 0 ? overlap / area : 0, visibleArea > 0 ? overlap / visibleArea : 0);
    const distance = Math.hypot(rect.x + rect.width / 2 - cx, rect.y + rect.height / 2 - cy);
    if (score > bestScore + 0.001 || (Math.abs(score - bestScore) <= 0.001 && distance < bestDistance)) {
      best = index;
      bestScore = score;
      bestDistance = distance;
    }
  });
  return best;
}

export type WheelIntent = { kind: "zoom"; factor: number } | { kind: "pan"; dx: number; dy: number };

/**
 * What a wheel event means, as on the teacher's canvas: Ctrl/⌘ + wheel (which
 * is also what a trackpad pinch sends) zooms; a plain wheel or two-finger
 * scroll moves the board. `deltaMode` 1 is lines, 2 is pages.
 */
export function wheelIntent(event: {
  deltaX: number;
  deltaY: number;
  deltaMode?: number;
  ctrlKey?: boolean;
  metaKey?: boolean;
  shiftKey?: boolean;
}): WheelIntent {
  const unit = event.deltaMode === 1 ? 16 : event.deltaMode === 2 ? 400 : 1;
  const dx = event.deltaX * unit;
  const dy = event.deltaY * unit;
  if (event.ctrlKey || event.metaKey) {
    const clamped = Math.max(-100, Math.min(100, dy));
    return { kind: "zoom", factor: Math.exp(-clamped * 0.01) };
  }
  if (event.shiftKey && !dx) return { kind: "pan", dx: -dy, dy: 0 };
  return { kind: "pan", dx: -dx, dy: -dy };
}

export interface StripPlacement {
  /** Centre of the strip, screen pixels. */
  x: number;
  /** Top of the strip, screen pixels. */
  y: number;
  visible: boolean;
}

/**
 * Where a placed item's control strip sits: centred just under the item,
 * pulled back inside the screen when the item runs off it, and hidden when the
 * item is off screen or too small on screen to be worth controlling.
 */
export function placeStrip(input: {
  item: Rect;
  strip: Size;
  viewport: Size;
  /** Space at the bottom kept for the viewer's own bar. */
  bottomInset: number;
  topInset: number;
  gap: number;
  minItemWidth: number;
}): StripPlacement {
  const { item, strip, viewport, bottomInset, topInset, gap, minItemWidth } = input;
  const onScreen =
    item.x < viewport.width && item.x + item.width > 0 && item.y < viewport.height - bottomInset && item.y + item.height > topInset;
  if (!onScreen || item.width < minItemWidth) return { x: 0, y: 0, visible: false };
  const half = strip.width / 2;
  const minX = half + gap;
  const maxX = viewport.width - half - gap;
  const x = maxX < minX ? viewport.width / 2 : Math.min(maxX, Math.max(minX, item.x + item.width / 2));
  const below = item.y + item.height + gap;
  const lowest = viewport.height - bottomInset - strip.height - gap;
  const y = Math.max(topInset + gap, Math.min(below, lowest));
  return { x, y, visible: true };
}

/**
 * Keeps the strips of neighbouring items off each other. Each strip keeps the
 * spot `placeStrip` gave it unless that lies on a strip placed before it; then
 * it moves just below that strip, and hides when there is no room left above
 * the viewer's bar. The `first` strip (the item being used) is placed first,
 * so it never moves; the others keep the order they were given.
 */
export function separateStrips(input: {
  strips: ReadonlyArray<{ id: string; place: StripPlacement; size: Size }>;
  viewport: Size;
  bottomInset: number;
  gap: number;
  first?: string | null;
  /** Room kept between two strips. */
  spacing?: number;
}): Record<string, StripPlacement> {
  const { viewport, bottomInset, gap } = input;
  const spacing = input.spacing ?? 4;
  const result: Record<string, StripPlacement> = {};
  const taken: Rect[] = [];
  const ordered = input.strips
    .filter((strip) => strip.id === input.first)
    .concat(input.strips.filter((strip) => strip.id !== input.first));
  for (const strip of ordered) {
    if (!strip.place.visible) {
      result[strip.id] = strip.place;
      continue;
    }
    const lowest = viewport.height - bottomInset - strip.size.height - gap;
    const x = strip.place.x - strip.size.width / 2;
    let y = strip.place.y;
    let fits = true;
    for (let tries = 0; tries <= taken.length; tries += 1) {
      const blocker = taken.find(
        (other) =>
          x < other.x + other.width + spacing &&
          x + strip.size.width + spacing > other.x &&
          y < other.y + other.height + spacing &&
          y + strip.size.height + spacing > other.y
      );
      if (!blocker) break;
      y = blocker.y + blocker.height + spacing;
      if (y > lowest) {
        fits = false;
        break;
      }
    }
    if (!fits) {
      result[strip.id] = { x: 0, y: 0, visible: false };
      continue;
    }
    result[strip.id] = { x: strip.place.x, y, visible: true };
    taken.push({ x, y, width: strip.size.width, height: strip.size.height });
  }
  return result;
}
