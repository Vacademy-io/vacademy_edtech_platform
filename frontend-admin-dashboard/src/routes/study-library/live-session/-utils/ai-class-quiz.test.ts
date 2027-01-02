import { describe, expect, it } from 'vitest';
import {
    blankQuestion,
    draftFromQuestion,
    parseQuizText,
    quizQuestions,
    type DraftQuestion,
} from './ai-class-quiz';

const one = (text: string) => parseQuizText(text).questions[0]!;
const draft = (over: Partial<DraftQuestion>): DraftQuestion => ({ ...blankQuestion(), ...over });

describe('parseQuizText', () => {
    it('splits on blank lines and strips numbering and option labels', () => {
        const { questions } = parseQuizText(
            '1. Capital of France?\r\nA) Rome\r\nb. Paris\r\n\r\n\r\nQ2: Pick a colour\n- Red\n• Blue\n(c) Green'
        );
        expect(questions.map((q) => q.stem)).toEqual(['Capital of France?', 'Pick a colour']);
        expect(questions[0]?.options).toEqual(['Rome', 'Paris']);
        expect(questions[1]?.options).toEqual(['Red', 'Blue', 'Green']);
        expect(questions[1]?.correct).toBeNull();
    });

    it('reads the right option from a star before or after it, or before its label', () => {
        expect(one('Q\n*Rome\nParis').correct).toBe(0);
        expect(one('Q\nRome\nParis *').correct).toBe(1);
        expect(one('Q\nA) Rome\n*B) Paris')).toMatchObject({
            correct: 1,
            options: ['Rome', 'Paris'],
        });
        expect(one('Q\n- *Rome\n- Paris').correct).toBe(0);
    });

    it('reads an Answer line as a letter or as the words of an option', () => {
        expect(one('Q\nRome\nParis\nAnswer: B').correct).toBe(1);
        expect(one('Q\nRome\nParis\nanswer: paris').correct).toBe(1);
        expect(one('Q\nA) Rome\nB) Paris\nAns: B) Paris').correct).toBe(1);
        expect(one('2 + 2?\n2\n4\nCorrect answer: 4').correct).toBe(1);
    });

    it('counts an answer that names no option instead of guessing', () => {
        const parsed = parseQuizText('Q\nRome\nParis\nAnswer: London');
        expect(parsed.unmatched).toBe(1);
        expect(parsed.questions[0]?.correct).toBeNull();
    });

    it('takes a question with no options as a typed answer', () => {
        expect(one('Speed is distance divided by?\nAnswer: time')).toMatchObject({
            options: [],
            answer: 'time',
            correct: null,
        });
    });

    it('keeps an explanation, and finds nothing in nothing', () => {
        expect(one('Q\na) x\nb) y\nExplanation: because').explanation).toBe('because');
        expect(parseQuizText('  \n \n')).toEqual({ questions: [], unmatched: 0 });
    });
});

describe('quizQuestions', () => {
    it('drops empty options and keeps the right one pointing at the same words', () => {
        expect(
            quizQuestions([draft({ stem: ' Q ', options: ['', 'a', 'b'], correct: 2 })])
        ).toEqual({ questions: [{ stem: 'Q', options: ['a', 'b'], correct: 1 }] });
    });

    it('leaves a poll without a right answer, and a typed question without options', () => {
        expect(
            quizQuestions([
                draft({ stem: 'Poll', options: ['a', 'b'] }),
                draft({ stem: 'Typed', options: [], answer: 'x', explanation: 'y' }),
                blankQuestion(),
            ])
        ).toEqual({
            questions: [
                { stem: 'Poll', options: ['a', 'b'] },
                { stem: 'Typed', answer: 'x', explanation: 'y' },
            ],
        });
    });

    it.each([
        [[], 'needQuestion'],
        [[draft({ options: ['a', 'b'] })], 'needStem'],
        [[draft({ stem: 'Q', options: ['a', ''] })], 'needOptions'],
        [[draft({ stem: 'Q', options: '1234567'.split('') })], 'tooManyOptions'],
        [[draft({ stem: 'Q', options: ['a', 'b', ''], correct: 2 })], 'emptyRight'],
    ] as const)('refuses %j', (drafts, key) => {
        expect(quizQuestions([...drafts])).toMatchObject({ problem: { key } });
    });

    it('reads a saved or drafted question back into the editor', () => {
        expect(draftFromQuestion({ stem: 'Q' })).toEqual({
            stem: 'Q',
            options: [],
            correct: null,
            answer: '',
            explanation: '',
        });
    });
});
