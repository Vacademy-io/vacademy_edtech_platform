/**
 * The class board scene as it is saved in `scene_json` (and as the learner app
 * will read it), plus the content reference a placed lecture carries.
 *
 * Saved shape:
 *   { "v": 1,
 *     "elements": [ ...Excalidraw elements, deleted ones dropped... ],
 *     "app_state": { "view_background_color", "scroll_x", "scroll_y", "zoom" },
 *     "files": { ...Excalidraw BinaryFiles still used by an image element... } }
 *
 * A placed lecture is an `embeddable` element with
 *   link = https://board.vacademy.io/c/<slide_id>
 *   customData.vboard = { kind, slide_id, chapter_id, title, source, state }
 * where `source` / `state` depend on `kind`:
 *   deck  → source { base_url }            state { index }  (flat build-step index)
 *   pdf   → source { file_id }             state { page }   (0-based)
 *   video → source { url, source_type }    state { t }      (seconds)
 *
 * Pure: no React, no Excalidraw runtime imports — see the tests.
 */

export const BOARD_SCENE_VERSION = 1;
export const BOARD_LINK_PREFIX = 'https://board.vacademy.io/c/';
/** Server limit for scene_json (UTF-8 bytes). */
export const BOARD_SCENE_MAX_BYTES = 4 * 1024 * 1024;
/** From here on the teacher is told the board is nearly full. */
export const BOARD_SCENE_WARN_BYTES = Math.floor(BOARD_SCENE_MAX_BYTES * 0.8);
/** Board colour (scene content, shown behind the transparent canvas). */
export const BOARD_BACKGROUND = '#ffffff'; // design-lint-ignore: canvas background colour

export type BoardEmbedKind = 'deck' | 'pdf' | 'video';

export interface DeckEmbedSource {
    base_url: string;
}
export interface PdfEmbedSource {
    /** Media-service file id (or a full URL, as document slides may hold). */
    file_id: string;
}
export interface VideoEmbedSource {
    /** Media-service file id (FILE_ID) or a link. */
    url: string;
    source_type: string;
}

export interface DeckEmbedState {
    index: number;
}
export interface PdfEmbedState {
    page: number;
}
export interface VideoEmbedState {
    t: number;
}

interface EmbedBase {
    slide_id: string;
    chapter_id: string | null;
    title: string;
}
export interface DeckEmbedData extends EmbedBase {
    kind: 'deck';
    source: DeckEmbedSource;
    state: DeckEmbedState;
}
export interface PdfEmbedData extends EmbedBase {
    kind: 'pdf';
    source: PdfEmbedSource;
    state: PdfEmbedState;
}
export interface VideoEmbedData extends EmbedBase {
    kind: 'video';
    source: VideoEmbedSource;
    state: VideoEmbedState;
}
export type BoardEmbedData = DeckEmbedData | PdfEmbedData | VideoEmbedData;
export type BoardEmbedState = DeckEmbedState | PdfEmbedState | VideoEmbedState;

/** The little we need to know about a scene element. */
export interface SceneElementLike {
    id: string;
    type: string;
    isDeleted?: boolean;
    customData?: Record<string, unknown> | null;
    fileId?: string | null;
}

export interface BoardView {
    scrollX: number;
    scrollY: number;
    zoom: number;
}

export interface ParsedBoardScene {
    elements: SceneElementLike[];
    files: Record<string, unknown>;
    background: string;
    view: BoardView | null;
    /** True when scene_json was there but could not be read (shown as an empty board). */
    unreadable: boolean;
}

export function embedLink(slideId: string): string {
    return `${BOARD_LINK_PREFIX}${encodeURIComponent(slideId)}`;
}

export function isBoardEmbedLink(link: string | null | undefined): boolean {
    return typeof link === 'string' && link.indexOf(BOARD_LINK_PREFIX) === 0;
}

function text(value: unknown): string {
    return typeof value === 'string' ? value : '';
}

function wholeNumber(value: unknown): number {
    const n = typeof value === 'number' && isFinite(value) ? Math.floor(value) : 0;
    return n > 0 ? n : 0;
}

