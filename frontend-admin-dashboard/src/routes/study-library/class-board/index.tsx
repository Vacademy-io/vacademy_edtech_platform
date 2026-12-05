import { createFileRoute } from '@tanstack/react-router';

export interface ClassBoardSearchParams {
    /** The batch whose boards are opened. */
    packageSessionId: string;
    /** A specific board; without it the most recently edited one opens. */
    boardId?: string;
}

// Route definition only — the board (and the canvas code) is lazy loaded from index.lazy.tsx.
export const Route = createFileRoute('/study-library/class-board/')({
    validateSearch: (search: Record<string, unknown>): ClassBoardSearchParams => ({
        packageSessionId:
            typeof search.packageSessionId === 'string' ? search.packageSessionId : '',
        boardId: typeof search.boardId === 'string' && search.boardId ? search.boardId : undefined,
    }),
});
