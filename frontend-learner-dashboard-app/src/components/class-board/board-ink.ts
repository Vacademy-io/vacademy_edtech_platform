/**
 * The drawing layer: everything the teacher drew (ink, shapes, text, images,
 * frames) as ONE static SVG, made with the canvas library's own exporter so it
 * looks exactly as it does on the teacher's board, and vector so it stays sharp
 * at any zoom.
 *
 * The exporter crops to the drawing and does not say where the crop sits on the
 * board. Two invisible anchor elements pin that down: they are placed at the
 * corners of a box that safely contains everything, so the crop IS that box —
 * and the first anchor's position in the exported SVG is read back as a check.
 *
 * The geometry helpers are pure (see the tests); only `renderInkSvg` touches
 * the canvas library, which is loaded on demand.
 */
import { recolourForTheme } from "./board-dark";
import type { InkElement } from "./board-scene";
import type { Rect } from "./board-viewport";

/** Extra room around the drawing: frame names sit above frames, strokes have width, arrows have heads. */
export const INK_MARGIN = 160;
const ANCHOR_SIZE = 1;
export const ANCHOR_ID_A = "vboard-anchor-a";
export const ANCHOR_ID_B = "vboard-anchor-b";

const finite = (value: unknown): number | null =>
  typeof value === "number" && Number.isFinite(value) ? value : null;

/**
 * A box that certainly contains one element however it is turned: its own box
 * (or the box of its points, for lines and freehand), grown to the circle
 * around it. Null when the element has no usable geometry.
 */
export function looseElementBounds(element: Record<string, unknown>): Rect | null {
  const x = finite(element.x);
  const y = finite(element.y);
  if (x === null || y === null) return null;
  let minX = x;
  let minY = y;
  let maxX = x + (finite(element.width) ?? 0);
  let maxY = y + (finite(element.height) ?? 0);
  if (maxX < minX) [minX, maxX] = [maxX, minX];
  if (maxY < minY) [minY, maxY] = [maxY, minY];
  if (Array.isArray(element.points)) {
    for (const point of element.points) {
      if (!Array.isArray(point)) continue;
      const px = finite(point[0]);
      const py = finite(point[1]);
      if (px === null || py === null) continue;
      minX = Math.min(minX, x + px);
      maxX = Math.max(maxX, x + px);
      minY = Math.min(minY, y + py);
      maxY = Math.max(maxY, y + py);
    }
  }
  const stroke = Math.max(0, finite(element.strokeWidth) ?? 0);
  const cx = (minX + maxX) / 2;
  const cy = (minY + maxY) / 2;
  const turned = !!finite(element.angle);
  const halfW = (maxX - minX) / 2;
  const halfH = (maxY - minY) / 2;
  const reachX = (turned ? Math.hypot(halfW, halfH) : halfW) + stroke;
  const reachY = (turned ? Math.hypot(halfW, halfH) : halfH) + stroke;
  return { x: cx - reachX, y: cy - reachY, width: reachX * 2, height: reachY * 2 };
}

/** The box the exported SVG will cover: everything drawn, plus the margin. Null for nothing drawn. */
export function inkExportBox(elements: readonly Record<string, unknown>[]): Rect | null {
  let minX = Infinity;
  let minY = Infinity;
  let maxX = -Infinity;
  let maxY = -Infinity;
  for (const element of elements) {
    const box = looseElementBounds(element);
    if (!box) continue;
    minX = Math.min(minX, box.x);
    minY = Math.min(minY, box.y);
    maxX = Math.max(maxX, box.x + box.width);
    maxY = Math.max(maxY, box.y + box.height);
  }
  if (!Number.isFinite(minX) || !Number.isFinite(minY)) return null;
  return {
    x: Math.floor(minX - INK_MARGIN),
    y: Math.floor(minY - INK_MARGIN),
    width: Math.ceil(maxX - minX + INK_MARGIN * 2),
    height: Math.ceil(maxY - minY + INK_MARGIN * 2),
  };
}

function anchor(id: string, x: number, y: number): Record<string, unknown> {
  return {
    id,
    type: "rectangle",
    x,
    y,
    width: ANCHOR_SIZE,
    height: ANCHOR_SIZE,
    angle: 0,
    strokeColor: "transparent",
    backgroundColor: "transparent",
    fillStyle: "solid",
    strokeWidth: 1,
    strokeStyle: "solid",
    roughness: 0,
    opacity: 0,
    groupIds: [],
    frameId: null,
    roundness: null,
    seed: 1,
    version: 1,
    versionNonce: 1,
    isDeleted: false,
    boundElements: null,
    updated: 1,
    link: null,
    locked: true,
    index: null,
  };
}

/** The two invisible corner elements for an export box (first one at its top-left). */
export function anchorElements(box: Rect): Record<string, unknown>[] {
  return [
    anchor(ANCHOR_ID_A, box.x, box.y),
    anchor(ANCHOR_ID_B, box.x + box.width - ANCHOR_SIZE, box.y + box.height - ANCHOR_SIZE),
  ];
}