function seconds(value: unknown): number {
    const n = typeof value === 'number' && isFinite(value) ? value : 0;
    return n > 0 ? Math.round(n * 10) / 10 : 0;
}

function record(value: unknown): Record<string, unknown> {
    return value && typeof value === 'object' ? (value as Record<string, unknown>) : {};
}

/** The content reference of a placed lecture, or null when the element is not one of ours (or is damaged). */
export function readEmbedData(element: SceneElementLike | null | undefined): BoardEmbedData | null {
    if (!element || element.type !== 'embeddable') return null;
    const raw = record(record(element.customData).vboard);
    const source = record(raw.source);
    const state = record(raw.state);
    const base = {
        slide_id: text(raw.slide_id),
        chapter_id: text(raw.chapter_id) || null,
        title: text(raw.title),
    };
    if (raw.kind === 'deck') {
        const baseUrl = text(source.base_url);
        if (!baseUrl) return null;
        return {
            ...base,
            kind: 'deck',
            source: { base_url: baseUrl },
            state: { index: wholeNumber(state.index) },
        };
    }
    if (raw.kind === 'pdf') {
        const fileId = text(source.file_id);
        if (!fileId) return null;
        return {
            ...base,
            kind: 'pdf',
            source: { file_id: fileId },
            state: { page: wholeNumber(state.page) },
        };
    }
    if (raw.kind === 'video') {
        const url = text(source.url);
        if (!url) return null;
        return {
            ...base,
            kind: 'video',
            source: { url, source_type: text(source.source_type) },
            state: { t: seconds(state.t) },
        };
    }
    return null;
}

/** What identifies the content of an embed (a change here means a different player). */
export function embedSourceKey(data: BoardEmbedData): string {
    if (data.kind === 'deck') return `deck:${data.source.base_url}`;
    if (data.kind === 'pdf') return `pdf:${data.source.file_id}`;
    return `video:${data.source.url}`;
}

/** Same reference, new position. Unknown fields of the other kinds are ignored. */
export function withEmbedState(
    data: BoardEmbedData,
    state: Partial<Record<'index' | 'page' | 't', number>>
): BoardEmbedData {
    if (data.kind === 'deck') return { ...data, state: { index: wholeNumber(state.index) } };
    if (data.kind === 'pdf') return { ...data, state: { page: wholeNumber(state.page) } };
    return { ...data, state: { t: seconds(state.t) } };
}

export function sameEmbedState(a: BoardEmbedData, b: BoardEmbedData): boolean {
    if (a.kind === 'deck' && b.kind === 'deck') return a.state.index === b.state.index;
    if (a.kind === 'pdf' && b.kind === 'pdf') return a.state.page === b.state.page;
    if (a.kind === 'video' && b.kind === 'video') return a.state.t === b.state.t;
    return false;
}

/** customData for an element: everything it had, with our reference replaced. */
export function customDataWithEmbed(
    customData: Record<string, unknown> | null | undefined,
    data: BoardEmbedData
): Record<string, unknown> {
    return { ...(customData || {}), vboard: data };
}

export interface SerializeSceneInput {
    elements: readonly SceneElementLike[];
    files: Record<string, unknown> | null | undefined;
    view: BoardView;
    background?: string;
    /**
     * Where each embed is right now (element id → reference with its live
     * state). Wins over what is in customData, which is written with a delay.
     */
    liveEmbeds?: (elementId: string) => BoardEmbedData | null | undefined;
}

function finite(value: number, fallback: number): number {
    return typeof value === 'number' && isFinite(value) ? value : fallback;
}

/**
 * The scene as saved. Deleted elements and files no image uses any more are
 * dropped; nothing else of Excalidraw's appState (selection, tool, dialogs,
 * collaborators…) is kept.
 */
