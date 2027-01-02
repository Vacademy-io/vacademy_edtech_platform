import { beforeEach, describe, expect, it } from 'vitest';
import { applyOpenOverrides, readOpenOverrides, writeOpenOverrides } from '../outline-open-state';

describe('course outline open state', () => {
    beforeEach(() => localStorage.clear());

    it('keeps a closed chapter closed when the outline expands everything again', () => {
        writeOpenOverrides('course-1', ['chapter-a'], false);

        const open = applyOpenOverrides(
            new Set(['chapter-a', 'chapter-b']),
            readOpenOverrides('course-1')
        );

        expect([...open]).toEqual(['chapter-b']);
    });

    it('keeps an opened chapter open when the course default is collapsed', () => {
        writeOpenOverrides('course-1', ['chapter-a'], true);

        expect([...applyOpenOverrides(new Set(), readOpenOverrides('course-1'))]).toEqual(['chapter-a']);
    });

    it('lets new chapters follow the default', () => {
        writeOpenOverrides('course-1', ['chapter-a'], false);

        const open = applyOpenOverrides(new Set(['chapter-a', 'chapter-new']), readOpenOverrides('course-1'));

        expect(open.has('chapter-new')).toBe(true);
    });

    it('remembers the latest choice and keeps courses apart', () => {
        writeOpenOverrides('course-1', ['chapter-a'], false);
        writeOpenOverrides('course-1', ['chapter-a'], true);

        expect(readOpenOverrides('course-1')).toEqual({ 'chapter-a': true });
        expect(readOpenOverrides('course-2')).toEqual({});
    });

    it('ignores broken stored data', () => {
        localStorage.setItem('course-outline-open-course-1', 'not json');

        expect(readOpenOverrides('course-1')).toEqual({});
    });
});