/** True when the drawing has text in it (written text, or a frame's name). */
export function hasText(elements: readonly { type: string }[]): boolean {
  return elements.some(
    (element) => element.type === "text" || element.type === "frame" || element.type === "magicframe"
  );
}

/** `translate(x y)` of the first drawn group in an exported SVG, or null. */
export function firstTranslate(svgMarkupOrTransform: string): { x: number; y: number } | null {
  const match = /translate\(\s*(-?[\d.]+(?:e-?\d+)?)[\s,]+(-?[\d.]+(?:e-?\d+)?)\s*\)/i.exec(
    svgMarkupOrTransform
  );
  if (!match) return null;
  const x = Number(match[1]);
  const y = Number(match[2]);
  return Number.isFinite(x) && Number.isFinite(y) ? { x, y } : null;
}

/**
 * Where an exported SVG of `svgWidth` × `svgHeight` sits on the board. With the
 * anchors in place it is the export box itself; if the exporter cropped
 * differently (something reached past the box), the first anchor's position
 * inside the SVG still tells us exactly where the SVG's corner is.
 */
export function inkPlacement(
  box: Rect,
  svgWidth: number,
  svgHeight: number,
  anchorOffset: { x: number; y: number } | null
): Rect {
  const width = svgWidth > 0 && Number.isFinite(svgWidth) ? svgWidth : box.width;
  const height = svgHeight > 0 && Number.isFinite(svgHeight) ? svgHeight : box.height;
  if (!anchorOffset) return { x: box.x, y: box.y, width, height };
  return { x: box.x - anchorOffset.x, y: box.y - anchorOffset.y, width, height };
}

export interface InkLayer {
  svg: SVGSVGElement;
  /** Where the SVG sits on the board, in scene units. */
  rect: Rect;
}

/**
 * Renders the drawing to an SVG. Resolves null when there is nothing to draw;
 * rejects only if the canvas library cannot be loaded or cannot draw the scene
 * (the viewer then shows the board without its drawing layer).
 */
export async function renderInkSvg(
  elements: readonly InkElement[],
  files: Record<string, unknown>,
  options: {
    /**
     * Embed the canvas library's own fonts in the SVG so text looks as it does
     * on the teacher's board. The library downloads them, so this pass can be
     * slow or fail on a restricted network; without it text uses a device font.
     */
    inlineFonts?: boolean;
    /** A dark board: the drawing goes through the library's dark filter, as on the teacher's screen. */
    dark?: boolean;
  } = {}
): Promise<InkLayer | null> {
  if (!elements.length) return null;
  const box = inkExportBox(elements);
  if (!box) return null;
  const { exportToSvg, restoreElements } = await import("@excalidraw/excalidraw");
  type RestoreInput = Parameters<typeof restoreElements>[0];
  type ExportInput = Parameters<typeof exportToSvg>[0];
  // Anchors first, so the first drawn group in the SVG is the top-left anchor.
  // On a dark board, notes and highlighter are drawn in the colours that read
  // well through the dark filter, as on the teacher's screen (see board-dark.ts).
  const drawn = options.dark === true ? recolourForTheme(elements, "dark") : elements;
  const restored = restoreElements([...anchorElements(box), ...drawn] as unknown as RestoreInput, null);
  const svg = await exportToSvg({
    elements: restored.filter((element) => !element.isDeleted),
    appState: {
      exportBackground: false,
      exportWithDarkMode: options.dark === true,
      exportEmbedScene: false,
      frameRendering: { enabled: true, name: true, outline: true, clip: true },
    },
    files: files as ExportInput["files"],
    exportPadding: 0,
    renderEmbeddables: false,
    ...(options.inlineFonts ? {} : { skipInliningFonts: true as const }),
  });
  const viewBox = svg.viewBox?.baseVal;
  const width = viewBox && viewBox.width > 0 ? viewBox.width : Number(svg.getAttribute("width"));
  const height = viewBox && viewBox.height > 0 ? viewBox.height : Number(svg.getAttribute("height"));
  if (!svg.getAttribute("viewBox")) svg.setAttribute("viewBox", `0 0 ${width} ${height}`);
  let anchorOffset: { x: number; y: number } | null = null;
  for (let i = 0; i < svg.children.length; i += 1) {
    const group = svg.children.item(i);
    if (!group || group.tagName.toLowerCase() !== "g") continue;
    anchorOffset = firstTranslate(group.getAttribute("transform") ?? "");
    break;
  }
  svg.removeAttribute("width");
  svg.removeAttribute("height");
  svg.setAttribute("preserveAspectRatio", "none");
  svg.setAttribute("aria-hidden", "true");
  svg.setAttribute("focusable", "false");
  return { svg, rect: inkPlacement(box, width, height, anchorOffset) };
}
