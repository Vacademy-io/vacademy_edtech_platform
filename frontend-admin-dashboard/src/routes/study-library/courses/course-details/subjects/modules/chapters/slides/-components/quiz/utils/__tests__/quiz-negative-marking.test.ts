import { describe, it, expect } from 'vitest';
import { createQuizSlidePayload } from '../api-helpers';
import { transformQuestion } from '../question-transformer';

const savedQuestion = (negative: number | null) => ({
    id: 'q1',
    question_type: 'MCQS',
    text: { content: 'Q?' },
    negative_marking: negative,
    options: [{ id: 'o1', text: { content: 'a' } }],
    auto_evaluation_json: '{"correctAnswers":["o1"]}',
});

const penaltyAfterSave = (question: object) =>
    createQuizSlidePayload([question as never], { id: 's' } as never, {
        negativeMarking: 0.25,
    }).quiz_slide!.questions.map(
        (q) => (q as { negative_marking?: number | null }).negative_marking
    )[0];

// Scoring uses the question's value whenever it is not null, so anything but null here
// means the quiz-level 0.25 is never deducted.
describe('quiz-level negative marking', () => {
    it('is not overridden after saving a loaded question', () => {
        expect(penaltyAfterSave(transformQuestion(savedQuestion(null)))).toBeNull();
        // Quizzes saved before this fix hold a 0 on every question.
        expect(penaltyAfterSave(transformQuestion(savedQuestion(0)))).toBeNull();
        expect(penaltyAfterSave(savedQuestion(0))).toBeNull();
    });

    it('is not overridden by a new or imported question', () => {
        const fresh = { questionType: 'MCQS', questionName: 'Q?', singleChoiceOptions: [] };
        expect(penaltyAfterSave({ ...fresh, questionPenalty: '0' })).toBeNull();
        expect(penaltyAfterSave({ ...fresh, questionPenalty: '' })).toBeNull();
        expect(penaltyAfterSave(fresh)).toBeNull();
    });

    it("keeps a question's own penalty", () => {
        expect(penaltyAfterSave(transformQuestion(savedQuestion(0.5)))).toBe(0.5);
        expect(penaltyAfterSave({ questionType: 'MCQS', questionPenalty: '1' })).toBe(1);
    });
});
