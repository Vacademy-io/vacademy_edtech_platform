import { useMemo } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { Skeleton } from '@/components/ui/skeleton';
import {
    getSubOrgsWithDetails,
    type SubOrgListItem,
} from '@/routes/manage-custom-teams/-services/custom-team-services';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { getTerminologyPlural } from '@/components/common/layout-container/sidebar/utils';
import { OtherTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { BarRow } from '@/components/design-system/bar-row';
import { CardLink } from '@/components/design-system/card-link';
import { SectionCard } from '@/components/design-system/section-card';
import { StatusPill, type StatusTone } from '@/components/design-system/status-chips';

const nfmt = (n: number) => n.toLocaleString('en-IN');

const buildPlanChip =
    (t: TFunction) =>
    (raw: string | null | undefined): { label: string; tone: StatusTone } => {
        const k = (raw ?? '').toUpperCase().trim();
        if (k === 'ACTIVE') return { label: t('planStatus.active'), tone: 'success' };
        if (k === 'PENDING') return { label: t('planStatus.pending'), tone: 'warning' };
        if (k === 'EXPIRED') return { label: t('planStatus.expired'), tone: 'danger' };
        if (!k) return { label: t('planStatus.none'), tone: 'neutral' };
        return { label: k.charAt(0) + k.slice(1).toLowerCase(), tone: 'neutral' };
    };

/**
 * PARENT-admin ranked list of the largest VLEs by seats used. Shares the
 * getSubOrgsWithDetails cache with the other VLE widgets. Hides when there are
 * no VLEs (or none with any seat usage yet).
 */
export default function TopVlesWidget() {
    const { t } = useTranslation('dashboardTopVlesWidget');
    const instituteId = getCurrentInstituteId();

    const { data, isLoading, isError } = useQuery({
        queryKey: ['sub-orgs-with-details', instituteId],
        queryFn: () => getSubOrgsWithDetails(instituteId || undefined),
        enabled: !!instituteId,
        staleTime: 5 * 60_000,
        retry: false,
    });
    const items = useMemo<SubOrgListItem[]>(() => data?.content ?? [], [data]);

    const top = useMemo(() => {
        const ranked = items
            .map((it) => ({
                id: it.suborg_id ?? it.name ?? '',
                name: (it.name ?? '').trim() || t('unnamedName'),
                used: it.used_seats ?? 0,
                total: it.total_seats ?? 0,
                plan: it.plan_status,
            }))
            .sort((a, b) => b.used - a.used || b.total - a.total)
            .slice(0, 6);
        const maxUsed = Math.max(1, ...ranked.map((r) => r.used));
        return { ranked, maxUsed };
    }, [items, t]);

    const plural = getTerminologyPlural(OtherTerms.SubOrg, SystemTerms.SubOrg);
    const planChip = useMemo(() => buildPlanChip(t), [t]);

    if (isError || (!isLoading && items.length === 0)) return null;

    return (
        <SectionCard
            title={t('heading', { plural })}
            description={t('subtitle')}
            actions={<CardLink href="/manage-custom-teams">{t('viewAll')}</CardLink>}
        >
            {isLoading ? (
                <div className="flex flex-col gap-2">
                    {Array.from({ length: 4 }, (_, i) => (
                        <Skeleton key={i} className="h-9 w-full rounded-md" />
                    ))}
                </div>
            ) : (
                <div className="-my-1.5">
                    {top.ranked.map((r, idx) => {
                        const chip = planChip(r.plan);
                        return (
                            <BarRow
                                key={r.id || idx}
                                stacked
                                label={
                                    <span className="flex items-center gap-2">
                                        <span className="truncate" title={r.name}>
                                            {r.name}
                                        </span>
                                        <StatusPill tone={chip.tone} className="shrink-0">
                                            {chip.label}
                                        </StatusPill>
                                    </span>
                                }
                                value={r.used}
                                max={top.maxUsed}
                                display={
                                    r.total > 0 ? `${nfmt(r.used)} / ${nfmt(r.total)}` : nfmt(r.used)
                                }
                            />
                        );
                    })}
                </div>
            )}
        </SectionCard>
    );
}
