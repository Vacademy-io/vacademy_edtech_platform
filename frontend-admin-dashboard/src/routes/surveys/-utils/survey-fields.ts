import type { SurveyQuestionType } from '../-types/survey-types';
import { newOption, newQuestion, type DraftQuestion } from './survey-draft';

/**
 * The fields the live-session registration form starts with, as survey questions: who the
 * person is and the two ways to reach them. Required by default, like there; the admin can
 * switch any of them off afterwards.
 */
export interface BuiltInSurveyField {
    id: 'full_name' | 'email' | 'phone';
    type: SurveyQuestionType;
    title: string;
}

export const BUILT_IN_SURVEY_FIELDS: BuiltInSurveyField[] = [
    { id: 'full_name', type: 'SHORT_TEXT', title: 'Full name' },
    { id: 'email', type: 'EMAIL', title: 'Email' },
    { id: 'phone', type: 'PHONE', title: 'Phone number' },
];

export const questionFromBuiltIn = (field: BuiltInSurveyField): DraftQuestion => ({
    ...newQuestion(field.type),
    title: field.title,
    required: true,
});

/** An option as an institute's custom field stores it. */
const optionLabels = (config?: string | null): string[] => {
    if (!config) return [];
    try {
        const parsed = JSON.parse(config);
        // eslint-disable-next-line @typescript-eslint/no-explicit-any
        const label = (o: any): string => String(o?.value ?? o?.label ?? o?.name ?? '').trim();
        // Written by three generations of the custom-field editor: a bare array,
        // { options: [...] }, and the older { coommaSepartedOptions: "a,b" } (sic).
        if (Array.isArray(parsed)) return parsed.map(label).filter(Boolean);
        if (Array.isArray(parsed?.options)) return parsed.options.map(label).filter(Boolean);
        if (typeof parsed?.coommaSepartedOptions === 'string') {
            return parsed.coommaSepartedOptions
                .split(',')
                .map((v: string) => v.trim())
                .filter(Boolean);
        }
    } catch {
        /* not JSON: no options */
    }
    return [];
};

const TYPE_FOR_CUSTOM_FIELD: Record<string, SurveyQuestionType> = {
    text: 'SHORT_TEXT',
    textfield: 'SHORT_TEXT',
    textarea: 'LONG_TEXT',
    number: 'NUMBER',
    email: 'EMAIL',
    url: 'URL',
    date: 'DATE',
    phone: 'PHONE',
    dropdown: 'DROPDOWN',
    radio: 'SINGLE_CHOICE',
    multi_select: 'MULTI_CHOICE',
    checkbox: 'SINGLE_CHOICE', // a Yes / No tick
};

/** The institute custom-field kinds a survey cannot draw (a file upload needs the media service). */
export const isUnsupportedCustomField = (fieldType: string): boolean =>
    !(fieldType.toLowerCase() in TYPE_FOR_CUSTOM_FIELD);

/**
 * One of the institute's own custom fields (Settings → Custom fields) as a survey question.
 * It is a copy: later edits to the field there do not change surveys already built from it.
 * Returns null for a kind a survey cannot show.
 */
export const questionFromCustomField = (field: {
    fieldName: string;
    fieldType: string;
    config?: string | null;
    required?: boolean;
}): DraftQuestion | null => {
    const kind = field.fieldType.toLowerCase();
    const type = TYPE_FOR_CUSTOM_FIELD[kind];
    if (!type) return null;
    const q = newQuestion(type);
    q.title = field.fieldName;
    q.required = Boolean(field.required);
    if (kind === 'checkbox') {
        q.options = [newOption('Yes'), newOption('No')];
    } else if (type === 'DROPDOWN' || type === 'SINGLE_CHOICE' || type === 'MULTI_CHOICE') {
        const labels = optionLabels(field.config);
        if (labels.length >= 2) q.options = labels.map((l) => newOption(l));
        // A choice field with fewer than two options keeps the two blanks of a new question,
        // so the admin sees what to fill in rather than an invalid question.
    }
    return q;
};

const IDENTITY_WORDS = /\b(name|e-?mail|phone|mobile|contact|whatsapp)\b/i;

/**
 * Whether a question asks who the person is. In an anonymous survey such an answer shows up
 * in the results, so the builder warns about it.
 */
export const identifiesRespondent = (q: Pick<DraftQuestion, 'type' | 'title'>): boolean =>
    q.type === 'EMAIL' ||
    q.type === 'PHONE' ||
    ((q.type === 'SHORT_TEXT' || q.type === 'LONG_TEXT') && IDENTITY_WORDS.test(q.title));
