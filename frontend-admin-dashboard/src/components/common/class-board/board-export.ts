import { isHostedEmbed, readEmbedData } from './board-scene';
import type { SceneElementLike } from './board-scene';

/**
 * "Save to lecture": turning a board (or the selected part of it) into a
 * normal whiteboard slide — document slide type PRESENTATION, the same file
 * the slide editor writes.
 *
 * Every viewer of such a slide (admin, learner app, classroom panel) is a
 * stock canvas that knows nothing about the board's live lectures, so the
 * exported scene must be self-contained: each placed lecture becomes an IMAGE
 * element showing what it shows right now, at the same place, size, angle and
 * stacking position, with the ink above it untouched.
 *
 * Pure: the pictures are made elsewhere (they need the browser) and handed in.
 * See the tests.
 */

/** Long side of an exported picture, in pixels. */
export const EXPORT_IMAGE_MAX_SIDE = 1600;
/** Above this the teacher is asked before the upload starts. */
export const EXPORT_WARN_BYTES = 3 * 1024 * 1024;

export interface ExportImage {
    /** A PNG / JPEG data URL. */
    dataURL: string;
    mimeType: string;
}

interface ElementLike extends SceneElementLike {
    containerId?: string | null;
    boundElements?: ReadonlyArray<{ id: string; type: string }> | null;
    groupIds?: readonly string[];
    frameId?: string | null;
    [key: string]: unknown;
}

function like(element: SceneElementLike): ElementLike {
    return element as unknown as ElementLike;
}

/**
 * What goes into the export: everything live, or — when something is
 * selected — the selection, the text written inside selected shapes and the
 * other members of selected groups. Order is kept.
 */
export function selectExportElements<T extends SceneElementLike>(
    elements: readonly T[],
    selectedIds: readonly string[] | null | undefined
): T[] {
    const live = elements.filter((element) => !!element && !element.isDeleted);
    if (!selectedIds || selectedIds.length === 0) return live;
    const wanted: Record<string, true> = {};
    selectedIds.forEach((id) => (wanted[id] = true));
    const groups: Record<string, true> = {};
    live.forEach((element) => {
        if (!wanted[element.id]) return;
        (like(element).groupIds || []).forEach((group) => (groups[group] = true));
    });
    live.forEach((element) => {
        const item = like(element);
        if ((item.groupIds || []).some((group) => groups[group])) wanted[item.id] = true;
    });
    live.forEach((element) => {
        const item = like(element);
        if (item.containerId && wanted[item.containerId]) wanted[item.id] = true;
    });
    return live.filter((element) => wanted[element.id]);
}

/** True for anything the board placed: a readable item, or one of a kind this build does not know. */
function isPlacedItem(element: SceneElementLike): boolean {
    return readEmbedData(element) !== null || isHostedEmbed(element);
}

/** The placed items among `elements` (what needs a picture). */
export function exportEmbedIds(elements: readonly SceneElementLike[]): string[] {
    return elements.filter(isPlacedItem).map((e) => e.id);
}

/** The file id an embed's picture is stored under in the exported scene. */
export function exportFileId(elementId: string): string {
    return `vboard-${elementId}`;
}

export interface StockScene {
    elements: SceneElementLike[];
    files: Record<string, unknown>;
}

/**
 * The self-contained scene. Each placed lecture becomes an image element with
 * the same id, geometry, angle, order key, groups and frame; a lecture with no
 * picture becomes a plain grey box (still stock). Nothing of ours is left:
 * no `embeddable`, no `customData.vboard`, no board link.
 */
