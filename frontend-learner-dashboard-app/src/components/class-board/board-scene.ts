/**
 * The class board scene as the teacher's app saves it in `scene_json`, read for
 * the learner's read-only view. Pure: no React, no canvas library — see the tests.
 *
 * Saved shape (written by the admin app's board-scene.ts, the source of truth):
 *   { "v": 1,
 *     "elements": [ ...canvas elements, deleted ones already dropped... ],
 *     "app_state": { "view_background_color", "scroll_x", "scroll_y", "zoom",
 *                    "board_theme"?, "board_pattern"? },
 *     "files": { ...image files... } }
 *
 * Placed course content is an `embeddable` element carrying
 *   customData.vboard = { kind, slide_id, chapter_id, title, source, state }
 * with `source` / `state` flat per kind:
 *   deck  → source { base_url }            state { index }  (flat build-step index)
 *   pdf   → source { file_id }             state { page }   (0-based)
 *   video → source { url, source_type }    state { t }      (seconds)
 * Kinds added later:
 *   html / doc      → source {}                       state { y }  (scroll, px)
 *   youtube         → source { url, source_type }     state { t }  (a linked video)
 *   ai_video        → source { video_id }             state {}
 *   audio           → source { url, source_type }     state { t }
 *   question / quiz → source {}                       state { index, revealed }
 *   card            → source { slide_type, doc_type } state {}
 * `html`, `doc`, `question` and `quiz` carry no content: it is read with the
 * learner's own slides call for chapter_id, so a learner sees only what that
 * call gives them. A kind this build does not know is kept as an item with
 * `data: null` (shown as the quiet "not available" card).
 *
 * Nothing here throws: anything unreadable becomes "less on the board".
 */

export type BoardEmbedKind =
  | "deck"
  | "pdf"
  | "video"
  | "html"
  | "doc"
  | "youtube"
  | "ai_video"
  | "audio"
  | "question"
  | "quiz"
  | "card";

interface EmbedBase {
  slide_id: string;
  chapter_id: string | null;
  title: string;
  /** The batch the teacher took the item from; absent = the board's own batch. */
  package_session_id?: string;
}
export interface DeckEmbedData extends EmbedBase {
  kind: "deck";
  source: { base_url: string };
  state: { index: number };
}
export interface PdfEmbedData extends EmbedBase {
  kind: "pdf";
  /** A media file id, or a full URL. */
  source: { file_id: string };
  state: { page: number };
}
export interface VideoEmbedData extends EmbedBase {
  kind: "video";
  source: { url: string; source_type: string };
  state: { t: number };
}
export interface PageEmbedData extends EmbedBase {
  kind: "html" | "doc";
  source: Record<string, never>;
  state: { y: number };
}
export interface LinkVideoEmbedData extends EmbedBase {
  kind: "youtube";
  source: { url: string; source_type: string };
  state: { t: number };
}
export interface AiVideoEmbedData extends EmbedBase {
  kind: "ai_video";
  source: { video_id: string };
  state: Record<string, never>;
}
export interface AudioEmbedData extends EmbedBase {
  kind: "audio";
  source: { url: string; source_type: string };
  state: { t: number };
}
export interface QuestionEmbedData extends EmbedBase {
  kind: "question" | "quiz";
  source: Record<string, never>;
  state: { index: number; revealed: boolean };
}
export interface CardEmbedData extends EmbedBase {
  kind: "card";
  source: { slide_type: string; doc_type: string };
  state: Record<string, never>;
}
export type BoardEmbedData =
  | DeckEmbedData
  | PdfEmbedData
  | VideoEmbedData
  | PageEmbedData
  | LinkVideoEmbedData
  | AiVideoEmbedData
  | AudioEmbedData
  | QuestionEmbedData
  | CardEmbedData;

/** A box on the board, in scene units. `angle` is in radians, about the box centre. */
export interface SceneBox {
  x: number;
  y: number;
  width: number;
  height: number;
  angle: number;
}

/** One piece of placed course content. `data` is null when its reference is damaged. */
export interface BoardEmbedItem extends SceneBox {
  id: string;
  data: BoardEmbedData | null;
  /** Best title we have, even for a damaged reference. */
  title: string;
}

export interface BoardFrame extends SceneBox {
  id: string;
  /** The teacher's name for the frame; null when it was never named. */
  name: string | null;
}

/** A canvas element we pass through to the drawing layer untouched. */
export type InkElement = Record<string, unknown> & { id: string; type: string };

export interface BoardView {
  scrollX: number;
  scrollY: number;
  zoom: number;
}

/** A dark board shows the same drawing through the canvas library's dark filter. */
export type BoardTheme = "light" | "dark";
export type BoardPattern = "plain" | "grid" | "lines" | "dots";

