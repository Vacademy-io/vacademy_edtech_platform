import { describe, expect, it } from 'vitest';
import {
    describeQuestions,
    draftError,
    paperTotals,
    sectionTotalWithChoices,
    toChoiceQuestions,
    toDrafts,
    type ChoiceDraft,
} from './choice-utils';
import type { QuestionData } from '@/types/assessments/assessment-steps';

const question = (id: string, order: number, marks: number | string) =>
    ({
        question_id: id,
        question_order: order,
        marking_json: JSON.stringify({ data: { totalMark: marks } }),
        question: { id, type: 'HTML', content: `<p>Question&nbsp;<b>${id}</b></p>` },
    }) as unknown as QuestionData;

// Q1 compulsory, any two of Q2 to Q4, 20 marks each.
const paper = toChoiceQuestions([{ id: 's', name: 'Paper' }], {
    s: [question('b', 2, '20'), question('a', 1, 20), question('c', 3, 20), question('d', 4, 20)],
});

const draft = (questionIds: string[], attempt: string): ChoiceDraft => ({
    key: 'k',
    questionIds,
    attempt,
    policy: 'best',
});

describe('attempt any N', () => {
    it('numbers questions in paper order and reads their marks', () => {
        expect(paper.map((q) => [q.id, q.number, q.marks])).toEqual([
            ['a', 1, 20],
            ['b', 2, 20],
            ['c', 3, 20],
            ['d', 4, 20],
        ]);
        expect(paper[0]?.preview).toBe('Question a');
    });

    it('is out of the compulsory marks plus the questions to attempt', () => {
        expect(paperTotals(paper, [draft(['b', 'c', 'd'], '2')])).toEqual({ all: 80, paper: 60 });
    });

    it('ignores an unfinished choice in the preview', () => {
        expect(paperTotals(paper, [draft(['b'], '1')]).paper).toBe(80);
    });

    it('rejects a choice that is not one', () => {
        expect(draftError(draft(['b'], '1'))).toBe('pickTwo');
        expect(draftError(draft(['b', 'c'], '2'))).toBe('attemptRange');
        expect(draftError(draft(['b', 'c'], ''))).toBe('attemptRange');
        expect(draftError(draft(['b', 'c'], '1.5'))).toBe('attemptRange');
        expect(draftError(draft(['b', 'c'], '1'))).toBeNull();
    });

    it('books a saved choice to the section of its first question', () => {
        const groups = [{ question_ids: ['b', 'c', 'd'], attempt: 2, policy: 'best' as const }];
        expect(sectionTotalWithChoices(paper, groups)).toBe(60);
        expect(sectionTotalWithChoices([{ id: 'x', marks: 5 }], groups)).toBe(5);
    });

    it('drops questions that left the paper from a saved choice', () => {
        const [saved] = toDrafts(
            [{ question_ids: ['b', 'gone', 'c'], attempt: 1, policy: 'first' }],
            paper
        );
        expect(saved?.questionIds).toEqual(['b', 'c']);
        expect(describeQuestions(saved!.questionIds, paper)).toBe('Q2, Q3');
    });
});
