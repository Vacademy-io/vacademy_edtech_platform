import { describe, expect, it } from 'vitest';
import {
    CLASS_BOARD_ROUTE,
    parseTeachReturn,
    teachFromBoard,
    teachReturnTarget,
} from '../teach-return';

describe('where Teach returns to', () => {
    it('reads the dashboard and board targets', () => {
        expect(parseTeachReturn('dashboard')).toEqual({ kind: 'page', to: '/dashboard' });
        expect(parseTeachReturn('lms-dashboard')).toEqual({ kind: 'page', to: '/lms-dashboard' });
        expect(parseTeachReturn('board:abc-123')).toEqual({ kind: 'board', boardId: 'abc-123' });
        expect(parseTeachReturn(teachFromBoard('b9'))).toEqual({ kind: 'board', boardId: 'b9' });
    });

    it('stays on the lecture for anything else', () => {
        expect(parseTeachReturn(undefined)).toBeNull();
        expect(parseTeachReturn('')).toBeNull();
        expect(parseTeachReturn('board')).toBeNull();
        expect(parseTeachReturn('board:')).toBeNull();
        expect(parseTeachReturn('board:  ')).toBeNull();
        expect(parseTeachReturn('somewhere')).toBeNull();
    });

    it('goes back to the dashboard as before', () => {
        expect(teachReturnTarget({ kind: 'page', to: '/dashboard' }, 'batch-1')).toEqual({
            to: '/dashboard',
        });
        expect(teachReturnTarget({ kind: 'page', to: '/dashboard' }, '')).toEqual({
            to: '/dashboard',
        });
        expect(teachReturnTarget(parseTeachReturn('lms-dashboard'), 'batch-1')).toEqual({
            to: '/lms-dashboard',
        });
    });

    it('goes back to the same board of the batch that was taught', () => {
        expect(teachReturnTarget({ kind: 'board', boardId: 'b9' }, 'batch-1')).toEqual({
            to: CLASS_BOARD_ROUTE,
            search: { packageSessionId: 'batch-1', boardId: 'b9' },
        });
    });

    it('does not navigate without a batch or a target', () => {
        expect(teachReturnTarget({ kind: 'board', boardId: 'b9' }, '')).toBeNull();
        expect(teachReturnTarget(null, 'batch-1')).toBeNull();
    });
});
