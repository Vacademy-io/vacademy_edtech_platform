/**
 * Class-notes ink: a read-only renderer for the strokes a teacher wrote over a
 * deck slide in class. Dependency-free on purpose (canvas 2D only, no app
 * imports) so it can be tested and reasoned about on its own.
 *
 * Stroke format (`strokes_json`, a JSON string):
 *   {"v":1,"strokes":[{"t":"pen"|"hl","c":"#rrggbb","w":0.004,"p":[x0,y0,x1,y1,...]}]}
 * Coordinates and width are fractions (0..1) of the SLIDE rect — the
 * letterboxed image box, not the stage. "hl" is a highlighter, drawn at 35%
 * opacity. Ink is keyed per deck slide (0-based), not per build step.
 */

export type InkTool = "pen" | "hl";

export interface InkStroke {
  t: InkTool;
  /** "#rrggbb" */
  c: string;
  /** Line width as a fraction of the slide rect's width. */
  w: number;
  /** Flat [x0, y0, x1, y1, ...] in slide-rect fractions. Always an even length ≥ 2. */
  p: number[];
}

/** The letterboxed slide box inside the stage, in CSS pixels. */
export interface FitRect {
  l: number;
  t: number;
  w: number;
  h: number;
}

export const INK_FORMAT_VERSION = 1;
export const HIGHLIGHTER_OPACITY = 0.35;
export const DEFAULT_STROKE_WIDTH = 0.004;
/** A stroke wider than this fraction of the slide is treated as bad data. */
export const MAX_STROKE_WIDTH = 0.2;
/** Used only when a stroke carries no usable colour. */
export const FALLBACK_STROKE_COLOR = "#000000"; // design-lint-ignore: canvas ink data, not a UI colour

const HEX_COLOR = /^#[0-9a-f]{6}$/i;

function parseOneStroke(raw: unknown): InkStroke | null {
  if (!raw || typeof raw !== "object") return null;
  const s = raw as Record<string, unknown>;
  if (s.t !== "pen" && s.t !== "hl") return null;
  if (!Array.isArray(s.p)) return null;

  const p: number[] = [];
  for (let i = 0; i + 1 < s.p.length; i += 2) {
    const x = s.p[i];
    const y = s.p[i + 1];
    if (typeof x !== "number" || typeof y !== "number") continue;
    if (!Number.isFinite(x) || !Number.isFinite(y)) continue;
    p.push(x, y);
  }
  if (p.length < 2) return null;

  const w =
    typeof s.w === "number" && Number.isFinite(s.w) && s.w > 0
      ? Math.min(s.w, MAX_STROKE_WIDTH)
      : DEFAULT_STROKE_WIDTH;
  const c = typeof s.c === "string" && HEX_COLOR.test(s.c) ? s.c : FALLBACK_STROKE_COLOR;
  return { t: s.t, c, w, p };
}

/**
 * Parses one page's `strokes_json`. Never throws: anything it cannot read
 * (not a string, bad JSON, another format version, a broken stroke) is dropped,
 * so bad ink can only ever mean "less ink", never a broken player.
 */
export function parseStrokesJson(raw: unknown): InkStroke[] {
  if (typeof raw !== "string" || raw.trim() === "") return [];
  let doc: unknown;
  try {
    doc = JSON.parse(raw);
  } catch {
    return [];
  }
  if (!doc || typeof doc !== "object") return [];
  const { v, strokes } = doc as { v?: unknown; strokes?: unknown };
  if (v !== INK_FORMAT_VERSION || !Array.isArray(strokes)) return [];
  const out: InkStroke[] = [];
  for (const item of strokes) {
    const stroke = parseOneStroke(item);
    if (stroke) out.push(stroke);
  }
  return out;
}

/**
 * Builds the slide-index → strokes map from the API's `ink` list. Pages with a
 * bad key or no readable strokes are left out.
 */
