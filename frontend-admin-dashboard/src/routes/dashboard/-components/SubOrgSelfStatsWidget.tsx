import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { CardLink } from '@/components/design-system/card-link';
import { SectionCard } from '@/components/design-system/section-card';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { getSubOrgFinanceDetail } from '@/routes/manage-custom-teams/-services/custom-team-services';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { getValidSelectedSubOrgId, getFacultyAccessData } from '@/lib/auth/facultyAccessUtils';
import { fetchCollectionSummary } from '../-services/collection-summary-service';
import { isRealCurrency } from '@/utils/payment-currency';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { resolveInstituteCurrency } from '@/utils/institute-currency';

/**
 * `code` empty (or unrecognised) renders a bare number — the collection API is the only source
 * here that knows a currency, and guessing ₹ mislabels a sub-org that collects in USD/GBP.
 * Locale stays en-IN so compact notation reads as L/Cr.
 */
const money = (n: number, code?: string | null): string => {
    const notation = n >= 100000 ? 'compact' : 'standard';
    const currency = code?.trim().toUpperCase() || '';
    if (isRealCurrency(currency)) {
        try {
            return new Intl.NumberFormat('en-IN', {
                style: 'currency',
                currency,
                maximumFractionDigits: 0,
                notation,
            }).format(n);
        } catch {
            /* fall through to the plain-number form below */
        }
    }
    return new Intl.NumberFormat('en-IN', { maximumFractionDigits: 0, notation }).format(n);
};

// Outstanding fees come from the sub-org finance API, which carries no currency at all, so they
// follow the institute's resolved currency (see `resolveInstituteCurrency`). Collected has a real
// per-payment currency from the collection summary and uses that instead.

const nfmt = (n: number) => n.toLocaleString('en-IN');

/**
 * Self-scoped stats for a SUB-ORG ADMIN's dashboard: their own sub-org's
 * learners, seats used/total, courses and outstanding fees — as the same strip of
 * numbers the dashboard KpiBand uses. Distinct from SubOrgOverviewWidget
 * (which is the PARENT admin's whole-network view); this one only ever renders
 * for a sub-org admin, scoped to the sub-org they're currently in.
 *
 * The caller MUST already be a sub-org admin (the dashboard gates this on
 * isCallerSubOrgAdmin()); the sub-org id is resolved from their validated
 * faculty-access data — never from a URL/param — so they can only ever see
 * their own org. Numbers come from getSubOrgFinanceDetail (one call yields
 * seats + learner count + outstanding); course count from scoped invites.
 * The title row links to the sub-org portal. Renders nothing if no sub-org resolves.
 */
export default function SubOrgSelfStatsWidget() {
    const { t } = useTranslation('dashboardSubOrgSelfStatsWidget');
    const instituteId = getCurrentInstituteId();
    // Prefer the validated selected sub-org, else fall back to the caller's first
    // faculty-access sub-org — the selected id is cleared on login, so a freshly
    // logged-in sub-org admin often has it null, which used to hide this whole
    // widget (no learner/seat/revenue KPIs shown at all).
    const subOrgId =
        getValidSelectedSubOrgId() ?? getFacultyAccessData()?.subOrgs?.[0]?.subOrgId ?? null;

    const { data: finance, isLoading: financeLoading, isError } = useQuery({
        queryKey: ['sub-org-self-finance', subOrgId, instituteId],
        queryFn: () => getSubOrgFinanceDetail(subOrgId || '', instituteId || undefined),
        enabled: !!subOrgId,
        staleTime: 60_000,
        retry: false,
    });

    const instituteDetails = useInstituteDetailsStore((state) => state.instituteDetails);
    const instituteCurrency = resolveInstituteCurrency(instituteDetails);

    // All-time collected fees for this sub-org (needs the collection-summary
    // backend deployed; shows 0 until then).
    const { data: collection } = useQuery({
        queryKey: ['sub-org-self-collection', subOrgId, instituteId],
        queryFn: () =>
            fetchCollectionSummary({ institute_id: instituteId || '', sub_org_id: subOrgId || '' }),
        enabled: !!subOrgId && !!instituteId,
        staleTime: 60_000,
        retry: false,
    });

    // No resolvable sub-org, or the finance call failed → render nothing rather
    // than a broken/zero card.
    if (!subOrgId || isError) return null;

    const seat = finance?.seat_usage;
    const used = seat?.used ?? 0;
    const total = seat?.total ?? null;
    const remaining = seat?.remaining ?? null;
    const learners = finance?.totals?.learner_count ?? 0;
    const outstanding = finance?.totals?.total_outstanding ?? 0;
    const collected = collection?.total_amount ?? 0;
    const heading = finance?.sub_org_name?.trim() || t('defaultOrgName');

    return (
        <SectionCard
            flush
            title={`${t('welcomeBack')}, ${heading}`}
            actions={<CardLink href="/manage-suborg-teams">{t('manage')}</CardLink>}
        >
            <StatStrip>
                <Stat
                    label={t('stats.learners.label')}
                    value={nfmt(learners)}
                    hint={t('stats.learners.subtitle')}
                    loading={financeLoading}
                />
                <Stat
                    label={t('stats.seats.label')}
                    value={total != null ? `${nfmt(used)}/${nfmt(total)}` : nfmt(used)}
                    hint={
                        total != null
                            ? t('stats.seats.seatsLeft', {
                                  count: Math.max(remaining ?? total - used, 0),
                              })
                            : t('stats.seats.noCap')
                    }
                    loading={financeLoading}
                />
                <Stat
                    label={t('stats.collected.label')}
                    value={money(collected, collection?.currency)}
                    hint={t('stats.collected.subtitle')}
                    loading={financeLoading}
                />
                <Stat
                    label={t('stats.outstanding.label')}
                    value={money(outstanding, instituteCurrency)}
                    hint={t('stats.outstanding.subtitle')}
                    loading={financeLoading}
                />
            </StatStrip>
        </SectionCard>
    );
}
