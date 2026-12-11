import { describe, expect, it, vi } from 'vitest';

vi.mock('@/lib/auth/axiosInstance', () => ({ default: {} }));
vi.mock('@/constants/urls', () => ({ ONBOARDING_STEP_INSTANCES_BASE: '/x' }));

import {
    documentsConfigPayload,
    documentsConfigProblem,
    emptyDocumentsConfig,
    emptyPaymentConfig,
    paymentConfigPayload,
    paymentConfigProblem,
    readDocumentsConfig,
    readPaymentConfig,
} from './step-types';

describe('payment step settings', () => {
    it('asks for a real amount and sensible days', () => {
        const ok = { ...emptyPaymentConfig(), amount: '1500.50' };
        expect(paymentConfigProblem(ok)).toBeNull();
        for (const amount of ['', '0', '-1', '1.234', 'abc', '1e3']) {
            expect(paymentConfigProblem({ ...ok, amount })).toBe('payment.problems.amount');
        }
        expect(paymentConfigProblem({ ...ok, due_in_days: '400' })).toBe('payment.problems.days');
        expect(paymentConfigProblem({ ...ok, due_in_days: '' })).toBe('payment.problems.days');
        expect(paymentConfigProblem({ ...ok, due_in_days: '0' })).toBeNull();
    });

    it('survives a save and a reopen', () => {
        const config = { amount: '99', title: 'Prospectus', due_in_days: '0', instructions: 'Hi' };
        expect(readPaymentConfig(paymentConfigPayload(config))).toEqual(config);
    });
});

describe('documents step settings', () => {
    const doc = { key: 'a', name: 'ID', description: '', required: false, details: [] };

    it('needs at least one named document and named details', () => {
        expect(documentsConfigProblem(emptyDocumentsConfig())).toBe('documents.problems.none');
        const config = { ...emptyDocumentsConfig(), documents: [doc] };
        expect(documentsConfigProblem(config)).toBeNull();
        expect(documentsConfigProblem({ ...config, documents: [{ ...doc, name: ' ' }] })).toBe(
            'documents.problems.documentName'
        );
        expect(
            documentsConfigProblem({
                ...config,
                documents: [{ ...doc, details: [{ key: 'x', label: '' }] }],
            })
        ).toBe('documents.problems.detailName');
    });

    it('keeps keys, so papers already handed in stay attached after an edit', () => {
        const config = { instructions: '', review_required: false, documents: [doc] };
        expect(readDocumentsConfig(documentsConfigPayload(config))).toEqual(config);
    });
});