export function toStockScene(input: {
    elements: readonly SceneElementLike[];
    files: Record<string, unknown> | null | undefined;
    images: Record<string, ExportImage | null | undefined>;
    now: number;
}): StockScene {
    const files: Record<string, unknown> = {};
    const boardFiles = input.files || {};
    const elements: SceneElementLike[] = [];
    // Bindings to elements that are not part of the export would dangle.
    const kept: Record<string, true> = {};
    input.elements.forEach((element) => {
        if (element && !element.isDeleted) kept[element.id] = true;
    });

    input.elements.forEach((element) => {
        if (!element || element.isDeleted) return;
        const item = like(element);
        if (isPlacedItem(item)) {
            const image = input.images[item.id];
            // eslint-disable-next-line @typescript-eslint/no-unused-vars
            const { customData, link, ...rest } = item;
            const common = {
                ...rest,
                link: null,
                locked: false,
                boundElements: null,
                version: (typeof item.version === 'number' ? item.version : 1) + 1,
                versionNonce: Math.floor(input.now % 2147483647),
                updated: input.now,
            };
            if (image && image.dataURL) {
                const fileId = exportFileId(item.id);
                files[fileId] = {
                    id: fileId,
                    mimeType: image.mimeType,
                    dataURL: image.dataURL,
                    created: input.now,
                    lastRetrieved: input.now,
                };
                elements.push({
                    ...common,
                    type: 'image',
                    fileId,
                    status: 'saved',
                    scale: [1, 1],
                    crop: null,
                    strokeColor: 'transparent',
                    backgroundColor: 'transparent',
                    roundness: null,
                    opacity: 100,
                } as SceneElementLike);
            } else {
                elements.push({
                    ...common,
                    type: 'rectangle',
                    strokeColor: '#868e96', // design-lint-ignore: canvas content colour
                    backgroundColor: '#e9ecef', // design-lint-ignore: canvas content colour
                    fillStyle: 'solid',
                    strokeWidth: 1,
                    roughness: 0,
                    roundness: null,
                    opacity: 100,
                } as SceneElementLike);
            }
            return;
        }
        if (item.type === 'image' && item.fileId && boardFiles[item.fileId]) {
            files[item.fileId] = boardFiles[item.fileId];
        }
        let next: ElementLike = item;
        if (item.customData && 'vboard' in item.customData) {
            // eslint-disable-next-line @typescript-eslint/no-unused-vars
            const { vboard, ...others } = item.customData;
            next = { ...next, customData: others };
        }
        if (item.containerId && !kept[item.containerId]) next = { ...next, containerId: null };
        if (item.boundElements && item.boundElements.some((bound) => !kept[bound.id])) {
            next = {
                ...next,
                boundElements: item.boundElements.filter((bound) => kept[bound.id]),
            };
        }
        if (item.frameId && !kept[item.frameId]) next = { ...next, frameId: null };
        elements.push(next);
    });
    return { elements, files };
}

/** True when nothing of the board's own is left in an exported scene. */
export function isStockScene(elements: readonly SceneElementLike[]): boolean {
    return elements.every((element) => {
        const item = like(element);
        if (item.type === 'embeddable') return false;
        if (item.customData && 'vboard' in item.customData) return false;
        return !(typeof item.link === 'string' && item.link.indexOf('board.vacademy.io') >= 0);
    });
}

/** The file the slide editor reads and writes for a whiteboard (PRESENTATION) slide. */
export function presentationFile(scene: StockScene, background: string, now: number) {
    return {
        isExcalidraw: true,
        elements: scene.elements,
        files: scene.files,
        appState: { viewBackgroundColor: background },
        lastModified: now,
    };
}

export interface PresentationSlidePayload {
    id: string;
    title: string;
    image_file_id: string;
    description: string;
    slide_order: null;
    document_slide: {
        id: string;
        type: 'PRESENTATION';
        data: string;
        title: string;
        cover_file_id: string;
        total_pages: number;
        published_data: string | null;
        published_document_total_pages: number;
    };
    status: 'DRAFT' | 'PUBLISHED';
    new_slide: true;
    notify: false;
}

/**
 * The add-update-document-slide body for a new whiteboard slide, as the slide
 * editor sends it: a draft keeps `published_data` empty; "publish now" points
 * both `data` and `published_data` at the uploaded file.
 */
export function presentationSlidePayload(input: {
    slideId: string;
    documentId: string;
    title: string;
    fileId: string;
    publish: boolean;
}): PresentationSlidePayload {
    return {
        id: input.slideId,
        title: input.title,
        image_file_id: '',
        description: '',
        slide_order: null,
        document_slide: {
            id: input.documentId,
            type: 'PRESENTATION',
            data: input.fileId,
            title: input.title,
            cover_file_id: '',
            total_pages: 1,
            published_data: input.publish ? input.fileId : null,
            published_document_total_pages: 1,
        },
        status: input.publish ? 'PUBLISHED' : 'DRAFT',
        new_slide: true,
        notify: false,
    };
}

/** Pixel size for a picture of a `width` × `height` box, long side capped. */
export function exportImageSize(
    width: number,
    height: number,
    maxSide: number = EXPORT_IMAGE_MAX_SIDE
): { width: number; height: number } {
    const w = width > 0 && isFinite(width) ? width : 16;
    const h = height > 0 && isFinite(height) ? height : 9;
    const scale = maxSide / Math.max(w, h);
    return {
        width: Math.max(1, Math.round(w * scale)),
        height: Math.max(1, Math.round(h * scale)),
    };
}

/** Where a `content`-shaped picture sits when shown whole inside `box` (both in pixels). */
export function containRect(
    box: { width: number; height: number },
    contentAspect: number
): { x: number; y: number; width: number; height: number } {
    const aspect = contentAspect > 0 && isFinite(contentAspect) ? contentAspect : 16 / 9;
    let width = box.width;
    let height = width / aspect;
    if (height > box.height) {
        height = box.height;
        width = height * aspect;
    }
    return {
        x: Math.round((box.width - width) / 2),
        y: Math.round((box.height - height) / 2),
        width: Math.round(width),
        height: Math.round(height),
    };
}
