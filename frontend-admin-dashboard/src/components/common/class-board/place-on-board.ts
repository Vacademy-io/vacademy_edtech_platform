import { fetchClassBoard, saveClassBoardScene } from '@/services/class-board';
import { placeEmbed } from './board-placement';
import { parseScene, serializeScene } from './board-scene';
import type { BoardEmbedData, SceneElementLike } from './board-scene';
import { embedAspect } from './embed-aspect';
import { createEmbedElement, insertEmbedElement, occupiedRects } from './embed-element';

/**
 * Teach's "Open on board": adds a lecture to a board that is NOT open, by
 * editing its saved scene. Same placement as the content drawer (centre of
 * the board's saved view, the lecture's own proportions, beside any lecture
 * already there), saved with the board's version; the saved view is moved so
 * the board opens on the new lecture. If someone else saved the
 * board in between, the board is read again and the lecture placed on that
 * newer scene — nothing is overwritten and the teacher is not asked.
 */

const MAX_ATTEMPTS = 4;

export class BoardPlacementError extends Error {
    constructor(public readonly reason: 'too_big' | 'conflict') {
        super(reason);
    }
}

/** The saved scene with the lecture added. Exported for the tests of the flow. */
export function sceneWithLecture(
    sceneJson: string | null,
    data: BoardEmbedData,
    aspect: number,
    viewport: { width: number; height: number }
): string {
    const parsed = parseScene(sceneJson);
    const view = parsed.view ?? { scrollX: 0, scrollY: 0, zoom: 1 };
    const rect = placeEmbed({
        viewport,
        scrollX: view.scrollX,
        scrollY: view.scrollY,
        zoom: view.zoom,
        aspect,
        occupied: occupiedRects(parsed.elements as never),
    });
    const element = createEmbedElement(rect, data) as unknown as SceneElementLike;
    // The board opens on the lecture that was just placed.
    const openOn = {
        scrollX: viewport.width / 2 / view.zoom - (rect.x + rect.width / 2),
        scrollY: viewport.height / 2 / view.zoom - (rect.y + rect.height / 2),
        zoom: view.zoom,
    };
    return serializeScene({
        elements: insertEmbedElement(parsed.elements, element),
        files: parsed.files,
        view: openOn,
        background: parsed.background,
    });
}

export async function placeLectureOnBoard(input: {
    boardId: string;
    data: BoardEmbedData;
    viewport: { width: number; height: number };
}): Promise<{ version: number; attempts: number }> {
    const aspect = await embedAspect(input.data);
    for (let attempt = 1; attempt <= MAX_ATTEMPTS; attempt += 1) {
        const board = await fetchClassBoard(input.boardId);
        const next = sceneWithLecture(board.scene_json, input.data, aspect, input.viewport);
        const result = await saveClassBoardScene(input.boardId, next, board.version);
        if (result.kind === 'saved') return { version: result.version, attempts: attempt };
        if (result.kind === 'too_big') throw new BoardPlacementError('too_big');
        // conflict: read the board again and place on the newer scene.
    }
    throw new BoardPlacementError('conflict');
}
