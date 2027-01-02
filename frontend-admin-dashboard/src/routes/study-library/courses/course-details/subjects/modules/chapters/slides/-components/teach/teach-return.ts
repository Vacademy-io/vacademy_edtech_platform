/**
 * Where Teach goes back to when the class ends, carried in the slides page's
 * `teachFrom` search param next to `teach=<batch id>`:
 *   "dashboard"        → the dashboard (its "Continue teaching" card)
 *   "lms-dashboard"    → the LMS dashboard (the same card there)
 *   "board:<board id>" → that class board of the batch being taught
 * Anything else: stay on the lecture, as when Teach is started by hand.
 * Pure — see the tests.
 */

/** A plain page Teach can return to. */
export type TeachReturnPage = '/dashboard' | '/lms-dashboard';

export type TeachReturn =
    | { kind: 'page'; to: TeachReturnPage }
    | { kind: 'board'; boardId: string }
    | null;

const BOARD_PREFIX = 'board:';

export function parseTeachReturn(teachFrom: string | null | undefined): TeachReturn {
    const value = (teachFrom || '').trim();
    if (value === 'dashboard') return { kind: 'page', to: '/dashboard' };
    if (value === 'lms-dashboard') return { kind: 'page', to: '/lms-dashboard' };
    if (value.indexOf(BOARD_PREFIX) === 0) {
        const boardId = value.slice(BOARD_PREFIX.length).trim();
        return boardId ? { kind: 'board', boardId } : null;
    }
    return null;
}

export function teachFromBoard(boardId: string): string {
    return `${BOARD_PREFIX}${boardId}`;
}

export const CLASS_BOARD_ROUTE = '/study-library/class-board' as const;

/** The route + search to navigate to, or null to stay where Teach was opened. */
export function teachReturnTarget(
    target: TeachReturn,
    packageSessionId: string
):
    | { to: TeachReturnPage }
    | { to: typeof CLASS_BOARD_ROUTE; search: { packageSessionId: string; boardId: string } }
    | null {
    if (!target) return null;
    if (target.kind === 'page') return { to: target.to };
    if (!packageSessionId) return null;
    return {
        to: CLASS_BOARD_ROUTE,
        search: { packageSessionId, boardId: target.boardId },
    };
}
