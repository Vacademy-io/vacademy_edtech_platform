import { describe, expect, it, vi } from 'vitest';

vi.mock('@/lib/auth/axiosInstance', () => ({ default: {} }));
vi.mock('@/components/shared/intakes/intakes', () => ({ updateIntake: vi.fn() }));

import {
    PROCESS_TEMPLATES,
    feesMissingAmount,
    templateStepPayload,
    type TemplateStep,
} from './process-templates';
import { DOCUMENT_SUGGESTIONS } from './step-types';
import en from '../../../../../public/locales/en/audienceManagerProcessTemplates.json';

const t = ((key: string) => key) as never;
const step = (template: string, key: string) =>
    PROCESS_TEMPLATES.find((x) => x.id === template)!.steps.find(
        (s) => s.key === key
    ) as TemplateStep;

describe('process templates', () => {
    it('names every template, step, field and checklist item', () => {
        const words = en as unknown as Record<string, Record<string, unknown>>;
        for (const template of PROCESS_TEMPLATES) {
            expect(words.templates![template.id]).toBeTruthy();
            for (const s of template.steps) {
                expect(words.steps![s.key], s.key).toBeTruthy();
                for (const f of s.fields ?? []) expect(words.fields![f.key], f.key).toBeTruthy();
                for (const c of s.checklist ?? []) expect(words.checklist![c], c).toBeTruthy();
                for (const d of s.documents ?? [])
                    expect(
                        DOCUMENT_SUGGESTIONS.some((x) => x.id === d),
                        d
                    ).toBe(true);
            }
        }
    });

    it('puts the offer before the fee that confirms the place, and enrolment after it', () => {
        for (const template of PROCESS_TEMPLATES) {
            const types = template.steps.map((s) => s.type);
            const enrol = types.indexOf('ENROL');
            expect(enrol).toBeGreaterThan(types.lastIndexOf('PAYMENT'));
            if (types.includes('SELECTION'))
                expect(types.indexOf('SELECTION')).toBeLessThan(types.lastIndexOf('PAYMENT'));
        }
    });

    it('asks for an amount only for the fees that are ticked', () => {
        const base = { template: 'school' as const, amounts: {} };
        expect(feesMissingAmount({ ...base, steps: ['applicationForm', 'offer'] })).toEqual([]);
        expect(feesMissingAmount({ ...base, steps: ['registrationFee', 'admissionFee'] })).toEqual([
            'registrationFee',
            'admissionFee',
        ]);
        expect(
            feesMissingAmount({
                template: 'school',
                steps: ['registrationFee', 'admissionFee'],
                amounts: { registrationFee: '500', admissionFee: '0' },
            })
        ).toEqual(['admissionFee']);
    });

    it('reuses a question the institute already has instead of making it again', () => {
        const payload = templateStepPayload(
            step('school', 'applicationForm'),
            1,
            undefined,
            new Map([['fields.address', 'existing-1']]),
            t,
            t
        );
        const address = payload.fields!.find((f) => f.institute_custom_field_id === 'existing-1');
        expect(address?.new_field).toBeUndefined();
        expect(payload.fields!.filter((f) => f.new_field).length).toBe(payload.fields!.length - 1);
        // The family fills the form in themselves when the intake lets them.
        expect(payload.role_access!.find((a) => a.role_key === 'STUDENT')?.can_edit).toBe(true);
    });

    it('builds each kind of step with settings the server accepts', () => {
        const fee = templateStepPayload(step('school', 'admissionFee'), 5, '2500', new Map(), t, t);
        expect(fee.step_type_config).toMatchObject({ amount: 2500, due_in_days: 7 });
        const papers = templateStepPayload(
            step('college', 'documents'),
            3,
            undefined,
            new Map(),
            t,
            t
        );
        const documents = (
            papers.step_type_config as { documents: { name: string; details: unknown[] }[] }
        ).documents;
        expect(documents.map((d) => d.name)).toEqual([
            'suggestions.photoId',
            'suggestions.marksheet',
            'suggestions.transferCertificate',
            'suggestions.photo',
        ]);
        const test = templateStepPayload(
            step('college', 'entranceTest'),
            4,
            undefined,
            new Map(),
            t,
            t
        );
        expect(test.step_type_config).toMatchObject({ mode: 'IN_PERSON' });
        const task = templateStepPayload(
            step('coaching', 'welcome'),
            6,
            undefined,
            new Map(),
            t,
            t
        );
        expect((task.step_type_config as { checklist: unknown[] }).checklist).toHaveLength(3);
        expect(task.role_access!.find((a) => a.role_key === 'STUDENT')?.can_edit).toBe(false);
    });
});
