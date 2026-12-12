import { describe, expect, it } from 'vitest';
import { changesOf, defaultLimit, groupByChapter, marksToDraft } from './free-preview-draft';
import type { FreePreviewChoice } from '../-services/free-preview';

const choice = (over: Partial<FreePreviewChoice>): FreePreviewChoice => ({
    slide_id: 'a',
    title: 'A',
    kind: 'VIDEO',
    chapter_id: 'c',
    chapter_name: 'DEFAULT',
    ...over,
});

describe('free preview draft', () => {
    it('limits a long lecture or PDF by default and opens a short one in full', () => {
        expect(defaultLimit(choice({ duration_millis: 4_671_000 }))).toBe(10);
        expect(defaultLimit(choice({ duration_millis: 300_000 }))).toBeNull();
        expect(defaultLimit(choice({ kind: 'PDF', total_pages: 84 }))).toBe(10);
        expect(defaultLimit(choice({ kind: 'HTML' }))).toBeNull();
    });

    it('sends only what changed, so marks of another batch stay', () => {
        const saved = [{ slide_id: 'a', limit_value: 10 }, { slide_id: 'other-batch' }, { slide_id: 'gone', limit_value: 5 }];
        const draft = marksToDraft(saved);
        expect(changesOf(saved, draft)).toEqual({ set: [], remove: [] });
        delete draft.gone;
        draft.a = 20;
        draft.b = null;
        expect(changesOf(saved, draft)).toEqual({
            set: [
                { slide_id: 'a', limit_value: 20 },
                { slide_id: 'b', limit_value: null },
            ],
            remove: ['gone'],
        });
    });

    it('groups lessons by chapter and leaves placeholder names out', () => {
        const groups = groupByChapter([
            choice({ subject_name: 'DEFAULT', module_name: 'default' }),
            choice({ slide_id: 'b', chapter_id: 'd', chapter_name: 'Unit 1', subject_name: 'Polity' }),
            choice({ slide_id: 'c' }),
        ]);
        expect(groups.map((g) => [g.name, g.lessons.length])).toEqual([
            ['', 2],
            ['Polity › Unit 1', 1],
        ]);
    });
});