export interface ParsedBoard {
  /**
   * `empty`: a board with nothing on it (never saved, or everything removed).
   * `unreadable`: scene_json was there but is not a board we can read.
   */
  status: "ok" | "empty" | "unreadable";
  /** Everything drawn: ink, shapes, text, images, frames. Never includes placed content. */
  ink: InkElement[];
  embeds: BoardEmbedItem[];
  frames: BoardFrame[];
  files: Record<string, unknown>;
  /** The board colour, painted behind everything. */
  background: string;
  /** Saved by newer teacher builds; a board without them is a plain light one. */
  theme: BoardTheme;
  pattern: BoardPattern;
  /** Where the teacher last had the board (their screen, not necessarily ours). */
  savedView: BoardView | null;
}

export const BOARD_BACKGROUND = "#ffffff"; // design-lint-ignore: board colour is scene data

const text = (value: unknown): string => (typeof value === "string" ? value : "");
const finite = (value: unknown): number | null =>
  typeof value === "number" && Number.isFinite(value) ? value : null;
const record = (value: unknown): Record<string, unknown> =>
  value && typeof value === "object" && !Array.isArray(value)
    ? (value as Record<string, unknown>)
    : {};
const wholeNumber = (value: unknown): number => {
  const n = finite(value);
  return n !== null && n > 0 ? Math.floor(n) : 0;
};
const seconds = (value: unknown): number => {
  const n = finite(value);
  return n !== null && n > 0 ? Math.round(n * 10) / 10 : 0;
};

/** True for an element the board placed itself (same rule as the editor's guard). */
export function isHostedEmbed(element: unknown): boolean {
  const el = record(element);
  if (el.type !== "embeddable") return false;
  const marker = record(el.customData).vboard;
  return !!marker && typeof marker === "object" && typeof record(marker).kind === "string";
}

/** The content reference of a placed item, or null when it is not one of ours or is damaged. */
export function readEmbedData(element: unknown): BoardEmbedData | null {
  const el = record(element);
  if (el.type !== "embeddable") return null;
  const raw = record(record(el.customData).vboard);
  const source = record(raw.source);
  const state = record(raw.state);
  const sourceBatch = text(raw.package_session_id);
  const base: EmbedBase = {
    slide_id: text(raw.slide_id),
    chapter_id: text(raw.chapter_id) || null,
    title: text(raw.title),
    ...(sourceBatch ? { package_session_id: sourceBatch } : {}),
  };
  if (raw.kind === "deck") {
    const baseUrl = text(source.base_url);
    if (!baseUrl) return null;
    return { ...base, kind: "deck", source: { base_url: baseUrl }, state: { index: wholeNumber(state.index) } };
  }
  if (raw.kind === "pdf") {
    const fileId = text(source.file_id);
    if (!fileId) return null;
    return { ...base, kind: "pdf", source: { file_id: fileId }, state: { page: wholeNumber(state.page) } };
  }
  if (raw.kind === "video") {
    const url = text(source.url);
    if (!url) return null;
    return {
      ...base,
      kind: "video",
      source: { url, source_type: text(source.source_type) },
      state: { t: seconds(state.t) },
    };
  }
  if (raw.kind === "html" || raw.kind === "doc") {
    if (!base.slide_id) return null;
    return { ...base, kind: raw.kind, source: {}, state: { y: wholeNumber(state.y) } };
  }
  if (raw.kind === "youtube" || raw.kind === "audio") {
    const url = text(source.url);
    if (!url) return null;
    return {
      ...base,
      kind: raw.kind,
      source: { url, source_type: text(source.source_type) },
      state: { t: seconds(state.t) },
    };
  }
  if (raw.kind === "ai_video") {
    const videoId = text(source.video_id);
    if (!videoId) return null;
    return { ...base, kind: "ai_video", source: { video_id: videoId }, state: {} };
  }
  if (raw.kind === "question" || raw.kind === "quiz") {
    if (!base.slide_id) return null;
    return {
      ...base,
      kind: raw.kind,
      source: {},
      state: { index: wholeNumber(state.index), revealed: state.revealed === true },
    };
  }
  if (raw.kind === "card") {
    return {
      ...base,
      kind: "card",
      source: { slide_type: text(source.slide_type), doc_type: text(source.doc_type) },
      state: {},
    };
  }
  return null;
}

/** An element's box, or null when it has no usable position or size. */
export function readBox(element: unknown): SceneBox | null {
  const el = record(element);
  const x = finite(el.x);
  const y = finite(el.y);
  const w = finite(el.width);
  const h = finite(el.height);
  if (x === null || y === null || w === null || h === null) return null;
  const width = Math.abs(w);
  const height = Math.abs(h);
  if (!(width > 0) || !(height > 0)) return null;
  return {
    x: w < 0 ? x + w : x,
    y: h < 0 ? y + h : y,
    width,
    height,
    angle: finite(el.angle) ?? 0,
  };
}

