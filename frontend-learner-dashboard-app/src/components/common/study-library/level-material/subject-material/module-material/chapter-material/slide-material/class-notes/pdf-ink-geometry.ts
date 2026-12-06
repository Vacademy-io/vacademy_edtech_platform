/**
 * Pure geometry for class-notes ink on a PDF page layer. No app imports.
 *
 * Ink is stored against the page as the teacher saw it (not turned by hand).
 * The viewer's page layer changes size with zoom and swaps width and height
 * when the learner turns the page a quarter, so the ink canvas is always laid
 * out at the page's unturned size and then turned with the page.
 */

/** Any angle as 0, 90, 180 or 270; anything that is not a quarter turn is null. */
export function quarterTurn(degrees: unknown): 0 | 90 | 180 | 270 | null {
  if (typeof degrees !== "number" || !Number.isFinite(degrees)) return null;
  const turned = ((degrees % 360) + 360) % 360;
  return turned === 0 || turned === 90 || turned === 180 || turned === 270 ? turned : null;
}

export interface InkBox {
  left: number;
  top: number;
  width: number;
  height: number;
  /** Clockwise turn to apply about the box centre. */
  rotate: 0 | 90 | 180 | 270;
}

/**
 * Where the ink canvas goes inside a page layer of `layerWidth` × `layerHeight`
 * that the learner has turned by `rotation` degrees. The box has the page's
 * unturned size and shares the layer's centre, so turning it about its own
 * centre lands it exactly on the turned page. Null when the layer has no size
 * or the angle is not a quarter turn (the caller then draws nothing).
 */
export function inkBoxForLayer(
  layerWidth: number,
  layerHeight: number,
  rotation: unknown
): InkBox | null {
  const rotate = quarterTurn(rotation);
  if (rotate === null) return null;
  if (!(layerWidth > 0) || !(layerHeight > 0)) return null;
  if (!Number.isFinite(layerWidth) || !Number.isFinite(layerHeight)) return null;
  const sideways = rotate === 90 || rotate === 270;
  const width = sideways ? layerHeight : layerWidth;
  const height = sideways ? layerWidth : layerHeight;
  return {
    left: (layerWidth - width) / 2,
    top: (layerHeight - height) / 2,
    width,
    height,
    rotate,
  };
}

/** Backing-store pixels one page's ink canvas may use (under iOS's canvas limit). */
export const MAX_INK_CANVAS_PIXELS = 12_000_000;

/**
 * The device pixel ratio to draw at, lowered when a zoomed-in page would
 * otherwise need a canvas too large for the device.
 */
export function cappedPixelRatio(
  width: number,
  height: number,
  devicePixelRatio: number,
  maxPixels: number = MAX_INK_CANVAS_PIXELS
): number {
  const ratio = Number.isFinite(devicePixelRatio) && devicePixelRatio > 0 ? devicePixelRatio : 1;
  const area = width * height;
  if (!(area > 0) || !Number.isFinite(area)) return ratio;
  return Math.min(ratio, Math.sqrt(maxPixels / area));
}
