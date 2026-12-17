import { describe, expect, it } from 'vitest';
import {
    BUILT_IN_SURVEY_FIELDS,
    identifiesRespondent,
    isUnsupportedCustomField,
    questionFromBuiltIn,
    questionFromCustomField,
} from './survey-fields';

describe('built-in fields', () => {
    it('are the live-session trio, required by default', () => {
        const qs = BUILT_IN_SURVEY_FIELDS.map(questionFromBuiltIn);
        expect(qs.map((q) => [q.type, q.title, q.required])).toEqual([
            ['SHORT_TEXT', 'Full name', true],
            ['EMAIL', 'Email', true],
            ['PHONE', 'Phone number', true],
        ]);
    });
});

describe('questionFromCustomField', () => {
    it('maps the simple kinds', () => {
        const kinds: [string, string][] = [
            ['text', 'SHORT_TEXT'],
            ['textarea', 'LONG_TEXT'],
            ['number', 'NUMBER'],
            ['email', 'EMAIL'],
            ['url', 'URL'],
            ['date', 'DATE'],
            ['phone', 'PHONE'],
        ];
        for (const [from, to] of kinds) {
            expect(questionFromCustomField({ fieldName: 'F', fieldType: from })?.type).toBe(to);
        }
    });

    it('carries the label and required flag, and is case-insensitive', () => {
        const q = questionFromCustomField({ fieldName: 'Parent name', fieldType: 'TEXT', required: true });
        expect(q).toMatchObject({ title: 'Parent name', type: 'SHORT_TEXT', required: true });
    });

    it('reads options from all three config shapes', () => {
        const shapes = [
            JSON.stringify([{ value: 'A' }, { value: 'B' }, { value: 'C' }]),
            JSON.stringify({ options: [{ label: 'A' }, { label: 'B' }, { label: 'C' }] }),
            JSON.stringify({ coommaSepartedOptions: 'A, B ,C' }),
        ];
        for (const config of shapes) {
            const q = questionFromCustomField({ fieldName: 'Class', fieldType: 'dropdown', config });
            expect(q?.type).toBe('DROPDOWN');
            expect(q?.options.map((o) => o.label)).toEqual(['A', 'B', 'C']);
        }
    });

    it('turns radio and multi-select into choices, and a checkbox into Yes / No', () => {
        expect(questionFromCustomField({ fieldName: 'x', fieldType: 'radio', config: '["A","B"]' })?.type).toBe('SINGLE_CHOICE');
        expect(questionFromCustomField({ fieldName: 'x', fieldType: 'multi_select', config: '["A","B"]' })?.type).toBe('MULTI_CHOICE');
        const box = questionFromCustomField({ fieldName: 'Agree?', fieldType: 'checkbox' });
        expect(box?.type).toBe('SINGLE_CHOICE');
        expect(box?.options.map((o) => o.label)).toEqual(['Yes', 'No']);
    });

    it('keeps two blank options when a choice field has none stored', () => {
        const q = questionFromCustomField({ fieldName: 'City', fieldType: 'dropdown', config: 'not json' });
        expect(q?.options).toHaveLength(2);
    });

    it('skips a file upload', () => {
        expect(questionFromCustomField({ fieldName: 'CV', fieldType: 'file' })).toBeNull();
        expect(isUnsupportedCustomField('file')).toBe(true);
        expect(isUnsupportedCustomField('text')).toBe(false);
    });
});

describe('identifiesRespondent', () => {
    it('flags email, phone, and name-like text questions', () => {
        expect(identifiesRespondent({ type: 'EMAIL', title: 'x' })).toBe(true);
        expect(identifiesRespondent({ type: 'PHONE', title: 'x' })).toBe(true);
        expect(identifiesRespondent({ type: 'SHORT_TEXT', title: 'Your name' })).toBe(true);
        expect(identifiesRespondent({ type: 'SHORT_TEXT', title: 'WhatsApp number' })).toBe(true);
    });

    it('leaves ordinary questions alone', () => {
        expect(identifiesRespondent({ type: 'SHORT_TEXT', title: 'Favourite subject' })).toBe(false);
        expect(identifiesRespondent({ type: 'LONG_TEXT', title: 'Anything else?' })).toBe(false);
        expect(identifiesRespondent({ type: 'RATING', title: 'Name the best part' })).toBe(false);
    });
});
