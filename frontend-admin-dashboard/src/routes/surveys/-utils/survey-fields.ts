import {
    BUILT_IN_REGISTRATION_FIELDS,
    isBuiltInRegistrationField,
    withBuiltInRegistrationFields,
} from '@/components/common/custom-fields/builtin-registration-fields';
import type {
    CustomFieldConfig,
    DropdownOption,
} from '@/components/common/custom-fields/AddCustomFieldDialog';
import type { InstituteDefaultField } from '@/services/custom-field-mappings';
import type { SurveyQuestionType } from '../-types/survey-types';
import { newOption, newQuestion, type DraftQuestion } from './survey-draft';

/** An option as an institute's custom field stores it. */
const optionLabels = (config?: string | null): string[] => {
    if (!config) return [];
    try {
        const parsed = JSON.parse(config);
        // eslint-disable-next-line @typescript-eslint/no-explicit-any
        const label = (o: any): string =>
            String(typeof o === 'string' ? o : o?.value ?? o?.label ?? o?.name ?? '').trim();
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

/** How a survey question reads as a form-field type (the rows and dialog the other forms use). */
const FIELD_TYPE_FOR_QUESTION: Record<SurveyQuestionType, string> = {
    SHORT_TEXT: 'text',
    LONG_TEXT: 'textarea',
    NUMBER: 'number',
    EMAIL: 'email',
    URL: 'url',
    DATE: 'date',
    PHONE: 'phone',
    DROPDOWN: 'dropdown',
    SINGLE_CHOICE: 'radio',
    MULTI_CHOICE: 'multi_select',
    RATING: 'radio',
    SCALE: 'number',
};

export const fieldTypeOf = (q: Pick<DraftQuestion, 'type'>): string =>
    FIELD_TYPE_FOR_QUESTION[q.type];

const fieldQuestion = (type: SurveyQuestionType, title: string): DraftQuestion => ({
    ...newQuestion(type),
    title,
    required: true,
});

/**
 * The title of the registration-form block. It is saved with the survey and shown to
 * respondents, so it is plain text like the field labels, never a translation key read
 * before the locale has loaded.
 */
export const DETAILS_SECTION_TITLE = 'Your details';

/** The trio every registration form starts with (same labels, required). */
export const builtInDetailQuestions = (): DraftQuestion[] =>
    BUILT_IN_REGISTRATION_FIELDS.map((f) =>
        fieldQuestion(TYPE_FOR_CUSTOM_FIELD[f.type] ?? 'SHORT_TEXT', f.label)
    );

/**
 * What the shared "Add Custom Field" dialog returns, as a survey question. `previous` is the
 * field being edited, so it keeps its identity and position. Null for a kind a survey cannot show.
 */
export const questionFromDialog = (
    type: string,
    name: string,
    options?: DropdownOption[],
    config?: CustomFieldConfig,
    previous?: DraftQuestion
): DraftQuestion | null => {
    const q = questionFromCustomField({
        fieldName: name,
        fieldType: type,
        config: options ? JSON.stringify(options.map((o) => o.value)) : null,
        required: config?.isRequired !== false,
    });
    if (!q) return null;
    q.helpText = config?.helpText ?? '';
    return previous ? { ...q, key: previous.key } : q;
};

/**
 * The registration form of a new survey: the institute's default fields (Settings), topped up
 * with Full Name / Email / Phone Number, as the live-class form does.
 */
export const detailQuestionsFromInstitute = (fields: InstituteDefaultField[]): DraftQuestion[] => {
    const own = fields
        .filter((f) => f.status === 'ACTIVE' && f.custom_field && !f.custom_field.isHidden)
        .sort(
            (a, b) =>
                (a.individual_order ?? a.custom_field.formOrder ?? 0) -
                (b.individual_order ?? b.custom_field.formOrder ?? 0)
        )
        .flatMap((f) => {
            const { fieldName, fieldType, fieldKey, config } = f.custom_field;
            const builtIn = isBuiltInRegistrationField({
                key: fieldKey,
                label: fieldName,
                type: fieldType,
                config,
            });
            const q = questionFromCustomField({
                fieldName,
                fieldType,
                config,
                required: builtIn || Boolean(f.is_mandatory ?? f.custom_field.isMandatory),
            });
            return q ? [q] : [];
        });
    return withBuiltInRegistrationFields(
        own,
        (q) => ({ label: q.title, type: fieldTypeOf(q) }),
        (builtIn) =>
            fieldQuestion(TYPE_FOR_CUSTOM_FIELD[builtIn.type] ?? 'SHORT_TEXT', builtIn.label)
    );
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
