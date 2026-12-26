import { beforeEach, describe, expect, it, vi } from 'vitest';
import { QueryClient } from '@tanstack/react-query';
import { GET_REFERRAL_LIST_URL } from '@/constants/urls';
import type { IndividualInviteLinkDetails } from '@/types/study-library/individual-invite-interface';
import { getMatchingPaymentAndReferralPlanForAPIs, type PaymentOption } from '../-utils/helper';
import {
    handleGetReferralProgramDetails,
    handleGetReferralProgramDetailsIfAllowed,
    referralOptionsOfInvite,
    type ReferralProgramDetailsIfAllowed,
} from './referral-services';

const axiosMock = vi.hoisted(() => vi.fn());

vi.mock('@/lib/auth/axiosInstance', () => ({ default: axiosMock }));
vi.mock('@/constants/helper', async (importOriginal) => ({
    ...(await importOriginal<typeof import('@/constants/helper')>()),
    getInstituteId: () => 'institute-1',
}));

const referral = (id: string, name: string) => ({
    id,
    name,
    status: 'ACTIVE',
    source: 'INSTITUTE',
    source_id: 'institute-1',
    referrer_discount_json: '{}',
    referee_discount_json: '{}',
    referrer_vesting_days: 0,
    tag: '',
    description: '',
    created_at: '2026-01-01T00:00:00Z',
    updated_at: '2026-01-01T00:00:00Z',
});

const answer = (status: number, data: unknown) =>
    Object.assign(new Error(`Request failed with status code ${status}`), {
        response: { status, data },
    });

const refusal = () =>
    answer(403, { ex: 'Referral options are for the staff', responseCode: '403 FORBIDDEN' });

describe('the referral list for the invite dialog', () => {
    beforeEach(() => {
        axiosMock.mockReset();
    });

    it('asks for the list of the institute and passes it on', async () => {
        const list = [referral('r-1', 'Friends'), referral('r-2', 'Family')];
        axiosMock.mockResolvedValue({ data: list });

        const result = await handleGetReferralProgramDetailsIfAllowed().queryFn();

        expect(result).toEqual({ options: list, refused: false });
        expect(axiosMock).toHaveBeenCalledTimes(1);
        expect(axiosMock).toHaveBeenCalledWith({
            method: 'GET',
            url: GET_REFERRAL_LIST_URL,
            params: { source: 'INSTITUTE', sourceId: 'institute-1' },
        });
    });

    it('answers a 403 with an empty list marked as refused, after one request', async () => {
        axiosMock.mockRejectedValue(refusal());

        const result = await handleGetReferralProgramDetailsIfAllowed().queryFn();

        expect(result).toEqual({ options: [], refused: true });
        expect(axiosMock).toHaveBeenCalledTimes(1);
    });

    it('gives the same empty list when a refused list is read again', async () => {
        axiosMock.mockRejectedValue(refusal());
        const client = new QueryClient();
        const list = handleGetReferralProgramDetailsIfAllowed();

        await client.fetchQuery(list);
        const first = client.getQueryData<ReferralProgramDetailsIfAllowed>(list.queryKey);
        await client.invalidateQueries({ queryKey: list.queryKey });
        await client.fetchQuery(list);
        const second = client.getQueryData<ReferralProgramDetailsIfAllowed>(list.queryKey);

        expect(axiosMock).toHaveBeenCalledTimes(2);
        expect(first?.refused).toBe(true);
        expect(second?.options).toBe(first?.options);
    });

    it('does not ask again after a 403, also where failed requests are repeated', async () => {
        axiosMock.mockRejectedValue(refusal());
        const client = new QueryClient({
            defaultOptions: { queries: { retry: 3, retryDelay: 0 } },
        });

        const result = await client.fetchQuery(handleGetReferralProgramDetailsIfAllowed());

        expect(result.refused).toBe(true);
        expect(axiosMock).toHaveBeenCalledTimes(1);
    });

    it('throws every other failure', async () => {
        const serverError = answer(500, { ex: 'Something broke' });
        axiosMock.mockRejectedValueOnce(serverError);
        await expect(handleGetReferralProgramDetailsIfAllowed().queryFn()).rejects.toBe(
            serverError
        );

        const noAnswer = new Error('Network Error');
        axiosMock.mockRejectedValueOnce(noAnswer);
        await expect(handleGetReferralProgramDetailsIfAllowed().queryFn()).rejects.toBe(noAnswer);
    });

    it('throws a 403 that says the token is not accepted', async () => {
        const tokenNotAccepted = answer(403, { error: 'TOKEN_INVALID' });
        axiosMock.mockRejectedValue(tokenNotAccepted);

        await expect(handleGetReferralProgramDetailsIfAllowed().queryFn()).rejects.toBe(
            tokenNotAccepted
        );
    });

    it('is refreshed by an invalidation of the plain list', async () => {
        axiosMock.mockResolvedValue({ data: [] });
        const client = new QueryClient();
        const { queryKey } = handleGetReferralProgramDetailsIfAllowed();
        await client.fetchQuery(handleGetReferralProgramDetailsIfAllowed());
        expect(client.getQueryState(queryKey)?.isInvalidated).toBe(false);

        await client.invalidateQueries({ queryKey: handleGetReferralProgramDetails().queryKey });

        expect(client.getQueryState(queryKey)?.isInvalidated).toBe(true);
    });

    it('leaves the plain list as it is: a 403 there is a failure', async () => {
        const refused = refusal();
        axiosMock.mockRejectedValue(refused);

        await expect(handleGetReferralProgramDetails().queryFn()).rejects.toBe(refused);
    });
});

