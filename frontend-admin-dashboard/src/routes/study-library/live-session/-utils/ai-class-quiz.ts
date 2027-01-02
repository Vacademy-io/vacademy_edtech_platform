import type { AiClassQuizQuestion } from '../-services/ai-class';

export const MAX_OPTIONS = 6;

/** A question as it is being written. */
export interface DraftQuestion {
    stem: string;
    /** None: learners type their answer. */
    options: string[];
    /** Index of the right option; null for a poll. */
    correct: number | null;
    /** The expected typed answer, for a question with no options. */
    answer: string;
    explanation: string;
}

const STEM_LABEL = /^(?:q(?:uestion)?\s*\d*\s*[:.)]|\d+\s*[.)])\s*/i;
const OPTION_LABEL = /^(?:[-•]\s*|\(?[a-z][.)]\s+|\([a-z]\)\s*)/i;
const ANSWER_LINE = /^(?:correct\s+answer|answer|ans)\s*[:\-]\s*(.*)$/i;
const EXPLANATION_LINE = /^explanation\s*:\s*(.*)$/i;

/** An option's text, and whether a `*` before or after it marks it as right. */
const readOption = (line: string): { text: string; marked: boolean } => {
    let text = line.trim();
    let marked = false;
    const unstar = () => {
        const bare = text.replace(/^\*+\s*/, '').replace(/\s*\*+$/, '');
        if (bare !== text) marked = true;
        text = bare;
    };
    unstar();
    text = text.replace(OPTION_LABEL, '');
    unstar();
    return { text: text.trim(), marked };
};

/** Which option "Answer: …" means: its own words first, then its letter. */
const optionFor = (answer: string, options: string[]): number | null => {
    const wanted = answer.trim().toLowerCase();
    const byText = options.findIndex((option) => option.toLowerCase() === wanted);
    if (byText >= 0) return byText;
    const letter = /^\(?([a-z])(?:[.)].*)?$/.exec(wanted)?.[1];
    if (!letter) return null;
    const index = letter.charCodeAt(0) - 'a'.charCodeAt(0);
    return index < options.length ? index : null;
};

/**
 * Questions out of pasted text: blocks separated by blank lines, the question first, then one
 * option per line. `unmatched` counts "Answer:" lines that named no option.
 */
export const parseQuizText = (text: string): { questions: DraftQuestion[]; unmatched: number } => {
    let unmatched = 0;
    const questions: DraftQuestion[] = [];
    for (const block of text.replace(/\r\n?/g, '\n').split(/\n\s*\n/)) {
        const lines = block
            .split('\n')
            .map((line) => line.trim())
            .filter(Boolean);
        const [first, ...rest] = lines;
        if (!first) continue;
        const stem = first.replace(STEM_LABEL, '').trim();
        if (!stem) continue;
        const options: string[] = [];
        let correct: number | null = null;
        let answer = '';
        let explanation = '';
        for (const line of rest) {
            const answered = ANSWER_LINE.exec(line);
            const explained = EXPLANATION_LINE.exec(line);
            if (answered) {
                answer = (answered[1] ?? '').trim();
            } else if (explained) {
                explanation = (explained[1] ?? '').trim();
            } else {
                const option = readOption(line);
                if (!option.text) continue;
                if (option.marked) correct = options.length;
                options.push(option.text);
            }
        }
        if (options.length > 0 && answer) {
            const found = optionFor(answer, options);
            if (found === null) unmatched += 1;
            else correct = found;
            answer = '';
        }
        questions.push({ stem, options, correct, answer, explanation });
    }
    return { questions, unmatched };
};

export const blankQuestion = (): DraftQuestion => ({
    stem: '',
    options: ['', ''],
    correct: null,
    answer: '',
    explanation: '',
});

/** Nothing has been typed into it. */
export const isBlankQuestion = (q: DraftQuestion): boolean =>
    !q.stem.trim() &&
    q.options.every((option) => !option.trim()) &&
    !q.answer.trim() &&
    !q.explanation.trim();

export const draftFromQuestion = (q: AiClassQuizQuestion): DraftQuestion => ({
    stem: q.stem,
    options: q.options ?? [],
    correct: q.correct ?? null,
    answer: q.answer ?? '',
    explanation: q.explanation ?? '',
});

export type QuizProblem = {
    key: 'needQuestion' | 'needStem' | 'needOptions' | 'tooManyOptions' | 'emptyRight';
    number: number;
};

/** The questions as the server takes them, or the first thing wrong. Empty options are dropped. */
export const quizQuestions = (
    drafts: DraftQuestion[]
): { questions: AiClassQuizQuestion[] } | { problem: QuizProblem } => {
    const questions: AiClassQuizQuestion[] = [];
    for (const [index, draft] of drafts.entries()) {
        const number = index + 1;
        if (isBlankQuestion(draft)) continue;
        if (!draft.stem.trim()) return { problem: { key: 'needStem', number } };
        const filled = draft.options
            .map((text, at) => ({ text: text.trim(), at }))
            .filter((option) => option.text);
        if (filled.length === 1) return { problem: { key: 'needOptions', number } };
        if (filled.length > MAX_OPTIONS) return { problem: { key: 'tooManyOptions', number } };
        const correct = filled.findIndex((option) => option.at === draft.correct);
        if (filled.length > 0 && draft.correct !== null && correct < 0) {
            return { problem: { key: 'emptyRight', number } };
        }
        questions.push({
            stem: draft.stem.trim(),
            ...(filled.length > 0 ? { options: filled.map((option) => option.text) } : {}),
            ...(filled.length > 0 && correct >= 0 ? { correct } : {}),
            ...(filled.length === 0 && draft.answer.trim() ? { answer: draft.answer.trim() } : {}),
            ...(draft.explanation.trim() ? { explanation: draft.explanation.trim() } : {}),
        });
    }
    return questions.length > 0 ? { questions } : { problem: { key: 'needQuestion', number: 0 } };
};
