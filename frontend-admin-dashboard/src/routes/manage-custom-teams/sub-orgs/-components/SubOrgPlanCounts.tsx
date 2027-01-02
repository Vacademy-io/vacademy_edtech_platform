import { useTranslation } from 'react-i18next';
import {
    Stat,
    StatStrip,
    StatStripSkeleton,
    statColumns,
    type StatTone,
} from '@/components/design-system/stat-strip';
import type { SubOrgListItem } from '../../-services/custom-team-services';
import { humanizeStatus, subOrgDisplayStatus } from '../../-utils/status-display';

const TONE: Record<string, StatTone> = {
    PENDING_PAYMENT: 'warning',
    AWAITING_ADMIN: 'warning',
    EXPIRED: 'danger',
};

/**
 * The numbers of Manage Sub-Orgs, counted from the list the table already loaded: how many are
 * in each state, their learners and their seats. A state sets the table's Status filter; the
 * first cell clears it. They cover the whole list, whatever the filters below.
 */
export function SubOrgPlanCounts({
    rows,
    loading,
    noPlanKey,
    selected,
    onSelect,
}: {
    rows: SubOrgListItem[];
    loading?: boolean;
    /** The list's facet key for rows with no plan yet. */
    noPlanKey: string;
    selected: string[];
    onSelect: (statuses: string[]) => void;
}) {
    const { t } = useTranslation('crmPages');
    const { t: tList } = useTranslation('manageCustomTeamsSubOrgList');
    const { t: tCards } = useTranslation('manageCustomTeamsSubOrgSummaryCards');
    if (loading) return <StatStripSkeleton compact />;
    if (!rows.length) return null;
    const counts = new Map<string, number>();
    let learners = 0;
    let usedSeats = 0;
    let totalSeats = 0;
    rows.forEach((o) => {
        const k = subOrgDisplayStatus(o) || noPlanKey;
        counts.set(k, (counts.get(k) ?? 0) + 1);
        learners += o.learner_count ?? o.used_seats ?? 0;
        usedSeats += o.used_seats ?? 0;
        totalSeats += o.total_seats ?? 0;
    });
    const only = selected.length === 1 ? selected[0] : null;
    const states = [...counts.entries()].sort((a, b) => b[1] - a[1]);
    return (
        <StatStrip columns={statColumns(states.length + 3)} compact>
            <Stat
                label={tList('planCounts.all')}
                value={rows.length}
                active={selected.length === 0}
                onClick={() => onSelect([])}
            />
            {states.map(([k, n]) => (
                <Stat
                    key={k}
                    label={
                        k === noPlanKey
                            ? tList('filters.noPlanOption')
                            : t(`institute.subOrgs.status.${k}`, {
                                  defaultValue: humanizeStatus(k),
                              })
                    }
                    value={n}
                    tone={TONE[k]}
                    active={only === k}
                    onClick={() => onSelect(only === k ? [] : [k])}
                />
            ))}
            <Stat label={tCards('cards.totalLearners')} value={learners} />
            <Stat label={tCards('cards.totalSeats')} value={`${usedSeats}/${totalSeats}`} />
        </StatStrip>
    );
}