export function buildInkPages(ink: unknown): Map<number, InkStroke[]> {
  const pages = new Map<number, InkStroke[]>();
  if (!Array.isArray(ink)) return pages;
  for (const entry of ink) {
    if (!entry || typeof entry !== "object") continue;
    const { page_key: key, strokes_json: json } = entry as {
      page_key?: unknown;
      strokes_json?: unknown;
    };
    if (typeof key !== "number" || !Number.isInteger(key) || key < 0) continue;
    const strokes = parseStrokesJson(json);
    if (strokes.length) pages.set(key, strokes);
  }
  return pages;
}

/**
 * Maps a stroke's normalized points to pixels inside a box of `width` × `height`
 * whose top-left sits at (`offsetX`, `offsetY`). Returns a flat [x, y, ...] list.
 */
export function mapPointsToRect(
  points: readonly number[],
  width: number,
  height: number,
  offsetX = 0,
  offsetY = 0
): number[] {
  const out: number[] = [];
  for (let i = 0; i + 1 < points.length; i += 2) {
    out.push(offsetX + (points[i] as number) * width, offsetY + (points[i + 1] as number) * height);
  }
  return out;
}

/** Same mapping against the player's letterboxed slide rect, in stage coordinates. */
export function mapPointsToFit(points: readonly number[], fit: FitRect): number[] {
  return mapPointsToRect(points, fit.w, fit.h, fit.l, fit.t);
}

/** Line width in pixels: `w` is a fraction of the slide rect's width. */
export function strokeWidthPx(stroke: Pick<InkStroke, "w">, rectWidth: number): number {
  return Math.max(1, stroke.w * rectWidth);
}

/**
 * Draws strokes into a context whose origin is the slide rect's top-left and
 * whose drawing area is `width` × `height` (CSS pixels — apply any device-pixel
 * scale to the context before calling). Clears that area first.
 */
export function drawStrokes(
  ctx: CanvasRenderingContext2D,
  strokes: readonly InkStroke[],
  width: number,
  height: number
): void {
  ctx.clearRect(0, 0, width, height);
  if (width <= 0 || height <= 0) return;
  ctx.save();
  ctx.lineCap = "round";
  ctx.lineJoin = "round";
  for (const stroke of strokes) {
    const pts = mapPointsToRect(stroke.p, width, height);
    const lineWidth = strokeWidthPx(stroke, width);
    ctx.globalAlpha = stroke.t === "hl" ? HIGHLIGHTER_OPACITY : 1;
    ctx.strokeStyle = stroke.c;
    ctx.fillStyle = stroke.c;
    ctx.lineWidth = lineWidth;
    ctx.beginPath();
    if (pts.length === 2) {
      // A tap: a single point has no length, so draw a dot.
      ctx.arc(pts[0] as number, pts[1] as number, lineWidth / 2, 0, Math.PI * 2);
      ctx.fill();
      continue;
    }
    ctx.moveTo(pts[0] as number, pts[1] as number);
    for (let i = 2; i + 1 < pts.length; i += 2) {
      ctx.lineTo(pts[i] as number, pts[i + 1] as number);
    }
    // One path per stroke, so a highlighter crossing itself does not darken.
    ctx.stroke();
  }
  ctx.restore();
}

/**
 * Sizes the canvas backing store for the slide rect at the given pixel ratio and
 * redraws. Safe to call on every resize; does nothing without a 2D context.
 */
export function renderInk(
  canvas: HTMLCanvasElement,
  strokes: readonly InkStroke[],
  width: number,
  height: number,
  pixelRatio = 1
): void {
  const ratio = Number.isFinite(pixelRatio) && pixelRatio > 0 ? pixelRatio : 1;
  const pxW = Math.max(1, Math.round(width * ratio));
  const pxH = Math.max(1, Math.round(height * ratio));
  if (canvas.width !== pxW) canvas.width = pxW;
  if (canvas.height !== pxH) canvas.height = pxH;
  const ctx = canvas.getContext("2d");
  if (!ctx) return;
  ctx.setTransform(ratio, 0, 0, ratio, 0, 0);
  drawStrokes(ctx, strokes, width, height);
}
