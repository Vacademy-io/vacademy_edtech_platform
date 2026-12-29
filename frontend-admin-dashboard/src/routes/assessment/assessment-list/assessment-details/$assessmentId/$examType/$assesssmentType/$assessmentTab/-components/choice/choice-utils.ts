// "Attempt any N": the totals and checks the dialog shows before saving. The
// server computes the real ones the same way (every compulsory question, plus
// the N highest-marked questions of each choice). A choice with units picks
// whole questions whose parts are separate questions: N of those count.

import type { ChoiceGroup, ChoicePolicy } from '@/services/assessment-choice-groups';
import type { QuestionData } from '@/types/assessments/assessment-steps';

export interface ChoiceQuestion {
    id: string;
    sectionId: string;
    sectionName: string;
    /** Position inside its section, from 1. */
    number: number;
    marks: number;
    preview: string;
}

export interface ChoiceDraft {
    key: string;
    label?: string | null;
    questionIds: string[];
    attempt: string;
    policy: ChoicePolicy;
    /** Whole questions read as parts; `attempt` counts these. */
    units?: string[][];
}

export type ChoiceError = 'pickTwo' | 'attemptRange';

const PREVIEW_LENGTH = 90;

const marksOf = (markingJson: string | undefined): number => {
    try {
        const value = parseFloat(JSON.parse(markingJson || '{}')?.data?.totalMark);
        return Number.isFinite(value) ? value : 0;
    } catch {
        return 0;
    }
};

const plainText = (html: string): string => {
    const text = new DOMParser().parseFromString(html, 'text/html').body.textContent ?? '';
    const flat = text.replace(/\s+/g, ' ').trim();
    return flat.length > PREVIEW_LENGTH ? `${flat.slice(0, PREVIEW_LENGTH)}…` : flat;
};

export const toChoiceQuestions = (
    sections: Array<{ id: string; name: string }>,
    bySection: Record<string, QuestionData[] | undefined>
): ChoiceQuestion[] => {
    const seen = new Set<string>();
    return sections.flatMap((section) =>
        [...(bySection[section.id] ?? [])]
            .sort((a, b) => a.question_order - b.question_order)
            .map((q, index) => ({
                id: q.question_id,
                sectionId: section.id,
                sectionName: section.name,
                number: index + 1,
                marks: marksOf(q.marking_json),
                preview: plainText(q.question?.content ?? ''),
            }))
            .filter((q) => !seen.has(q.id) && seen.add(q.id))
    );
};

/**
 * What a choice picks from: its units (whole questions) limited to its questions, each
 * question left out of every unit on its own; without units, each question alone. As
 * the server reads them.
 */
export const choiceUnits = (questionIds: string[], units?: string[][] | null): string[][] => {
    if (!units || units.length === 0) return questionIds.map((id) => [id]);
    const members = new Set(questionIds);
    const placed = new Set<string>();
    const out = units
        .map((unit) => unit.filter((id) => members.has(id) && !placed.has(id) && placed.add(id)))
        .filter((unit) => unit.length > 0);
    return [...out, ...questionIds.filter((id) => !placed.has(id)).map((id) => [id])];
};

/** What a choice's questions add up to beyond what the choice is out of. */
export const leftOutMarks = (
    questionIds: string[],
    attempt: number,
    marksById: Map<string, number>,
    units?: string[][] | null
): number =>
    choiceUnits(questionIds, units)
        .map((unit) => unit.reduce((sum, id) => sum + (marksById.get(id) ?? 0), 0))
        .sort((a, b) => b - a)
        .slice(Math.max(attempt, 0))
        .reduce((sum, m) => sum + m, 0);

/** How many questions (or whole questions, with units) the choice picks from. */
export const choiceCount = (draft: Pick<ChoiceDraft, 'questionIds' | 'units'>): number =>
    choiceUnits(draft.questionIds, draft.units).length;

