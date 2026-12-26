import { describe, expect, it, vi } from 'vitest';

vi.mock('@/lib/auth/axiosInstance', () => ({ default: { get: vi.fn() } }));

import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import {
    NO_FEE_PLAN,
    feePlanOptionValue,
    fetchCentreFeePlanOptions,
    resolveFeePlanChoice,
    type CentreFeePlanOption,
} from './centre-fee-plan-options';

const http = authenticatedAxiosInstance as unknown as { get: ReturnType<typeof vi.fn> };

const option = (over: Partial<CentreFeePlanOption>): CentreFeePlanOption => ({
    payment_option_id: 'opt-1',
    name: 'Plan',
    type: 'ONE_TIME',
    is_fee_schedule: false,
    complex_payment_option_id: null,
    amount: null,
    currency: null,
    enroll_invite_id: 'invite-1',
    offered_by: 'INSTITUTE',
    ...over,
});

const schedule = option({
    payment_option_id: 'opt-schedule',
    type: 'CPO',
    is_fee_schedule: true,
    complex_payment_option_id: 'schedule-1',
});
const oneTime = option({ payment_option_id: 'opt-one-time' });

describe('feePlanOptionValue', () => {
    it('uses the schedule id for a fee schedule and the option id otherwise', () => {
        expect(feePlanOptionValue(schedule)).toBe('schedule-1');
        expect(feePlanOptionValue(oneTime)).toBe('opt-one-time');
        expect(feePlanOptionValue({ ...schedule, complex_payment_option_id: null })).toBe(
            'opt-schedule'
        );
    });
});

describe('resolveFeePlanChoice', () => {
    it('leaves the selection untouched with the setting off, whatever the batches', () => {
        for (const batchCount of [0, 1, 3]) {
            expect(
                resolveFeePlanChoice({ enabled: false, batchCount, selected: 'any-id', options: [] })
            ).toEqual({ value: 'any-id', blocked: false, isFeeSchedule: true });
            expect(
                resolveFeePlanChoice({
                    enabled: false,
                    batchCount,
                    selected: NO_FEE_PLAN,
                    options: [],
                })
            ).toEqual({ value: NO_FEE_PLAN, blocked: false, isFeeSchedule: false });
        }
    });

    it('sends no plan with the setting on and more than one batch', () => {
        expect(
            resolveFeePlanChoice({
                enabled: true,
                batchCount: 2,
                selected: 'schedule-1',
                options: [schedule],
            })
        ).toEqual({ value: NO_FEE_PLAN, blocked: true, isFeeSchedule: false });
    });

    it('keeps a plan offered for the one batch', () => {
        const options = [schedule, oneTime];
        expect(
            resolveFeePlanChoice({ enabled: true, batchCount: 1, selected: 'schedule-1', options })
        ).toEqual({ value: 'schedule-1', blocked: false, isFeeSchedule: true });
        expect(
            resolveFeePlanChoice({ enabled: true, batchCount: 1, selected: 'opt-one-time', options })
        ).toEqual({ value: 'opt-one-time', blocked: false, isFeeSchedule: false });
    });

    it('drops a plan that is not offered for the batch', () => {
        expect(
            resolveFeePlanChoice({
                enabled: true,
                batchCount: 1,
                selected: 'not-listed',
                options: [schedule],
            })
        ).toEqual({ value: NO_FEE_PLAN, blocked: false, isFeeSchedule: false });
    });
});

describe('fetchCentreFeePlanOptions', () => {
    it('asks for one batch of one centre and reads the answer', async () => {
        http.get.mockResolvedValueOnce({ data: { enabled: true, options: [oneTime] } });
        const result = await fetchCentreFeePlanOptions('inst-1', 'centre-1', 'batch-1');
        expect(http.get.mock.calls[0]?.[1]).toEqual({
            params: { instituteId: 'inst-1', subOrgId: 'centre-1', packageSessionId: 'batch-1' },
        });
        expect(result).toEqual({ enabled: true, options: [oneTime] });
    });

    it('lists nothing when the choice is not enabled', async () => {
        http.get.mockResolvedValueOnce({ data: { enabled: false, options: [oneTime] } });
        expect(await fetchCentreFeePlanOptions('inst-1', 'centre-1', 'batch-1')).toEqual({
            enabled: false,
            options: [],
        });
        http.get.mockResolvedValueOnce({ data: null });
        expect(await fetchCentreFeePlanOptions('inst-1', 'centre-1', 'batch-1')).toEqual({
            enabled: false,
            options: [],
        });
    });
});
