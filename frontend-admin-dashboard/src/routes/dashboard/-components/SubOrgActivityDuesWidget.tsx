import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { Skeleton } from '@/components/ui/skeleton';
import { getSubOrgFinanceDetail } from '@/routes/manage-custom-teams/-services/custom-team-services';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { getValidSelectedSubOrgId, getFacultyAccessData } from '@/lib/auth/facultyAccessUtils';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { formatInstituteMoney, resolveInstituteCurrency } from '@/utils/institute-currency';
import { Meter } from '@/components/design-system/meter';
import { SectionCard } from '@/components/design-system/section-card';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { formatDate } from '@/lib/formatters';

// The sub-org's plan/dues amounts carry no currency of their own, so they follow the institute's
// resolved currency and render unsymbolled when it cannot be determined (never a guessed ₹).

const toTime = (v: string | number | null | undefined): number | null => {
    if (v == null) return null;
    if (typeof v === 'number') return v < 1e12 ? v * 1000 : v;
    const t = Date.parse(v);
    return Number.isNaN(t) ? null : t;
};
const shortDate = (v: string | number | null | undefined): string => {
    const time = toTime(v);
    return time == null ? '—' : formatDate(time, { year: undefined });
};

/**
 * SUB-ORG admin widget: the org's own subscription plan & dues (from
 * finance-detail.admin_payment). Renders ONLY when the sub-org actually has a
 * plan — no empty "No active plan" card cluttering the dashboard.
 */
export default function SubOrgActivityDuesWidget() {
    const { t } = useTranslation('dashboardSubOrgActivityDuesWidget');
    const instituteId = getCurrentInstituteId();
    const subOrgId =
        getValidSelectedSubOrgId() ?? getFacultyAccessData()?.subOrgs?.[0]?.subOrgId ?? null;

    const { data: finance, isLoading, isError } = useQuery({
        queryKey: ['sub-org-self-finance', subOrgId, instituteId],
        queryFn: () => getSubOrgFinanceDetail(subOrgId || '', instituteId || undefined),
        enabled: !!subOrgId,
        staleTime: 60_000,
        retry: false,
    });
    const instituteDetails = useInstituteDetailsStore((state) => state.instituteDetails);
    const currency = resolveInstituteCurrency(instituteDetails);
    const money = (n: number) => formatInstituteMoney(n, currency);

    if (!subOrgId || isError) return null;

    const ap = finance?.admin_payment;
    const planTotal = ap?.total_amount ?? 0;
    // Self-hide when there's no plan (once loaded) so the dashboard stays clean.
    if (!isLoading && (!ap || planTotal <= 0)) return null;

    const planPaid = ap?.paid_amount ?? 0;
    const outstanding = ap?.outstanding_amount ?? Math.max(planTotal - planPaid, 0);
    const planPct = planTotal > 0 ? Math.round((planPaid / planTotal) * 100) : 0;
    const pendingInstallments = ap?.pending_installments_count ?? 0;
    const nextDue = ap?.next_due;

    return (
        <SectionCard title={t('heading')} flush={!isLoading}>
            {isLoading ? (
                <Skeleton className="h-24 w-full rounded-md" />
            ) : (
                <StatStrip columns={4} compact>
                    <Stat
                        label={t('planPayment.label')}
                        value={money(planPaid)}
                        hint={`${t('planPayment.of', { amount: money(planTotal) })} · ${t('planPayment.percentPaid', { percent: planPct })}`}
                    >
                        <Meter value={planPct} className="mt-2" />
                    </Stat>
                    <Stat
                        label={t('dues.outstanding')}
                        value={money(outstanding)}
                        tone={outstanding > 0 ? 'warning' : 'neutral'}
                    />
                    <Stat label={t('dues.pendingInstallments')} value={pendingInstallments} />
                    <Stat
                        label={t('dues.nextDue')}
                        value={nextDue?.due_date ? shortDate(nextDue.due_date) : '—'}
                    />
                </StatStrip>
            )}
        </SectionCard>
    );
}
