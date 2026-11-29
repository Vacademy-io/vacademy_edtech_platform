import { describe, expect, it } from 'vitest';
import { resolveTeachBatches, teachBatchLabel } from '../teach-batches';
import type { TeachBatch } from '../teach-batches';
import { summarizeSaveStates } from '../use-teach-sync';

function batch(id: string, over: Partial<TeachBatch> = {}): TeachBatch {
    return {
        id,
        status: 'ACTIVE',
        name: null,
        is_parent: true,
        level: { id: 'L1', level_name: 'Class 10' },
        session: { id: 'S1', session_name: '2026' },
        package_dto: { id: 'C1', package_name: 'Physics' },
        ...over,
    };
}

const context = { courseId: 'C1', levelId: 'L1', sessionId: 'S1' };

describe('resolveTeachBatches', () => {
    it('uses the page batch when the context pins down exactly one', () => {
        const a = batch('a');
        const other = batch('b', { level: { id: 'L2', level_name: 'Class 11' } });
        const choice = resolveTeachBatches({
            batches: [a, other],
            ...context,
            chapterPackageSessionIds: ['a', 'b'],
        });
        expect(choice.auto).toBe(a);
    });

    it('asks when the context has a parent batch and named subgroups', () => {
        const parent = batch('p');
        const north = batch('n', { is_parent: false, name: 'North branch' });
        const internal = batch('x', { is_parent: false, name: '' });
        const choice = resolveTeachBatches({
            batches: [parent, north, internal],
            ...context,
            chapterPackageSessionIds: [],
        });
        expect(choice.auto).toBeNull();
        expect(choice.options.map((b) => b.id)).toEqual(['p', 'n']);
    });

    it('offers the chapter batches the user can access when the context matches none', () => {
        const mine = batch('m', { package_dto: { id: 'C9', package_name: 'Branch course' } });
        const choice = resolveTeachBatches({
            batches: [mine],
            ...context,
            chapterPackageSessionIds: ['m', 'someone-elses'],
        });
        expect(choice.auto).toBeNull();
        expect(choice.options).toEqual([mine]);
    });

    it('ignores deleted batches and returns nothing when there is no match', () => {
        const choice = resolveTeachBatches({
            batches: [batch('a', { status: 'DELETED' })],
            ...context,
            chapterPackageSessionIds: ['a'],
        });
        expect(choice).toEqual({ auto: null, options: [] });
    });
});

describe('teachBatchLabel', () => {
    it('joins course, level and session, skipping DEFAULT placeholders', () => {
        expect(teachBatchLabel(batch('a'))).toBe('Physics · Class 10 · 2026');
        expect(
            teachBatchLabel(
                batch('a', {
                    level: { id: 'L', level_name: 'DEFAULT' },
                    session: { id: 'S', session_name: 'default' },
                })
            )
        ).toBe('Physics');
    });

    it('leads with the batch name when it has one', () => {
        expect(teachBatchLabel(batch('a', { name: 'North branch' }))).toBe(
            'North branch (Physics · Class 10 · 2026)'
        );
    });
});

describe('summarizeSaveStates', () => {
    it('reports the worst state', () => {
        expect(summarizeSaveStates([])).toBe('saved');
        expect(summarizeSaveStates(['idle', 'idle'])).toBe('saved');
        expect(summarizeSaveStates(['idle', 'pending'])).toBe('saving');
        expect(summarizeSaveStates(['saving', 'retrying'])).toBe('offline');
    });
});
