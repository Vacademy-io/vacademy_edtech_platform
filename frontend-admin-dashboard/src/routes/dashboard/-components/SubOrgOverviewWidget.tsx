import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { CardLink } from '@/components/design-system/card-link';
import { SectionCard } from '@/components/design-system/section-card';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { getSubOrgsWithDetails } from '@/routes/manage-custom-teams/-services/custom-team-services';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import {
    getTerminology,
    getTerminologyPlural,
} from '@/components/common/layout-container/sidebar/utils';
import { OtherTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';

/**
 * Sub-organization (VLE) network snapshot for the admin dashboard, as a strip of
 * numbers (Total / Active / Learners / Seats). Every number derives from the SAME enriched list
 * the Manage VLEs screen uses (shared react-query cache key) so the two never
 * disagree, and the title row links to Manage VLEs.
 *
 * Per-role visibility is owned by Display Settings (widget id `subOrgOverview`),
 * so the same widget can be turned on for the parent admin's view AND for a
 * sub-org admin's role from Settings → Display Settings → Dashboard Widgets —
 * nothing is role-hardcoded here. Hides itself for institutes with no sub-orgs
 * so it never renders a wall of zeros.
 */
export default function SubOrgOverviewWidget() {
    const { t } = useTranslation('dashboardSubOrgOverviewWidget');
    const instituteId = getCurrentInstituteId();

    const { data, isLoading, isError } = useQuery({
        // Same key as the Manage VLEs list — one fetch feeds both screens.
        queryKey: ['sub-orgs-with-details', instituteId],
        queryFn: () => getSubOrgsWithDetails(instituteId),
        staleTime: 60_000,
        enabled: !!instituteId,
        retry: false,
    });

    if (isError) return null;

    const rows = data?.content ?? [];
    const total = rows.length;
    // Institutes that don't use sub-orgs shouldn't see an all-zero snapshot.
    if (!isLoading && total === 0) return null;

    const active = rows.filter((r) => (r.plan_status || '').toUpperCase() === 'ACTIVE').length;
    const learners = rows.reduce((sum, r) => sum + (r.used_seats ?? 0), 0);
    const capacity = rows.reduce((sum, r) => sum + (r.total_seats ?? 0), 0);

    const singular = getTerminology(OtherTerms.SubOrg, SystemTerms.SubOrg);
    const plural = getTerminologyPlural(OtherTerms.SubOrg, SystemTerms.SubOrg);
    const nfmt = (n: number) => n.toLocaleString('en-IN');

    return (
        <SectionCard
            flush
            title={t('header.title', { plural })}
            description={t('header.subtitle', { singular })}
            actions={<CardLink href="/manage-custom-teams">{t('manage')}</CardLink>}
        >
            <StatStrip>
                <Stat
                    label={t('stats.total.label', { plural })}
                    value={nfmt(total)}
                    hint={t('stats.total.subtitle', { plural })}
                    loading={isLoading}
                />
                <Stat
                    label={t('stats.active.label')}
                    value={nfmt(active)}
                    hint={t('stats.active.subtitle')}
                    loading={isLoading}
                />
                <Stat
                    label={t('stats.learners.label')}
                    value={nfmt(learners)}
                    hint={t('stats.learners.subtitle', { plural })}
                    loading={isLoading}
                />
                <Stat
                    label={t('stats.seats.label')}
                    value={capacity > 0 ? `${nfmt(learners)}/${nfmt(capacity)}` : '—'}
                    hint={
                        capacity > 0
                            ? t('stats.seats.subtitleOccupied')
                            : t('stats.seats.subtitleNoCap')
                    }
                    loading={isLoading}
                />
            </StatStrip>
        </SectionCard>
    );
}
