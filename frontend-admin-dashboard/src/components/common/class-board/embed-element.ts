import { newEmbeddableElement } from '@excalidraw/excalidraw/element/newElement';
import type { ExcalidrawEmbeddableElement, NonDeleted } from '@excalidraw/excalidraw/element/types';
import { customDataWithEmbed, embedLink } from './board-scene';
import type { BoardEmbedData } from './board-scene';
import type { SceneRect } from './board-placement';

/**
 * How a lecture is put on a board — the one piece of placement code shared by
 * the content drawer (on the open board) and Teach's "Open on board" (into a
 * board's saved scene).
 */

/** The canvas element for a placed lecture. Nothing of the element itself is drawn: the player shows through. */
export function createEmbedElement(
    rect: SceneRect,
    data: BoardEmbedData
): NonDeleted<ExcalidrawEmbeddableElement> {
    return newEmbeddableElement({
        type: 'embeddable',
        x: rect.x,
        y: rect.y,
        width: rect.width,
        height: rect.height,
        strokeColor: 'transparent',
        backgroundColor: 'transparent',
        roughness: 0,
        roundness: null,
        link: embedLink(data.slide_id),
        customData: customDataWithEmbed(null, data),
    });
}

interface Placed {
    type: string;
    isDeleted?: boolean;
    x?: number;
    y?: number;
    width?: number;
    height?: number;
}

/** Where the lectures already on the board are (so a new one does not hide another). */
export function occupiedRects(elements: readonly Placed[]): SceneRect[] {
    const rects: SceneRect[] = [];
    elements.forEach((element) => {
        if (!element || element.isDeleted || element.type !== 'embeddable') return;
        rects.push({
            x: element.x || 0,
            y: element.y || 0,
            width: element.width || 0,
            height: element.height || 0,
        });
    });
    return rects;
}

/**
 * Lectures live at the bottom of the stack (they are drawn under the ink
 * anyway), above earlier lectures: a tap on ink over a lecture picks the ink,
 * as the eye expects. The new element has no order key yet; the editor gives
 * it one for its place when the scene is next loaded or updated.
 */
export function insertEmbedElement<T extends Placed>(elements: readonly T[], element: T): T[] {
    let lastEmbedAt = -1;
    elements.forEach((item, i) => {
        if (item && !item.isDeleted && item.type === 'embeddable') lastEmbedAt = i;
    });
    const next = elements.slice();
    next.splice(lastEmbedAt + 1, 0, element);
    return next;
}
