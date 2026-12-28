/**
 * Pure helpers behind the spreadsheet editor's Excel-like input: wheel
 * scrolling. No DOM or Fortune-sheet here, so all of it is unit tested.
 * Identical in both apps.
 */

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