export function serializeScene(input: SerializeSceneInput): string {
    const elements: SceneElementLike[] = [];
    const usedFiles: Record<string, true> = {};
    input.elements.forEach((element) => {
        if (!element || element.isDeleted) return;
        if (element.type === 'image' && element.fileId) usedFiles[element.fileId] = true;
        const live = input.liveEmbeds ? input.liveEmbeds(element.id) : null;
        const stored = live ? readEmbedData(element) : null;
        if (live && stored && live.kind === stored.kind && !sameEmbedState(live, stored)) {
            elements.push({
                ...element,
                customData: customDataWithEmbed(element.customData, {
                    ...stored,
                    state: live.state,
                } as BoardEmbedData),
            });
        } else {
            elements.push(element);
        }
    });
    const files: Record<string, unknown> = {};
    const allFiles = input.files || {};
    Object.keys(allFiles).forEach((id) => {
        if (usedFiles[id]) files[id] = allFiles[id];
    });
    return JSON.stringify({
        v: BOARD_SCENE_VERSION,
        elements,
        app_state: {
            view_background_color: input.background || BOARD_BACKGROUND,
            scroll_x: finite(input.view.scrollX, 0),
            scroll_y: finite(input.view.scrollY, 0),
            zoom: finite(input.view.zoom, 1) > 0 ? finite(input.view.zoom, 1) : 1,
        },
        files,
    });
}

const EMPTY_SCENE: ParsedBoardScene = {
    elements: [],
    files: {},
    background: BOARD_BACKGROUND,
    view: null,
    unreadable: false,
};

/** Reads scene_json. A new board (null / blank) is an empty scene; damaged JSON is an empty scene flagged `unreadable`. */
export function parseScene(sceneJson: string | null | undefined): ParsedBoardScene {
    if (!sceneJson || !sceneJson.trim()) return { ...EMPTY_SCENE };
    let raw: unknown;
    try {
        raw = JSON.parse(sceneJson);
    } catch (e) {
        return { ...EMPTY_SCENE, unreadable: true };
    }
    if (!raw || typeof raw !== 'object' || Array.isArray(raw)) {
        return { ...EMPTY_SCENE, unreadable: true };
    }
    const scene = raw as Record<string, unknown>;
    const elements = Array.isArray(scene.elements)
        ? (scene.elements.filter(
              (element) =>
                  !!element &&
                  typeof element === 'object' &&
                  typeof (element as SceneElementLike).id === 'string' &&
                  typeof (element as SceneElementLike).type === 'string' &&
                  !(element as SceneElementLike).isDeleted
          ) as SceneElementLike[])
        : [];
    const appState = record(scene.app_state);
    const zoom = appState.zoom;
    const hasView =
        typeof appState.scroll_x === 'number' &&
        typeof appState.scroll_y === 'number' &&
        typeof zoom === 'number' &&
        isFinite(appState.scroll_x) &&
        isFinite(appState.scroll_y) &&
        isFinite(zoom) &&
        zoom > 0;
    return {
        elements,
        files: record(scene.files),
        background: text(appState.view_background_color) || BOARD_BACKGROUND,
        view: hasView
            ? {
                  scrollX: appState.scroll_x as number,
                  scrollY: appState.scroll_y as number,
                  zoom: zoom as number,
              }
            : null,
        unreadable: false,
    };
}

/** UTF-8 size of a string, as the server counts it. */
export function utf8Bytes(value: string): number {
    if (typeof TextEncoder !== 'undefined') return new TextEncoder().encode(value).length;
    let bytes = 0;
    for (let i = 0; i < value.length; i += 1) {
        const code = value.charCodeAt(i);
        if (code < 0x80) bytes += 1;
        else if (code < 0x800) bytes += 2;
        else if (code >= 0xd800 && code <= 0xdbff) {
            bytes += 4;
            i += 1;
        } else bytes += 3;
    }
    return bytes;
}

export type SceneSizeLevel = 'ok' | 'near' | 'over';

export function sceneSizeLevel(bytes: number): SceneSizeLevel {
    if (bytes > BOARD_SCENE_MAX_BYTES) return 'over';
    if (bytes >= BOARD_SCENE_WARN_BYTES) return 'near';
    return 'ok';
}
