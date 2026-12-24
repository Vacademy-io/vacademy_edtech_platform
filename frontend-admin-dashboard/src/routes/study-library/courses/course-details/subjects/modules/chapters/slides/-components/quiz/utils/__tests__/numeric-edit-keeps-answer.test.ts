import { describe, it, expect } from 'vitest';
import { createQuizSlidePayload } from '../api-helpers';
import { transformQuestion } from '../question-transformer';
import { withNumericEditDefaults } from '../blank-question';
import { uploadQuestionPaperFormSchema } from '@/routes/assessment/question-papers/-utils/upload-question-paper-form-schema';

/** A NUMERIC quiz question as the slide API returns it (no decimals / numerical type). */
const savedNumeric = (key: string) => ({
    id: 'q1',
    question_type: 'NUMERIC',
    question_response_type: 'NUMERIC',
    text: { content: 'Asset turnover?' },
    options: [],
    auto_evaluation_json: key,
});

/** Open the question in the edit dialog, confirm without touching it, and read the saved key. */
const keyAfterEditAndSave = (key: string) => {
    const inDialog = withNumericEditDefaults(transformQuestion(savedNumeric(key)) as never);
    const saved = createQuizSlidePayload([inDialog], { id: 's' } as never).quiz_slide!.questions[0];
    return { inDialog, key: JSON.parse((saved as { auto_evaluation_json: string }).auto_evaluation_json) };
};

describe('editing a saved numeric quiz question', () => {
    it('shows and keeps the saved answer instead of 0', () => {
        const { inDialog, key } = keyAfterEditAndSave('{"correctAnswers": ["0.67"]}');
        expect((inDialog as { validAnswers: unknown[] }).validAnswers).toEqual([0.67]);
        expect(key).toEqual({ correctAnswers: [0.67] });
    });

    it('keeps the tolerance, a negative and a real 0 answer', () => {
        expect(keyAfterEditAndSave('{"correctAnswers":[0.67],"tolerance":0.01}').key).toEqual({
            correctAnswers: [0.67],
            tolerance: 0.01,
        });
        expect(keyAfterEditAndSave('{"tolerance": 0.001, "correctAnswers": ["-9.216"]}').key).toEqual({
            correctAnswers: [-9.216],
            tolerance: 0.001,
        });
        expect(keyAfterEditAndSave('{"correctAnswers": ["0"]}').key).toEqual({ correctAnswers: [0] });
    });

    it('fills the settings the slide does not store', () => {
        const { inDialog } = keyAfterEditAndSave('{"correctAnswers": ["4"]}');
        expect(inDialog).toMatchObject({ decimals: 0, numericType: '' });
    });

    it('passes the Numerical Type check once a type is picked', () => {
        const { inDialog } = keyAfterEditAndSave('{"correctAnswers": ["0.67"]}');
        const form = {
            questionPaperId: '1',
            isFavourite: false,
            title: 'Quiz',
            createdOn: new Date(),
            yearClass: '',
            subject: '',
            questionsType: '',
            optionsType: '',
            answersType: '',
            explanationsType: '',
            questions: [{ ...(inDialog as object), numericType: 'DECIMAL' }],
        };
        const result = uploadQuestionPaperFormSchema().safeParse(form);
        const answerIssues = result.success
            ? []
            : result.error.issues.filter((issue) => issue.path.includes('validAnswers'));
        expect(answerIssues).toEqual([]);
    });
});
