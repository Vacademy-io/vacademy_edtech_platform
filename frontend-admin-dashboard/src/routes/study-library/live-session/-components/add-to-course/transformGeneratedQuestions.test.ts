import { describe, expect, it } from 'vitest';
import type { GeneratedQuestion } from '../../-services/utils';
import { transformGeneratedQuestions } from './transformGeneratedQuestions';

const generated = ['q1', 'q2'].map((id) => ({
    id,
    question: `<p>${id}</p>`,
    options: ['A', 'B'],
    correctAnswerIndex: 1,
    explanation: '',
})) as unknown as GeneratedQuestion[];

const idsOf = (questions: ReturnType<typeof transformGeneratedQuestions>) =>
    questions.flatMap((q) => [q.id, ...(q.options ?? []).map((o) => o.id)]);

describe('transformGeneratedQuestions', () => {
    it('gives every quiz questions and options of its own', () => {
        const first = idsOf(transformGeneratedQuestions(generated));
        const second = idsOf(transformGeneratedQuestions(generated));
        expect(first).toHaveLength(6);
        expect(new Set([...first, ...second]).size).toBe(12);
        expect(first).not.toContain('q1');
    });

    it('keeps the order and marks the right option', () => {
        const questions = transformGeneratedQuestions(generated);
        expect(JSON.stringify(questions[0])).toContain('<p>q1</p>');
        const second = questions[0]?.options?.[1]?.id;
        expect(second).toBeTruthy();
        expect(questions[0]?.auto_evaluation_json).toContain(second);
    });
});
