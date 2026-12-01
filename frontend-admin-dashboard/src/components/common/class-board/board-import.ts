/**
 * "Add as drawing": the elements of a whiteboard (PRESENTATION) slide brought
 * onto a board as native, editable elements — new ids, one group, centred on a
 * point. Pure — see the tests.
 */

type Loose = Record<string, unknown> & { id: string; type: string };

export interface DrawingFile {
    elements: Loose[];
    files: Record<string, unknown>;
}

function isElement(value: unknown): value is Loose {
    return (
        !!value &&
        typeof value === 'object' &&
        typeof (value as Loose).id === 'string' &&
        typeof (value as Loose).type === 'string'
    );
}

/** Reads the file the slide editor writes ({ isExcalidraw, elements, files }). Null when it is not one. */
export function readDrawingFile(raw: unknown): DrawingFile | null {
    if (!raw || typeof raw !== 'object') return null;
    const file = raw as Record<string, unknown>;
    if (!Array.isArray(file.elements)) return null;
    const elements = file.elements.filter(
        (element) => isElement(element) && (element as Loose).isDeleted !== true
    ) as Loose[];
    const files =
        file.files && typeof file.files === 'object' && !Array.isArray(file.files)
            ? (file.files as Record<string, unknown>)
            : {};
    return { elements, files };
}

function finite(value: unknown): number {
    return typeof value === 'number' && isFinite(value) ? value : 0;
}

/** The box around a set of elements (ignores rotation: good enough to centre them). */
export function drawingBounds(
    elements: readonly Loose[]
): { x: number; y: number; width: number; height: number } | null {
    let minX = Infinity;
    let minY = Infinity;
    let maxX = -Infinity;
    let maxY = -Infinity;
    elements.forEach((element) => {
        const x = finite(element.x);
        const y = finite(element.y);
        const w = finite(element.width);
        const h = finite(element.height);
        minX = Math.min(minX, x, x + w);
        minY = Math.min(minY, y, y + h);
        maxX = Math.max(maxX, x, x + w);
        maxY = Math.max(maxY, y, y + h);
    });
    if (!isFinite(minX) || !isFinite(minY)) return null;
    return { x: minX, y: minY, width: maxX - minX, height: maxY - minY };
}

export interface ImportedDrawing {
    elements: Loose[];
    /** Image files the elements use, under their new ids. */
    files: Record<string, unknown>;
    ids: string[];
    groupId: string;
}

/**
 * Copies of `drawing`'s elements, ready to append to a board:
 *  - every id is new (two imports of one slide never clash), and what points
 *    at another element (text in a shape, arrows bound to shapes, frames,
 *    groups) is re-pointed or dropped;
 *  - all of them share one new outer group, so they move as one until ungrouped;
 *  - the whole drawing is centred on `centre`;
 *  - embeds and the board's own markers are left behind; order keys are
 *    dropped (the editor gives new ones for the place they are inserted at).
 */
