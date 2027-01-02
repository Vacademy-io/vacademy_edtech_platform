import { useTranslation } from 'react-i18next';
import { useCrmDashboardBlocks } from '@/routes/dashboard/-services/use-crm-blocks';
import type { CrmCounsellorRow } from '@/routes/dashboard/-services/crm-dashboard';
import { BarRow } from '@/components/design-system/bar-row';
import { SectionCard } from '@/components/design-system/section-card';

/**
 * Follow-ups: who holds the overdue work, under the existing tiles. Only for admins and hierarchy-scoped counsellors — other roles are
 * limited to their own follow-ups on this page, and a team breakdown would show more.
 * Takes the list's lead status filter (the route's status + hide-LOST setting), and the
 * list's duplicate default (AUTO: hidden when Lead Settings keeps duplicates on the
 * Duplicate Leads tab only), so each counsellor's number equals the list filtered to them.
 */
export function FollowUpsEnhancedHeader({
    allowed,
    leadStatusId,
    leadStatusExcludeId,
}: {
    allowed: boolean;
    leadStatusId?: string;
    leadStatusExcludeId?: string;
}) {
    const enabled = allowed;
    const { t } = useTranslation('crmPages');
    const { pick } = useCrmDashboardBlocks(['counsellors'], {
        enabled,
        leadStatusId,
        leadStatusExcludeId,
        duplicateFilter: 'AUTO',
    });
    if (!enabled) return null;
    const rows = (pick<{ rows: CrmCounsellorRow[] }>('counsellors')?.rows ?? [])
        .filter((r) => r.overdue > 0)
        .sort((a, b) => b.overdue - a.overdue);
    if (rows.length < 2) return null;

    const max = Math.max(1, ...rows.map((r) => r.overdue));
    return (
        <SectionCard
            title={t('followUps.byCounsellor.title')}
            description={t('followUps.byCounsellor.subtitle')}
        >
            {/* Every counsellor, not a top N: the rows must add up to the Overdue number. */}
            <div className="grid gap-x-10 md:grid-cols-2">
                {rows.map((r) => (
                    <BarRow
                        key={r.owner_id}
                        label={r.name || '—'}
                        value={r.overdue}
                        max={max}
                        tone="danger"
                    />
                ))}
            </div>
        </SectionCard>
    );
}
