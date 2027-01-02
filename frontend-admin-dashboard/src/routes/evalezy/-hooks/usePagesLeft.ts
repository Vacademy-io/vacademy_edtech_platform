import { useAiCreditsQuery } from '@/services/ai-credits/get-ai-credits';
import { isPlanInEffect, useAiPlanQuery } from '@/components/common/ai-credits/aiPlan';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';

export interface PagesLeft {
    /** Pages left in the plan's yearly pool (0 without a plan). */
    plan: number;
    /** Pages bought on top, or a trial's free pages: these do not expire. */
    extra: number;
    total: number;
    /** Running low on everything: nothing left in a plan and a low balance. */
    isLow: boolean;
    planEndsAt: string | null;
}

/**
 * Pages this workspace can still check: its plan's pool first, then the pages it bought on
 * top (the credit balance). The plan part is only sent to admins; everyone else sees the
 * balance, as before.
 */
export const usePagesLeft = () => {
    const instituteId = getCurrentInstituteId();
    const credits = useAiCreditsQuery(true);
    const plan = useAiPlanQuery(instituteId);
    const tenantPlan = plan.data;
    // Only a plan in effect whose period is paid gives its pages.
    const live = isPlanInEffect(tenantPlan) && !tenantPlan.plan.benefits_paused ? tenantPlan : null;
    const planPages = live ? Math.max(0, Number(live.allowance?.remaining) || 0) : 0;
    const extra = Math.max(0, Number(credits.data?.current_balance) || 0);
    const data: PagesLeft | undefined = credits.data
        ? {
              plan: planPages,
              extra,
              total: planPages + extra,
              isLow: !!credits.data.is_low_balance && planPages <= 0,
              planEndsAt: live ? live.plan.period_end : null,
          }
        : undefined;
    return { data, credits, isLoading: credits.isLoading };
};