export const draftError = (draft: ChoiceDraft): ChoiceError | null => {
    const count = choiceCount(draft);
    if (count < 2) return 'pickTwo';
    const attempt = Number(draft.attempt);
    if (!Number.isInteger(attempt) || attempt < 1 || attempt >= count) {
        return 'attemptRange';
    }
    return null;
};

/** All questions added up, and what the paper is out of with these choices. */
export const paperTotals = (questions: ChoiceQuestion[], drafts: ChoiceDraft[]) => {
    const marksById = new Map(questions.map((q) => [q.id, q.marks]));
    const all = questions.reduce((sum, q) => sum + q.marks, 0);
    const leftOut = drafts
        .filter((d) => !draftError(d))
        .reduce(
            (sum, d) => sum + leftOutMarks(d.questionIds, Number(d.attempt), marksById, d.units),
            0
        );
    return { all: round(all), paper: round(all - leftOut) };
};

/**
 * A section's total with the saved choices applied. A choice spanning sections
 * is booked to the section of its first question, as the server does.
 */
export const sectionTotalWithChoices = (
    questions: Array<{ id: string; marks: number }>,
    groups: ChoiceGroup[]
): number => {
    const marksById = new Map(questions.map((q) => [q.id, q.marks]));
    const all = questions.reduce((sum, q) => sum + q.marks, 0);
    const leftOut = groups
        .filter((g) => marksById.has(g.question_ids[0] ?? ''))
        .reduce((sum, g) => sum + leftOutMarks(g.question_ids, g.attempt, marksById, g.units), 0);
    return round(all - leftOut);
};

export const toDrafts = (groups: ChoiceGroup[], questions: ChoiceQuestion[]): ChoiceDraft[] => {
    const onPaper = new Set(questions.map((q) => q.id));
    return groups.map((g, index) => ({
        key: g.id ?? `saved-${index}`,
        label: g.label,
        questionIds: g.question_ids.filter((id) => onPaper.has(id)),
        attempt: String(g.attempt),
        policy: g.policy,
        ...(g.units && g.units.length > 0 ? { units: g.units } : {}),
    }));
};

export const toGroups = (drafts: ChoiceDraft[]): ChoiceGroup[] =>
    drafts.map((d) => ({
        label: d.label,
        question_ids: d.questionIds,
        attempt: Number(d.attempt),
        policy: d.policy,
        // Kept as read; the server limits them to the questions picked here.
        ...(d.units && d.units.length > 0 ? { units: d.units } : {}),
    }));

/** "Q2, Q3, Q4", with the section name in front when the paper has more than one. */
export const describeQuestions = (questionIds: string[], questions: ChoiceQuestion[]): string => {
    const multiSection = new Set(questions.map((q) => q.sectionId)).size > 1;
    const bySection = new Map<string, string[]>();
    questions
        .filter((q) => questionIds.includes(q.id))
        .forEach((q) => {
            const list = bySection.get(q.sectionName) ?? [];
            bySection.set(q.sectionName, [...list, `Q${q.number}`]);
        });
    return [...bySection]
        .map(([name, list]) => (multiSection ? `${name}: ${list.join(', ')}` : list.join(', ')))
        .join(' · ');
};

/**
 * A choice's questions for a summary line: with units, one entry per whole question
 * ("Q21–Q23, Q24–Q26"); without, as `describeQuestions`.
 */
export const describeChoice = (
    questionIds: string[],
    units: string[][] | null | undefined,
    questions: ChoiceQuestion[]
): string => {
    if (!units || units.length === 0) return describeQuestions(questionIds, questions);
    const byId = new Map(questions.map((q) => [q.id, q]));
    return choiceUnits(questionIds, units)
        .map((unit) => unit.map((id) => byId.get(id)).filter((q): q is ChoiceQuestion => !!q))
        .filter((unit) => unit.length > 0)
        .map((unit) =>
            unit.length === 1
                ? `Q${unit[0]!.number}`
                : `Q${unit[0]!.number}–Q${unit[unit.length - 1]!.number}`
        )
        .join(', ');
};

const round = (value: number) => Math.round(value * 100) / 100;
