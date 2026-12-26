import { describe, expect, it } from 'vitest';
import {
    builtInDetailQuestions,
    detailQuestionsFromInstitute,
    identifiesRespondent,
    isUnsupportedCustomField,
    questionFromCustomField,
    questionFromDialog,
} from './survey-fields';

describe('registration form fields', () => {
    it('start as the live-class trio, required', () => {
        expect(builtInDetailQuestions().map((q) => [q.type, q.title, q.required])).toEqual([
            ['SHORT_TEXT', 'Full Name', true],
            ['EMAIL', 'Email', true],
            ['PHONE', 'Phone Number', true],
        ]);
    });

    it('turns what the shared dialog returns into a question, keeping the edited field', () => {
        const added = questionFromDialog('dropdown', 'City', [
            { id: '0', value: 'Pune' },
            { id: '1', value: 'Delhi' },
        ]);
        expect(added).toMatchObject({ type: 'DROPDOWN', title: 'City', required: true });
        expect(added?.options.map((o) => o.label)).toEqual(['Pune', 'Delhi']);

        const edited = questionFromDialog(
            'textfield',
            'Town',
            undefined,
            { isRequired: false, helpText: 'Where you live' },
            added!
        );
        expect(edited).toMatchObject({
            key: added!.key,
            type: 'SHORT_TEXT',
            required: false,
            helpText: 'Where you live',
        });
        expect(questionFromDialog('file', 'CV')).toBeNull();
    });

    it('uses the institute default fields, topped up with any of the trio it lacks', () => {
        const field = (fieldName: string, fieldType: string, order: number, extra = {}) => ({
            id: fieldName,
            status: 'ACTIVE',
            individual_order: order,
            is_mandatory: false,
            custom_field: {
                id: fieldName,
                fieldKey: fieldName.toLowerCase(),
                fieldName,
                fieldType,
                config: null,
                isMandatory: false,
                isFilter: false,
                isSortable: false,
                isHidden: false,
                formOrder: order,
                ...extra,
            },
        });
        const qs = detailQuestionsFromInstitute([
            field('Branch', 'text', 2),
            field('Name', 'text', 1),
            field('Secret', 'text', 3, { isHidden: true }),
            field('CV', 'file', 4),
        ]);
        expect(qs.map((q) => [q.title, q.required])).toEqual([
            ['Name', true],
            ['Branch', false],
            ['Email', true],
            ['Phone Number', true],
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
        const q = questionFromCustomField({
            fieldName: 'Parent name',
            fieldType: 'TEXT',
            required: true,
        });
        expect(q).toMatchObject({ title: 'Parent name', type: 'SHORT_TEXT', required: true });
    });

    it('reads options from all three config shapes', () => {
        const shapes = [
            JSON.stringify([{ value: 'A' }, { value: 'B' }, { value: 'C' }]),
            JSON.stringify({ options: [{ label: 'A' }, { label: 'B' }, { label: 'C' }] }),
            JSON.stringify({ coommaSepartedOptions: 'A, B ,C' }),
        ];
        for (const config of shapes) {
            const q = questionFromCustomField({
                fieldName: 'Class',
                fieldType: 'dropdown',
                config,
            });
            expect(q?.type).toBe('DROPDOWN');
            expect(q?.options.map((o) => o.label)).toEqual(['A', 'B', 'C']);
        }
    });

    it('turns radio and multi-select into choices, and a checkbox into Yes / No', () => {
        expect(
            questionFromCustomField({ fieldName: 'x', fieldType: 'radio', config: '["A","B"]' })
                ?.type
        ).toBe('SINGLE_CHOICE');
        expect(
            questionFromCustomField({
                fieldName: 'x',
                fieldType: 'multi_select',
                config: '["A","B"]',
            })?.type
        ).toBe('MULTI_CHOICE');
        const box = questionFromCustomField({ fieldName: 'Agree?', fieldType: 'checkbox' });
        expect(box?.type).toBe('SINGLE_CHOICE');
        expect(box?.options.map((o) => o.label)).toEqual(['Yes', 'No']);
    });

    it('keeps two blank options when a choice field has none stored', () => {
        const q = questionFromCustomField({
            fieldName: 'City',
            fieldType: 'dropdown',
            config: 'not json',
        });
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
        expect(identifiesRespondent({ type: 'SHORT_TEXT', title: 'Favourite subject' })).toBe(
            false
        );
        expect(identifiesRespondent({ type: 'LONG_TEXT', title: 'Anything else?' })).toBe(false);
        expect(identifiesRespondent({ type: 'RATING', title: 'Name the best part' })).toBe(false);
    });
});
