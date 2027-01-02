import { useTranslation } from 'react-i18next';
import { Stat, statColumns, StatStrip } from '@/components/design-system/stat-strip';
import { cn } from '@/lib/utils';
import {
    buildAdminKpis,
    buildTeacherKpis,
    type DashboardKpi,
    type InstituteCounts,
    type KpiBreakdownTone,
} from '../-services/dashboard-kpis-service';
import { toSourceState } from '../-services/dashboard-sources';
import {
    useDashboardSessionsForRole,
    useInstituteDashboardCounts,
    useInstituteFeeCollection,
    useTeamMemberCount,
} from '../-hooks/useDashboardSources';
import SourceErrorNotice from './SourceErrorNotice';
import { localDayKey, ownClassesToday } from '../-utils/own-classes';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { formatInstituteMoney, resolveInstituteCurrency } from '@/utils/institute-currency';
import { useEntitlement } from '@/lib/capabilities/use-entitlement';
import { isKpiEntitled } from '../-config/dashboard-entitlements';

interface KpiBandProps {
    instituteId: string;
    roles: string[];
}

// The breakdown sits under the headline value: words, coloured only where a count is bad news.
const BREAKDOWN_TONE: Record<KpiBreakdownTone, string> = {
    neutral: '',
    success: '',
    warning: 'text-warning-700',
    danger: 'text-danger-600',
};

/**
 * `currency` is the institute's resolved code, '' when it cannot be determined. Outstanding fees
 * come from the fee ledger, which stores no currency, so this used to be hardcoded to INR — a UAE
 * institute's dues card read "₹0". An unresolvable institute now shows a bare number instead of a
 * wrong symbol. Locale stays en-IN so compact notation reads as L/Cr.
 */
const formatValue = (k: DashboardKpi, currency: string): string => {
    if (k.format === 'currency') {
        return formatInstituteMoney(k.value, currency);
    }
    if (k.format === 'percent') {
        return `${k.value}%`;
    }
    if (k.value >= 1000) {
        try {
            return new Intl.NumberFormat('en-IN', {
                notation: 'compact',
                maximumFractionDigits: 1,
            }).format(k.value);
        } catch {
            return k.value.toLocaleString('en-IN');
        }
    }
    return k.value.toLocaleString('en-IN');
};

export default function KpiBand({ instituteId, roles }: KpiBandProps) {
    const { t } = useTranslation('dashboardKpisService');
    const { t: dashboardT } = useTranslation('dashboardIndex');
    const instituteDetails = useInstituteDetailsStore((state) => state.instituteDetails);
    const currency = resolveInstituteCurrency(instituteDetails);

    // `roles` are the CURRENT institute's roles. Admins get the full band; teachers get
    // today's classes only; any other role gets no band.
    const isAdmin = roles.includes('ADMIN');
    const isTeacher = !isAdmin && roles.includes('TEACHER');

    // Shared hooks: the page header, Finance snapshot, Pending Actions and Live Classes read
    // the same queries, so each request goes out once per dashboard load.
    const countsQuery = useInstituteDashboardCounts(instituteId, isAdmin);
    const teamQuery = useTeamMemberCount(instituteId, isAdmin);
    // Plan (MANAGED only): a card outside it is dropped and its source not fetched.
    // In LEGACY every card is entitled, so these flags are exactly the role checks.
    const entitlement = useEntitlement();
    const feesInPlan = isKpiEntitled('outstandingFees', entitlement);
    const sessionsInPlan = isKpiEntitled('classesToday', entitlement);
    const feeQuery = useInstituteFeeCollection(instituteId, isAdmin && feesInPlan);
    const roleSessions = useDashboardSessionsForRole(
        instituteId,
        isTeacher,
        (isAdmin || isTeacher) && sessionsInPlan
    );
    const sessionsQuery = roleSessions.query;

    const refetchByKpi: Record<string, () => void> = {
        activeLearners: () => void countsQuery.refetch(),
        totalCourses: () => void countsQuery.refetch(),
        teamMembers: () => void teamQuery.refetch(),
        outstandingFees: () => void feeQuery.refetch(),
        overdueFees: () => void feeQuery.refetch(),
        classesToday: () => void sessionsQuery.refetch(),
    };

    const sessions = {
        ...toSourceState(sessionsQuery),
        data: roleSessions.data,
        ...(roleSessions.ownLoading ? { isLoading: true } : {}),
    };
    const allItems: DashboardKpi[] = isAdmin
        ? buildAdminKpis(
              {
                  counts: toSourceState<InstituteCounts>(countsQuery),
                  teamCount: toSourceState(teamQuery),
                  feeCollection: toSourceState(feeQuery),
                  sessions,
              },
              t
          )
        : isTeacher
          ? buildTeacherKpis(
                sessions,
                t,
                ownClassesToday(roleSessions.own, localDayKey(new Date()))
            )
          : [];
    const items = allItems.filter((k) => isKpiEntitled(k.id, entitlement));

    if (items.length === 0) return null;

    return (
        <section aria-label={dashboardT('overview.title')}>
            <h2 className="mb-3 text-title text-neutral-900">{dashboardT('overview.title')}</h2>
            <StatStrip columns={statColumns(items.length)}>
                {items.map((k) =>
                    k.status === 'error' ? (
                        // Not a link and no value: a failed source must not read as a real 0.
                        <Stat key={k.id} label={k.label} value="—">
                            <SourceErrorNotice
                                className="mt-1"
                                onRetry={refetchByKpi[k.id] ?? (() => undefined)}
                            />
                        </Stat>
                    ) : (
                        <Stat
                            key={k.id}
                            label={k.label}
                            value={formatValue(k, currency)}
                            hint={k.subtitle}
                            tone={k.id === 'overdueFees' && k.value > 0 ? 'danger' : 'neutral'}
                            loading={k.status === 'loading'}
                            href={k.status === 'ready' ? k.deepLink : undefined}
                        >
                            {k.status === 'ready' && !!k.breakdown?.length && (
                                <span className="mt-1 flex flex-wrap gap-x-3 text-caption text-neutral-600">
                                    {k.breakdown.map((b) => (
                                        <span
                                            key={b.label}
                                            className={cn(b.value > 0 && BREAKDOWN_TONE[b.tone])}
                                        >
                                            {b.value.toLocaleString('en-IN')}{' '}
                                            {b.label.toLowerCase()}
                                        </span>
                                    ))}
                                </span>
                            )}
                        </Stat>
                    )
                )}
            </StatStrip>
        </section>
    );
}
