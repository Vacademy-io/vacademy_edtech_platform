import { describe, expect, it } from 'vitest';
import {
    boardQuestionsOf,
    clampQuestionIndex,
    optionLetter,
    readAnswerKey,
} from '../board-question';

describe('answer keys', () => {
    it('reads every shape the editors write', () => {
        expect(
            readAnswerKey(JSON.stringify({ type: 'MCQS', data: { correctOptionIds: ['b'] } }))
        ).toEqual({ optionIds: ['b'], answerHtml: '' });
        expect(readAnswerKey(JSON.stringify({ correct: ['a', null, 'c'] })).optionIds).toEqual([
            'a',
            'c',
        ]);
        expect(
            readAnswerKey(JSON.stringify({ type: 'NUMERIC', data: { validAnswers: [3, 3.5] } }))
                .answerHtml
        ).toBe('3, 3.5');
        expect(
            readAnswerKey(JSON.stringify({ type: 'ONE_WORD', data: { answer: 'a < b' } }))
                .answerHtml
        ).toBe('a &lt; b');
        expect(
            readAnswerKey(
                JSON.stringify({ type: 'ONE_WORD', data: { answer: { content: '<p>Model</p>' } } })
            ).answerHtml
        ).toBe('<p>Model</p>');
    });

    it('never throws on a missing or damaged key', () => {
        expect(readAnswerKey(null)).toEqual({ optionIds: [], answerHtml: '' });
        expect(readAnswerKey('{oops')).toEqual({ optionIds: [], answerHtml: '' });
        expect(readAnswerKey('"text"')).toEqual({ optionIds: [], answerHtml: '' });
    });
});

describe('questions on the board', () => {
    it('reads a question slide with its options and answer', () => {
        const [question] = boardQuestionsOf({
            source_type: 'QUESTION',
            question_slide: {
                parent_rich_text: { content: '<p>Passage</p>' },
                text_data: { content: '<p>2 + 2?</p>' },
                explanation_text_data: { content: '<p>Because.</p>' },
                auto_evaluation_json: JSON.stringify({
                    type: 'MCQS',
                    data: { correctOptionIds: ['o2'] },
                }),
                options: [
                    { id: 'o1', text: { content: '3' } },
                    { id: 'o2', text: { content: '4' } },
                ],
            },
        });
        expect(question).toEqual({
            passageHtml: '<p>Passage</p>',
            html: '<p>2 + 2?</p>',
            options: [
                { id: 'o1', html: '3', correct: false },
                { id: 'o2', html: '4', correct: true },
            ],
            answerHtml: '',
            explanationHtml: '<p>Because.</p>',
            hasAnswer: true,
        });
    });

    it('reads a quiz in question order, skipping removed questions', () => {
        const questions = boardQuestionsOf({
            source_type: 'QUIZ',
            quiz_slide: {
                questions: [
                    { id: 'b', question_order: 2, text: { content: 'Second' } },
                    { id: 'x', question_order: 1, status: 'DELETED', text: { content: 'Gone' } },
                    {
                        id: 'a',
                        question_order: 0,
                        text: { content: 'First' },
                        auto_evaluation_json: JSON.stringify({ correct: ['1'] }),
                        options: [{ id: '1', text: { content: 'Yes' } }],
                    },
                ],
            },
        });
        expect(questions.map((question) => question.html)).toEqual(['First', 'Second']);
        expect(questions[0]?.options[0]?.correct).toBe(true);
        // Nothing to reveal when the data carries no key and no explanation.
        expect(questions[1]?.hasAnswer).toBe(false);
    });

    it('shows a typed answer for a question without options', () => {
        const [question] = boardQuestionsOf({
            source_type: 'QUESTION',
            question_slide: {
                text_data: { content: 'Value of pi?' },
                auto_evaluation_json: JSON.stringify({
                    type: 'NUMERIC',
                    data: { validAnswers: [3.14] },
                }),
            },
        });
        expect(question?.answerHtml).toBe('3.14');
        expect(question?.hasAnswer).toBe(true);
    });

    it('is empty for a slide with no question', () => {
        expect(boardQuestionsOf(null)).toEqual([]);
        expect(boardQuestionsOf({ source_type: 'QUESTION' })).toEqual([]);
        expect(boardQuestionsOf({ source_type: 'QUIZ', quiz_slide: {} })).toEqual([]);
    });

    it('keeps the saved question inside the list', () => {
        expect(clampQuestionIndex(7, 3)).toBe(2);
        expect(clampQuestionIndex(-1, 3)).toBe(0);
        expect(clampQuestionIndex(1.8, 3)).toBe(1);
        expect(clampQuestionIndex(2, 0)).toBe(0);
        expect(optionLetter(0)).toBe('A');
        expect(optionLetter(3)).toBe('D');
        expect(optionLetter(30)).toBe('31');
    });
});
