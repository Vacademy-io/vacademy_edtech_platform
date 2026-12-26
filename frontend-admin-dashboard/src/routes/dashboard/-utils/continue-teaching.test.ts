import { describe, expect, it } from 'vitest';
import { formatRelative } from '@/lib/formatters';
import type { ContinueNextItem, ContinueRecentItem } from '@/services/class-notes';
import {
    continueBatchName,
    continueKindOf,
    continuePath,
    continueProgress,
    groupContinueTeaching,
    isContinueEmpty,
    planContinueRows,
    teachDeepLink,
} from './continue-teaching';

function recent(id: string, over: Partial<ContinueRecentItem> = {}): ContinueRecentItem {
    return {
        package_session_id: 'ps-1',
        batch_name: 'North branch',
        course_id: 'C1',
        course_name: 'Physics',
        level_id: 'L1',
        level_name: 'Class 10',
        session_id: 'S1',
        session_name: '2026',
        subject_id: 'SUB',
        subject_name: 'Mechanics',
        module_id: 'MOD',
        module_name: 'Unit 1',
        chapter_id: 'CH',
        chapter_name: 'Motion',
        slide_id: id,
        slide_title: `Lecture ${id}`,
        slide_type: 'DOCUMENT',
        document_type: 'PPT_ANIM',
        record_id: `rec-${id}`,
        position_index: 30,
        position_slide: 19,
        total_slides: 39,
        max_slide_reached: 19,
        finished: false,
        last_taught_at: '2026-11-28T05:00:00Z',
        shared_with_learners: false,
        ...over,
    };
}

function next(id: string, over: Partial<ContinueNextItem> = {}): ContinueNextItem {
    const { record_id: _r, position_index: _i, position_slide: _s, ...place } = recent(id);
    void _r;
    void _i;
    void _s;
    return {
        ...place,
        after_chapter_name: 'Motion',
        after_slide_id: 'prev',
        after_slide_title: 'Lecture prev',
        ...over,
    } as ContinueNextItem;
}

describe('groupContinueTeaching', () => {
    it('puts unfinished lectures first, then next, then finished — keeping server order', () => {
        const groups = groupContinueTeaching({
            recent: [
                recent('a', { finished: true }),
                recent('b'),
                recent('c'),
                recent('d', { finished: true }),
            ],
            next: [next('n')],
        });
        expect(groups.resume.map((r) => r.slide_id)).toEqual(['b', 'c']);
        expect(groups.next.map((r) => r.slide_id)).toEqual(['n']);
        expect(groups.taught.map((r) => r.slide_id)).toEqual(['a', 'd']);
    });

    it('drops lectures Teach cannot open (other document types, missing ids)', () => {
        const groups = groupContinueTeaching({
            recent: [
                recent('a', { document_type: 'DOC' }),
                recent('b', { package_session_id: null }),
            ],
            next: [next('n', { document_type: null }), next('m', { document_type: 'PDF' })],
        });
        expect(groups.resume).toEqual([]);
        expect(groups.next.map((r) => r.slide_id)).toEqual(['m']);
    });

    it('is empty for an empty, missing or malformed response', () => {
        expect(isContinueEmpty(groupContinueTeaching({ recent: [], next: [] }))).toBe(true);
        expect(isContinueEmpty(groupContinueTeaching(undefined))).toBe(true);
        expect(isContinueEmpty(groupContinueTeaching({} as never))).toBe(true);
        expect(isContinueEmpty(groupContinueTeaching({ recent: [recent('a')], next: [] }))).toBe(
            false
        );
    });
});

