/**
 * Pure helpers behind the spreadsheet editor's Excel-like input: numbers typed
 * the accounting way, arrow-key cell references in a formula, and wheel
 * scrolling. No DOM or Fortune-sheet here, so all of it is unit tested.
 * Identical in both apps.
 */
import { toA1, type CellPos } from "./a1";

export type TypedNumber = {
  /** What the cell should receive instead of the typed text ("-30000"). */
  text: string;
  value: number;
  /** Number format that keeps the look the learner typed ("#,##0;(#,##0)"). */
  format: string;
};

const WESTERN_GROUPS = /^\d{1,3}(,\d{3})+$/;
const INDIAN_GROUPS = /^\d{1,2}(,\d{2})+,\d{3}$/;

/** Digits with an optional, correctly placed Western or Indian grouping ("30000", "30,000", "1,20,000"). */
const isGroupedInteger = (int: string): boolean =>
  /^\d+$/.test(int) || WESTERN_GROUPS.test(int) || INDIAN_GROUPS.test(int);

const positivePattern = (grouped: boolean, decimals: number): string =>
  `${grouped ? "#,##0" : "0"}${decimals > 0 ? `.${"0".repeat(decimals)}` : ""}`;

/**
 * Numbers the grid would otherwise keep as text:
 *  - an accounting negative in brackets: "(30,000)", "( 1,250.50 )", "(30000)";
 *  - Indian digit grouping: "1,20,000", "-12,34,567.5".
 * Western "30,000", plain numbers and anything else return null (the grid
 * already reads those, or they are text).
 */
export function normaliseTypedNumber(raw: string): TypedNumber | null {
  const text = raw.replace(/\u00a0/g, " ").trim();
  if (!text) return null;

  const bracket = /^\(\s*(\d[\d,]*)(?:\.(\d+))?\s*\)$/.exec(text);
  if (bracket) {
    const int = bracket[1] ?? "";
    const dec = bracket[2] ?? "";
    if (!isGroupedInteger(int)) return null;
    const value = -Number(`${int.replace(/,/g, "")}${dec ? `.${dec}` : ""}`);
    if (!Number.isFinite(value)) return null;
    const pos = positivePattern(int.includes(","), dec.length);
    return { text: String(value), value, format: `${pos};(${pos})` };
  }

  const indian = /^(-?)(\d[\d,]*)(?:\.(\d+))?$/.exec(text);
  if (indian) {
    const int = indian[2] ?? "";
    const dec = indian[3] ?? "";
    if (!INDIAN_GROUPS.test(int)) return null;
    const value = Number(`${indian[1] ?? ""}${int.replace(/,/g, "")}${dec ? `.${dec}` : ""}`);
    if (!Number.isFinite(value)) return null;
    return { text: String(value), value, format: positivePattern(true, dec.length) };
  }
  return null;
}

/** Characters after which a formula expects a cell reference (Excel "point" mode). */
const POINT_AFTER = /[=+\-*/^(,:<>&]\s*$/;

/** True when an arrow key in this formula text should pick a cell instead of moving the caret. */
export const canStartPointing = (formula: string): boolean =>
  formula.startsWith("=") && POINT_AFTER.test(formula);

export type PointKey = "ArrowUp" | "ArrowDown" | "ArrowLeft" | "ArrowRight";

export const isPointKey = (key: string): key is PointKey =>
  key === "ArrowUp" || key === "ArrowDown" || key === "ArrowLeft" || key === "ArrowRight";

/** One step from `from`, kept inside the sheet (0-based; `maxRow`/`maxCol` inclusive). */
export function stepCell(from: CellPos, key: PointKey, maxRow: number, maxCol: number): CellPos {
  const r = from.r + (key === "ArrowDown" ? 1 : key === "ArrowUp" ? -1 : 0);
  const c = from.c + (key === "ArrowRight" ? 1 : key === "ArrowLeft" ? -1 : 0);
  return { r: Math.min(Math.max(r, 0), Math.max(maxRow, 0)), c: Math.min(Math.max(c, 0), Math.max(maxCol, 0)) };
}

/** "B3" for one cell, "B3:C5" (top-left first) for a range. */
export function pointRef(anchor: CellPos, cell: CellPos): string {
  if (anchor.r === cell.r && anchor.c === cell.c) return toA1(cell.r, cell.c);
  const top = Math.min(anchor.r, cell.r);
  const left = Math.min(anchor.c, cell.c);
  const bottom = Math.max(anchor.r, cell.r);
  const right = Math.max(anchor.c, cell.c);
  return `${toA1(top, left)}:${toA1(bottom, right)}`;
}

export type WheelInput = { deltaX: number; deltaY: number; deltaMode: number; shiftKey: boolean };

/**
 * Wheel deltas in pixels. Lines (Firefox) count as `linePx`, pages as
 * `pagePx`. Shift + a vertical-only wheel scrolls sideways, as in Excel.
 */
export function wheelPixels(e: WheelInput, linePx: number, pagePx: number): { dx: number; dy: number } {
  const unit = e.deltaMode === 1 ? linePx : e.deltaMode === 2 ? pagePx : 1;
  let dx = e.deltaX * unit;
  let dy = e.deltaY * unit;
  if (e.shiftKey && dx === 0) {
    dx = dy;
    dy = 0;
  }
  return { dx, dy };
}

/** Whether a scroll box can still move by `delta` (negative = up/left). */
export function canScroll(position: number, viewport: number, content: number, delta: number): boolean {
  if (delta < 0) return position > 0;
  if (delta > 0) return position + viewport < content - 1;
  return false;
}
