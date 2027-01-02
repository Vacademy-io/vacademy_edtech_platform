/**
 * The fee plans that may be chosen when a member is added to one batch of a centre
 * (sub-organization). Only used when the institute has turned on
 * CENTRE_SETTING.centreFeePlanEnrolment (see `centre-settings.ts`); with it off the add-member
 * form does not call this and behaves as it always has.
 *
 * Backend: admin_core_service `features/centre/service/CentreFeePlanEnrolment`.
 */
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { SUB_ORG_FEE_PLAN_OPTIONS } from '@/constants/urls';

export const CENTRE_FEE_PLAN_OPTIONS_QUERY_KEY = 'centre-fee-plan-options';

/** The select value meaning "no fee plan": nothing about a plan is sent. */
export const NO_FEE_PLAN = 'FREE';

export interface CentreFeePlanOption {
    payment_option_id: string;
    name: string | null;
    type: string | null;
    is_fee_schedule: boolean;
    /** The fee schedule behind the option; null for any other kind of plan. */
    complex_payment_option_id?: string | null;
    amount: number | null;
    currency: string | null;
    enroll_invite_id: string | null;
    offered_by: 'INSTITUTE' | 'CENTRE';
}

export interface CentreFeePlanOptions {
    enabled: boolean;
    options: CentreFeePlanOption[];
}

export const fetchCentreFeePlanOptions = async (
    instituteId: string,
    subOrgId: string,
    packageSessionId: string
): Promise<CentreFeePlanOptions> => {
    const res = await authenticatedAxiosInstance.get(SUB_ORG_FEE_PLAN_OPTIONS, {
        params: { instituteId, subOrgId, packageSessionId },
    });
    const data = res.data as Partial<CentreFeePlanOptions> | null | undefined;
    return {
        enabled: data?.enabled === true,
        options: data?.enabled === true && Array.isArray(data.options) ? data.options : [],
    };
};

/**
 * The id the form holds and sends for an option. A fee schedule goes by its schedule id, the
 * id the form has always used for one (its installment editor reads the schedule by it, and
 * the server takes either id).
 */
export const feePlanOptionValue = (option: CentreFeePlanOption): string =>
    option.is_fee_schedule && option.complex_payment_option_id
        ? option.complex_payment_option_id
        : option.payment_option_id;

export interface FeePlanChoice {
    /** What the plan select shows and what is sent; {@link NO_FEE_PLAN} sends no plan. */
    value: string;
    /** The plan cannot be chosen: the member is not being added to exactly one batch. */
    blocked: boolean;
    /** The chosen plan is a fee schedule, so its installments can be edited. */
    isFeeSchedule: boolean;
}

/**
 * What the form's plan selection comes to.
 *
 * With the setting off this is the selection itself, untouched. With it on, a plan stands only
 * when the member is added to exactly one batch and the plan is one offered for that batch;
 * anything else falls back to no plan.
 */
export function resolveFeePlanChoice(input: {
    enabled: boolean;
    batchCount: number;
    selected: string;
    options: CentreFeePlanOption[];
}): FeePlanChoice {
    const { enabled, batchCount, selected, options } = input;
    if (!enabled) {
        return { value: selected, blocked: false, isFeeSchedule: selected !== NO_FEE_PLAN };
    }
    if (batchCount !== 1) {
        return { value: NO_FEE_PLAN, blocked: true, isFeeSchedule: false };
    }
    const match =
        selected === NO_FEE_PLAN
            ? undefined
            : options.find((option) => feePlanOptionValue(option) === selected);
    return match
        ? { value: selected, blocked: false, isFeeSchedule: match.is_fee_schedule === true }
        : { value: NO_FEE_PLAN, blocked: false, isFeeSchedule: false };
}