describe('planContinueRows', () => {
    const groups = groupContinueTeaching({
        recent: [
            recent('r1'),
            recent('r2'),
            recent('t1', { finished: true }),
            recent('t2', { finished: true }),
            recent('t3', { finished: true }),
            recent('t4', { finished: true }),
        ],
        next: [next('n1')],
    });

    it('shows at most five rows collapsed, finished lectures last', () => {
        const plan = planContinueRows(groups, false);
        expect(plan.resume).toHaveLength(2);
        expect(plan.next).toHaveLength(1);
        expect(plan.taught.map((r) => r.slide_id)).toEqual(['t1', 't2']);
        expect(plan.hidden).toBe(2);
    });

    it('previews at most three finished lectures when there is room', () => {
        const only = groupContinueTeaching({
            recent: ['a', 'b', 'c', 'd'].map((id) => recent(id, { finished: true })),
            next: [],
        });
        const plan = planContinueRows(only, false);
        expect(plan.taught).toHaveLength(3);
        expect(plan.hidden).toBe(1);
    });

    it('never hides an unfinished lecture behind finished ones', () => {
        const many = groupContinueTeaching({
            recent: ['a', 'b', 'c', 'd', 'e', 'f'].map((id) => recent(id)),
            next: [next('n')],
        });
        const plan = planContinueRows(many, false);
        expect(plan.resume).toHaveLength(5);
        expect(plan.next).toHaveLength(0);
        expect(plan.hidden).toBe(2);
    });

    it('shows everything when expanded', () => {
        const plan = planContinueRows(groups, true);
        expect(plan.resume.length + plan.next.length + plan.taught.length).toBe(7);
        expect(plan.hidden).toBe(0);
    });
});

describe('wording helpers', () => {
    it('counts slides for a deck and pages for a PDF, 1-based', () => {
        expect(continueProgress(recent('a'))).toEqual({
            current: 20,
            total: 39,
            percent: 51,
            unit: 'slide',
        });
        expect(
            continueProgress(
                recent('a', { document_type: 'PDF', position_slide: 0, total_slides: 4 })
            )
        ).toEqual({ current: 1, total: 4, percent: 25, unit: 'page' });
    });

    it('copes with an unknown length and an out-of-range position', () => {
        expect(continueProgress(recent('a', { total_slides: null }))).toEqual({
            current: 20,
            total: null,
            percent: null,
            unit: 'slide',
        });
        expect(
            continueProgress(recent('a', { position_slide: 99, total_slides: 10 })).current
        ).toBe(10);
    });

    it('knows what Teach supports', () => {
        expect(continueKindOf('PPT_ANIM')).toBe('deck');
        expect(continueKindOf('PDF')).toBe('pdf');
        expect(continueKindOf('DOC')).toBeNull();
        expect(continueKindOf(null)).toBeNull();
    });

    it('builds the path and batch name, skipping blanks and DEFAULT', () => {
        expect(continuePath(recent('a'))).toBe('Physics › Mechanics › Unit 1 › Motion');
        expect(continuePath(recent('a', { subject_name: 'DEFAULT', module_name: null }))).toBe(
            'Physics › Motion'
        );
        expect(continueBatchName(recent('a'))).toBe('North branch');
        expect(continueBatchName(recent('a', { batch_name: ' ', level_name: 'default' }))).toBe(
            'Physics · 2026'
        );
    });
});

describe('teachDeepLink', () => {
    it('carries every id the slides page needs plus the batch to teach', () => {
        expect(teachDeepLink(recent('slide-9'))).toEqual({
            courseId: 'C1',
            levelId: 'L1',
            subjectId: 'SUB',
            moduleId: 'MOD',
            chapterId: 'CH',
            slideId: 'slide-9',
            sessionId: 'S1',
            teach: 'ps-1',
            teachFrom: 'dashboard',
        });
    });

    it('fills missing optional ids with empty strings and refuses unusable rows', () => {
        expect(teachDeepLink(recent('a', { subject_id: null, module_id: null }))?.subjectId).toBe(
            ''
        );
        expect(teachDeepLink(recent('a', { slide_id: null }))).toBeNull();
        expect(teachDeepLink(recent('a', { document_type: 'VIDEO' }))).toBeNull();
    });
});

describe('relative dates (app formatter)', () => {
    const now = new Date('2026-11-29T10:00:00Z');
    it('reads naturally for the card', () => {
        expect(formatRelative('2026-11-28T09:00:00Z', now)).toBe('yesterday');
        expect(formatRelative('2026-11-29T07:00:00Z', now)).toBe('3 hours ago');
        expect(formatRelative('2026-11-20T10:00:00Z', now)).toBe('last week');
        expect(formatRelative('not a date', now)).toBe('');
    });
});