export function importDrawing(
    drawing: DrawingFile,
    centre: { x: number; y: number },
    newId: () => string,
    now: number
): ImportedDrawing {
    const source = drawing.elements.filter(
        (element) => element.type !== 'embeddable' && element.type !== 'iframe'
    );
    const idMap: Record<string, string> = {};
    source.forEach((element) => {
        idMap[element.id] = newId();
    });
    const groupMap: Record<string, string> = {};
    const fileMap: Record<string, string> = {};
    const groupId = newId();
    const bounds = drawingBounds(source);
    const dx = bounds ? centre.x - (bounds.x + bounds.width / 2) : 0;
    const dy = bounds ? centre.y - (bounds.y + bounds.height / 2) : 0;
    const files: Record<string, unknown> = {};

    const binding = (value: unknown): unknown => {
        if (!value || typeof value !== 'object') return null;
        const bound = value as Record<string, unknown>;
        const target = typeof bound.elementId === 'string' ? idMap[bound.elementId] : undefined;
        return target ? { ...bound, elementId: target } : null;
    };

    const elements = source.map((element) => {
        // eslint-disable-next-line @typescript-eslint/no-unused-vars
        const { index, customData, link, ...rest } = element;
        const next: Loose = {
            ...rest,
            id: idMap[element.id] as string,
            x: finite(element.x) + dx,
            y: finite(element.y) + dy,
            locked: false,
            link: null,
            version: 1,
            versionNonce: Math.floor(now % 2147483647),
            updated: now,
        };
        const groups = Array.isArray(element.groupIds) ? (element.groupIds as unknown[]) : [];
        next.groupIds = groups
            .filter((group): group is string => typeof group === 'string')
            .map((group) => {
                if (!groupMap[group]) groupMap[group] = newId();
                return groupMap[group] as string;
            })
            .concat(groupId);
        if (typeof element.containerId === 'string') {
            next.containerId = idMap[element.containerId] ?? null;
        }
        if (typeof element.frameId === 'string') next.frameId = idMap[element.frameId] ?? null;
        if (Array.isArray(element.boundElements)) {
            next.boundElements = (element.boundElements as Array<Record<string, unknown>>)
                .filter((bound) => !!bound && typeof bound.id === 'string' && !!idMap[bound.id])
                .map((bound) => ({ ...bound, id: idMap[bound.id as string] }));
        }
        if ('startBinding' in element) next.startBinding = binding(element.startBinding);
        if ('endBinding' in element) next.endBinding = binding(element.endBinding);
        if (customData && typeof customData === 'object' && !('vboard' in customData)) {
            next.customData = customData;
        }
        if (element.type === 'image' && typeof element.fileId === 'string') {
            const file = drawing.files[element.fileId];
            if (file && typeof file === 'object') {
                if (!fileMap[element.fileId]) fileMap[element.fileId] = newId();
                const fileId = fileMap[element.fileId] as string;
                files[fileId] = { ...(file as Record<string, unknown>), id: fileId };
                next.fileId = fileId;
            }
        }
        return next;
    });
    return { elements, files, ids: elements.map((element) => element.id), groupId };
}

/** How far a duplicate lands from its original (scene units at 100%). */
export const DUPLICATE_OFFSET = 24;

/**
 * Copies of the given elements for "Duplicate": new ids, their own groups,
 * text / arrow bindings re-pointed among the copies, moved a little down and
 * to the right. Unlike an import, placed lectures are copied too (with their
 * content reference and position), and picture files are shared, not copied.
 */
export function duplicateElements(
    source: readonly Loose[],
    offset: number,
    newId: () => string,
    now: number
): { elements: Loose[]; ids: string[] } {
    const idMap: Record<string, string> = {};
    source.forEach((element) => {
        idMap[element.id] = newId();
    });
    const groupMap: Record<string, string> = {};
    const binding = (value: unknown): unknown => {
        if (!value || typeof value !== 'object') return null;
        const bound = value as Record<string, unknown>;
        const target = typeof bound.elementId === 'string' ? idMap[bound.elementId] : undefined;
        return target ? { ...bound, elementId: target } : null;
    };
    const elements = source.map((element) => {
        // eslint-disable-next-line @typescript-eslint/no-unused-vars
        const { index, ...rest } = element;
        const next: Loose = {
            ...rest,
            id: idMap[element.id] as string,
            x: finite(element.x) + offset,
            y: finite(element.y) + offset,
            locked: false,
            version: 1,
            versionNonce: Math.floor(now % 2147483647),
            updated: now,
        };
        if (Array.isArray(element.groupIds)) {
            next.groupIds = (element.groupIds as unknown[])
                .filter((group): group is string => typeof group === 'string')
                .map((group) => {
                    if (!groupMap[group]) groupMap[group] = newId();
                    return groupMap[group] as string;
                });
        }
        if (typeof element.containerId === 'string') {
            next.containerId = idMap[element.containerId] ?? null;
        }
        if (typeof element.frameId === 'string') {
            // A copy stays in its frame unless the frame was copied too.
            next.frameId = idMap[element.frameId] ?? element.frameId;
        }
        if (Array.isArray(element.boundElements)) {
            next.boundElements = (element.boundElements as Array<Record<string, unknown>>)
                .filter((bound) => !!bound && typeof bound.id === 'string' && !!idMap[bound.id])
                .map((bound) => ({ ...bound, id: idMap[bound.id as string] }));
        }
        if ('startBinding' in element) next.startBinding = binding(element.startBinding);
        if ('endBinding' in element) next.endBinding = binding(element.endBinding);
        return next;
    });
    return { elements, ids: elements.map((element) => element.id) };
}
