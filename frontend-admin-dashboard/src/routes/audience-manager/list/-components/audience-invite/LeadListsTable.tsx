import { useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { CaretDown, CaretUp } from '@phosphor-icons/react';
import {
    Table,
    TableBody,
    TableCell,
    TableHead,
    TableHeader,
    TableRow,
} from '@/components/ui/table';
import { useCrmDashboardBlocks } from '@/routes/dashboard/-services/use-crm-blocks';
import type { CrmListStatsRow } from '@/routes/dashboard/-services/crm-dashboard';
import type { ListScope } from '@/components/shared/intakes/list-scope';
import { StatusPill, type StatusTone } from '@/components/design-system/status-chips';
import { formatCount } from '@/lib/formatters';
import { cn } from '@/lib/utils';
import type { CampaignItem } from '../../-services/get-campaigns-list';
import { LEAD_LIST_BLOCKS } from '../lead-list-blocks';
import { AudienceCampaignCardMenuOptions } from './audience-campaign-card-menu-options';
import { ListCourses, sessionText } from './ListScope';

type NumberKey = 'leads' | 'new_today' | 'unassigned' | 'overdue' | 'converted';
type SortKey = 'name' | NumberKey;

export const idOf = (c: CampaignItem) => c.id || c.campaign_id || c.audience_id || '';

/** Sorts the whole filtered set, so the order holds across pages. Lists with no numbers go last. */
export function sortLeadLists(
    lists: CampaignItem[],
    stats: Map<string, CrmListStatsRow>,
    sort: { key: SortKey; desc: boolean } | null
): CampaignItem[] {
    if (!sort) return lists;
    const dir = sort.desc ? -1 : 1;
    return [...lists].sort((a, b) => {
        if (sort.key === 'name') return dir * a.campaign_name.localeCompare(b.campaign_name);
        const key = sort.key;
        const va = stats.get(idOf(a))?.[key];
        const vb = stats.get(idOf(b))?.[key];
        if (va === undefined || vb === undefined) {
            return va === vb ? 0 : va === undefined ? 1 : -1;
        }
        return dir * (va - vb);
    });
}

interface Props {
    /** The whole filtered set; the table sorts it, then shows one page. */
    lists: CampaignItem[];
    page: number;
    pageSize: number;
    scopes: Map<string, ListScope>;
    showScope: boolean;
    pickedCourses: string[];
    sessionLabel: string;
    courseLabel: string;
    typeLabel: (list: CampaignItem) => string;
    statusLabel: (status: string | undefined) => { text: string; tone: StatusTone };
    onOpen: (list: CampaignItem) => void;
    onEdit: (list: CampaignItem) => void;
}

export function LeadListsTable({
    lists,
    page,
    pageSize,
    scopes,
    showScope,
    pickedCourses,
    sessionLabel,
    courseLabel,
    typeLabel,
    statusLabel,
    onOpen,
    onEdit,
}: Props) {
    const { t } = useTranslation('audienceManagerAudienceInvite');
    const { t: tCrm } = useTranslation('crmPages');
    const { pick } = useCrmDashboardBlocks(LEAD_LIST_BLOCKS);
    const [sort, setSort] = useState<{ key: SortKey; desc: boolean } | null>(null);

    const stats = useMemo(() => {
        const rows = pick<{ rows: CrmListStatsRow[] }>('list_stats')?.rows ?? [];
        return new Map(rows.map((r) => [r.audience_id, r]));
    }, [pick]);
    const rows = useMemo(
        () => sortLeadLists(lists, stats, sort).slice(page * pageSize, (page + 1) * pageSize),
        [lists, stats, sort, page, pageSize]
    );

    const toggle = (key: SortKey) =>
        setSort((s) =>
            s?.key !== key ? { key, desc: key !== 'name' } : s.desc === (key !== 'name') ? { key, desc: !s.desc } : null
        );
    const head = (key: SortKey, label: string, right = false) => (
        <TableHead className={cn('whitespace-nowrap', right && 'text-end')}>
            <button
                type="button"
                onClick={() => toggle(key)}
                className={cn(
                    'inline-flex items-center gap-1 font-medium hover:text-neutral-900',
                    sort?.key === key ? 'text-neutral-900' : 'text-neutral-600'
                )}
            >
                {label}
                {sort?.key === key &&
                    (sort.desc ? <CaretDown className="size-3" /> : <CaretUp className="size-3" />)}
            </button>
        </TableHead>
    );
    const n = (v: number | undefined) => (v === undefined ? '—' : formatCount(v));

    return (
        <div className="overflow-x-auto rounded-xl border border-neutral-200">
            <Table>
                <TableHeader>
                    <TableRow>
                        {head('name', t('table.list'))}
                        {showScope && <TableHead className="whitespace-nowrap">{sessionLabel}</TableHead>}
                        {showScope && <TableHead>{courseLabel}</TableHead>}
                        {head('leads', tCrm('leadList.card.leads'), true)}
                        {head('new_today', tCrm('leadList.card.newToday'), true)}
                        {head('unassigned', tCrm('leadList.card.unassigned'), true)}
                        {head('overdue', tCrm('leadList.card.overdue'), true)}
                        {head('converted', tCrm('leadList.card.converted'), true)}
                        <TableHead>{t('table.status')}</TableHead>
                        <TableHead className="w-10" />
                    </TableRow>
                </TableHeader>
                <TableBody>
                    {rows.map((list) => {
                        const id = idOf(list);
                        const row = stats.get(id);
                        const scope = scopes.get(id);
                        const status = statusLabel(list.status);
                        const rate =
                            row && row.leads > 0 ? Math.round((row.converted / row.leads) * 100) : null;
                        return (
                            <TableRow
                                key={id}
                                onClick={() => onOpen(list)}
                                className="cursor-pointer"
                            >
                                <TableCell className="min-w-44 max-w-64">
                                    <button
                                        type="button"
                                        onClick={(e) => {
                                            e.stopPropagation();
                                            onOpen(list);
                                        }}
                                        className="block max-w-full truncate text-start font-medium text-neutral-900 hover:text-primary-500 hover:underline"
                                        title={list.campaign_name}
                                    >
                                        {list.campaign_name}
                                    </button>
                                    {list.campaign_type && (
                                        <span className="text-caption text-neutral-600">
                                            {typeLabel(list)}
                                        </span>
                                    )}
                                </TableCell>
                                {showScope && (
                                    <TableCell className="whitespace-nowrap">
                                        {sessionText(scope) || '—'}
                                    </TableCell>
                                )}
                                {showScope && (
                                    <TableCell className="min-w-56 max-w-80 text-neutral-600">
                                        {scope?.courses.length || scope?.asks ? (
                                            <ListCourses
                                                scope={scope}
                                                max={2}
                                                picked={pickedCourses}
                                            />
                                        ) : (
                                            '—'
                                        )}
                                    </TableCell>
                                )}
                                <TableCell className="text-end font-medium tabular-nums">{n(row?.leads)}</TableCell>
                                <TableCell className="text-end tabular-nums">{n(row?.new_today)}</TableCell>
                                <TableCell
                                    className={cn('text-end tabular-nums', row?.unassigned ? 'text-warning-700' : '')}
                                >
                                    {n(row?.unassigned)}
                                </TableCell>
                                <TableCell
                                    className={cn('text-end tabular-nums', row?.overdue ? 'text-danger-600' : '')}
                                >
                                    {n(row?.overdue)}
                                </TableCell>
                                <TableCell className="whitespace-nowrap text-end tabular-nums">
                                    {n(row?.converted)}
                                    {rate !== null && <span className="ms-1.5 text-caption text-neutral-600">{rate}%</span>}
                                </TableCell>
                                <TableCell>
                                    <StatusPill tone={status.tone} className="whitespace-nowrap">
                                        {status.text}
                                    </StatusPill>
                                </TableCell>
                                <TableCell onClick={(e) => e.stopPropagation()}>
                                    <AudienceCampaignCardMenuOptions campaign={list} onEdit={onEdit} />
                                </TableCell>
                            </TableRow>
                        );
                    })}
                </TableBody>
            </Table>
        </div>
    );
}