describe('the referral options an invite carries', () => {
    const friends = referral('r-1', 'Friends');
    const family = referral('r-2', 'Family');

    const inviteWith = (paymentOptions: unknown[]) =>
        ({
            package_session_to_payment_options: paymentOptions.map((payment_option, index) => ({
                id: `link-${index}`,
                package_session_id: `batch-${index}`,
                payment_option,
            })),
        }) as unknown as IndividualInviteLinkDetails;

    const oneTime = {
        id: 'pay-1',
        name: 'One payment',
        type: 'ONE_TIME',
        payment_option_metadata_json: '{}',
        payment_plans: [{ id: 'plan-1', referral_option: friends }],
    };

    const subscription = {
        id: 'pay-2',
        name: 'Monthly or yearly',
        type: 'SUBSCRIPTION',
        payment_option_metadata_json: JSON.stringify({
            subscriptionData: {
                customIntervals: [
                    { title: 'Monthly', referral_option: friends },
                    { title: 'Yearly', referral_option: family },
                    { title: 'Two years', referral_option: null },
                ],
            },
        }),
        payment_plans: [{ id: 'plan-2', referral_option: friends }],
    };

    it('is none without an invite, without plans and without readable plan details', () => {
        expect(referralOptionsOfInvite(null)).toEqual([]);
        expect(referralOptionsOfInvite(undefined)).toEqual([]);
        expect(referralOptionsOfInvite(inviteWith([]))).toEqual([]);
        expect(
            referralOptionsOfInvite(
                inviteWith([
                    {
                        id: 'pay-3',
                        payment_option_metadata_json: 'not json',
                        payment_plans: [{ id: 'plan-3', referral_option: null }],
                    },
                ])
            )
        ).toEqual([]);
    });

    it('holds the option of each plan and of each interval, each one once', () => {
        expect(referralOptionsOfInvite(inviteWith([oneTime, subscription]))).toEqual([
            friends,
            family,
        ]);
    });

    it('lets a save keep the referral option of a plan when the list is refused', () => {
        const fromInvite = referralOptionsOfInvite(inviteWith([oneTime]));
        const plans = [{ ...oneTime, payment_plans: [{ id: 'plan-1' }] }];
        const choices = { 'pay-1': 'r-1' };

        const kept = getMatchingPaymentAndReferralPlanForAPIs(
            plans as unknown as PaymentOption[],
            'pay-1',
            fromInvite,
            choices
        );
        expect(kept.payment_plans?.[0]).toMatchObject({ id: 'plan-1', referral_option: friends });

        // With the empty list alone the same save would take the option off the plan.
        const lost = getMatchingPaymentAndReferralPlanForAPIs(
            plans as unknown as PaymentOption[],
            'pay-1',
            [],
            choices
        );
        expect(lost.payment_plans?.[0]).toMatchObject({ id: 'plan-1', referral_option: null });
    });

    it('lets a save keep the referral option of each interval of a subscription', () => {
        const fromInvite = referralOptionsOfInvite(inviteWith([subscription]));
        const plans = [
            {
                ...subscription,
                payment_option_metadata_json: JSON.stringify({
                    subscriptionData: {
                        customIntervals: [
                            { title: 'Monthly' },
                            { title: 'Yearly' },
                            { title: 'Two years' },
                        ],
                    },
                }),
            },
        ];

        const kept = getMatchingPaymentAndReferralPlanForAPIs(
            plans as unknown as PaymentOption[],
            'pay-2',
            fromInvite,
            { 'pay-2_option_0': 'r-1', 'pay-2_option_1': 'r-2' }
        );

        const intervals = JSON.parse(kept.payment_option_metadata_json ?? '{}').subscriptionData
            .customIntervals;
        expect(
            intervals.map((interval: { referral_option: unknown }) => interval.referral_option)
        ).toEqual([friends, family, null]);
    });
});