const COLOR = /^(#[0-9a-f]{3,8}|[a-z]{3,20})$/i;

/** A colour we are willing to paint with; anything else is the default board colour. */
export function safeBackground(value: unknown): string {
  const color = text(value).trim();
  if (!color || color.toLowerCase() === "transparent" || !COLOR.test(color)) return BOARD_BACKGROUND;
  return color;
}

const emptyBoard = (status: ParsedBoard["status"]): ParsedBoard => ({
  status,
  ink: [],
  embeds: [],
  frames: [],
  files: {},
  background: BOARD_BACKGROUND,
  theme: "light",
  pattern: "plain",
  savedView: null,
});

/** Reads scene_json. Never throws. */
export function parseBoardScene(sceneJson: unknown): ParsedBoard {
  if (sceneJson === null || sceneJson === undefined) return emptyBoard("empty");
  if (typeof sceneJson !== "string") return emptyBoard("unreadable");
  if (!sceneJson.trim()) return emptyBoard("empty");
  let raw: unknown;
  try {
    raw = JSON.parse(sceneJson);
  } catch {
    return emptyBoard("unreadable");
  }
  if (!raw || typeof raw !== "object" || Array.isArray(raw)) return emptyBoard("unreadable");
  const scene = raw as Record<string, unknown>;
  if (!Array.isArray(scene.elements)) return emptyBoard("unreadable");

  const ink: InkElement[] = [];
  const embeds: BoardEmbedItem[] = [];
  const frames: BoardFrame[] = [];
  const seen = new Set<string>();
  for (const item of scene.elements) {
    const el = record(item);
    const id = text(el.id);
    const type = text(el.type);
    if (!id || !type || el.isDeleted === true || seen.has(id)) continue;
    seen.add(id);
    if (isHostedEmbed(el)) {
      const box = readBox(el);
      if (!box) continue;
      const data = readEmbedData(el);
      const title = data?.title || text(record(record(el.customData).vboard).title);
      embeds.push({ id, data, title, ...box });
      continue;
    }
    if (type === "frame" || type === "magicframe") {
      const box = readBox(el);
      if (box) frames.push({ id, name: text(el.name).trim() || null, ...box });
    }
    ink.push(el as InkElement);
  }

  const appState = record(scene.app_state);
  const scrollX = finite(appState.scroll_x);
  const scrollY = finite(appState.scroll_y);
  const zoom = finite(appState.zoom);
  const parsed: ParsedBoard = {
    status: ink.length || embeds.length ? "ok" : "empty",
    ink,
    embeds,
    frames,
    files: record(scene.files),
    background: safeBackground(appState.view_background_color),
    theme: appState.board_theme === "dark" ? "dark" : "light",
    pattern:
      appState.board_pattern === "grid" || appState.board_pattern === "lines" || appState.board_pattern === "dots"
        ? appState.board_pattern
        : "plain",
    savedView:
      scrollX !== null && scrollY !== null && zoom !== null && zoom > 0
        ? { scrollX, scrollY, zoom }
        : null,
  };
  return parsed;
}

/** What identifies the content of a placed item (a change means a different player). */
export function embedSourceKey(data: BoardEmbedData): string {
  switch (data.kind) {
    case "deck":
      return `deck:${data.source.base_url}`;
    case "pdf":
      return `pdf:${data.source.file_id}`;
    case "video":
    case "youtube":
    case "audio":
      return `${data.kind}:${data.source.url}`;
    case "ai_video":
      return `ai_video:${data.source.video_id}`;
    case "card":
      return `card:${data.slide_id}:${data.source.slide_type}:${data.source.doc_type}`;
    default:
      return `${data.kind}:${data.chapter_id ?? ""}:${data.slide_id}`;
  }
}

/* ── Saved position → where a player opens ─────────────────────────────── */

/** The deck step to open on: the saved flat index, kept inside the deck. */
export function initialDeckIndex(state: { index: number }, stepCount: number): number {
  if (!(stepCount > 0)) return 0;
  return Math.min(stepCount - 1, wholeNumber(state.index));
}

/** The PDF page to open on (0-based): the saved page, kept inside the document. */
export function initialPdfPage(state: { page: number }, pageCount: number): number {
  if (!(pageCount > 0)) return 0;
  return Math.min(pageCount - 1, wholeNumber(state.page));
}

/** The video time to open at: the saved second, just short of the end at most. */
export function initialVideoTime(state: { t: number }, duration: number): number {
  const t = seconds(state.t);
  if (!Number.isFinite(duration) || !(duration > 0)) return t;
  return Math.min(t, Math.max(0, duration - 0.05));
}

/** A video source the board can play itself: an uploaded file or a direct link. */
export function isPlayableVideoSource(source: { url: string; source_type: string }): boolean {
  const type = source.source_type.trim().toUpperCase();
  if (type === "FILE_ID" || type === "") return true;
  return false;
}
