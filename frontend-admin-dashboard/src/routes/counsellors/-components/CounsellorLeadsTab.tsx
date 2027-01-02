import { Fragment, useEffect, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useNavigate } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { usePlaceCall } from '@/components/shared/leads';
import {
    ALL_DATE_VALUE,
    ALL_STATUSES_VALUE,
} from '@/routes/audience-manager/recent-leads/-components/recent-leads-search';
import { Phone, ArrowsClockwise, ArrowSquareOut, CaretDown, CaretRight } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyPagination } from '@/components/design-system/pagination';
import { fetchCounsellorLeads, type WorkbenchLead } from '../-services/counsellor-workbench-services';
import { LeadTransferChain } from './LeadTransferChain';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { formatDate } from '@/lib/formatters';

interface Props {
    instituteId: string;
    counsellorUserId: string;
    onReassign: (lead: WorkbenchLead) => void;
}

const PAGE_SIZE = 20;

/** What to search Recent Leads for to find this lead: email, else phone, else name. */
function leadSearchText(l: WorkbenchLead): string {
    return (l.lead_email || l.lead_phone || l.lead_name || '').trim();
}

/**
 * Tab body — list of leads currently assigned to the selected counsellor.
 * Reuses the workbench /me/leads endpoint with a filter on user when viewing
 * someone other than self (admin path). For self, the auth context makes
 * /me/leads return the same data.
 */
export function CounsellorLeadsTab({ instituteId, counsellorUserId, onReassign }: Props) {
    const { t } = useTranslation('counsellorsLeadsTab');
    // Reset to first page whenever the drawer switches to a different
    // counsellor — otherwise opening person B inherits person A's page index.
    const [page, setPage] = useState(0);
    // Expanded-row state keyed by lead_id so multiple rows can be open at
    // once. Resets on counsellor switch so person B doesn't inherit person
    // A's expansions.
    const [expanded, setExpanded] = useState<Set<string>>(() => new Set());
    useEffect(() => {
        setPage(0);
        setExpanded(new Set());
    }, [counsellorUserId]);

    function toggleExpanded(leadId: string) {
        setExpanded((prev) => {
            const next = new Set(prev);
            if (next.has(leadId)) next.delete(leadId);
            else next.add(leadId);
            return next;
        });
    }

    // Per-counsellor endpoint — /me/leads only returns the caller's leads,
    // which makes the CSO / manager drawer look empty for everyone else.
    // Status undefined = show everything currently assigned to them; the
    // count chip on the parent card uses the canonical "open" filter
    // separately, so the two surfaces serve different intents.
    const { data, isLoading, isFetching } = useQuery({
        queryKey: ['workbench-leads', instituteId, counsellorUserId, page],
        enabled: !!instituteId && !!counsellorUserId,
        queryFn: () =>
            fetchCounsellorLeads(instituteId, counsellorUserId, undefined, page, PAGE_SIZE),
        placeholderData: (prev) => prev,
    });

    // Call: same flow as the Follow-ups / Recent Leads call button. The backend finds the
    // person and their phone from the user id, and the lead row the call is filed under.
    const placeCall = usePlaceCall({ invalidateKeys: [['workbench-leads']] });
    const navigate = useNavigate();
    // Open: there is no lead page by id, so open Recent Leads searched to this lead
    // (any date, any status) — one click from its side view.
    function openLead(l: WorkbenchLead) {
        const search = leadSearchText(l);
        if (!search) return;
        void navigate({
            to: '/audience-manager/recent-leads',
            search: { search, range: ALL_DATE_VALUE, status: ALL_STATUSES_VALUE },
        });
    }

    const leads = data?.content ?? [];
    const totalElements = data?.totalElements ?? 0;
    const totalPages = Math.max(1, data?.totalPages ?? 1);

    if (isLoading) {
        return <div className="p-4 text-subtitle text-neutral-500">{t('loading')}</div>;
    }
    if (leads.length === 0 && page === 0) {
        return (
            <div className="p-6 text-center text-subtitle text-neutral-500">
                {t('empty')}
            </div>
        );
    }

    return (
        <div className="space-y-3">
            <div className="overflow-auto rounded-xl border border-neutral-200">
                <Table>
                    <TableHeader className="bg-neutral-50">
                        <TableRow>
                            <TableHead className="w-8" aria-label={t('table.expandRow')} />
                            <TableHead>{t('table.lead')}</TableHead>
                            <TableHead>{t('table.status')}</TableHead>
                            <TableHead>{t('table.score')}</TableHead>
                            <TableHead>{t('table.campaign')}</TableHead>
                            <TableHead>{t('table.assigned')}</TableHead>
                            <TableHead className="text-end">{t('table.actions')}</TableHead>
                        </TableRow>
                    </TableHeader>
                    <TableBody>
                        {leads.map((l) => {
                            const isOpen = expanded.has(l.lead_id);
                            return (
                                <Fragment key={l.lead_id}>
                                    <TableRow>
                                        <TableCell className="align-top">
                                            <button
                                                type="button"
                                                onClick={() => toggleExpanded(l.lead_id)}
                                                className="rounded p-1 text-neutral-500 hover:bg-neutral-100"
                                                aria-expanded={isOpen}
                                                aria-label={isOpen ? t('table.hideTransferHistory') : t('table.showTransferHistory')}
                                                title={t('table.transferHistory')}
                                            >
                                                {isOpen ? <CaretDown size={14} /> : <CaretRight size={14} />}
                                            </button>
                                        </TableCell>
                                        <TableCell>
                                            <div className="text-body font-medium text-neutral-900">
                                                {l.lead_name ?? l.user_id.slice(0, 8)}
                                            </div>
                                            <div className="text-caption text-neutral-500">{l.lead_email}</div>
                                        </TableCell>
                                        <TableCell>
                                            {l.lead_status_label ?? l.conversion_status}
                                        </TableCell>
                                        <TableCell>
                                            <span className="rounded-full bg-neutral-100 px-2 py-0.5 text-caption font-medium text-neutral-700">
                                                {l.best_score ?? 0}
                                            </span>
                                        </TableCell>
                                        <TableCell>{l.campaign_name ?? '—'}</TableCell>
                                        <TableCell className="text-caption text-neutral-600">
                                            {l.assigned_at
                                                ? formatDate(l.assigned_at)
                                                : '—'}
                                        </TableCell>
                                        <TableCell>
                                            <div className="flex justify-end gap-1">
                                                <button
                                                    type="button"
                                                    className="rounded p-1 text-neutral-500 hover:bg-neutral-100 disabled:opacity-50"
                                                    aria-label={t('table.openLead')}
                                                    title={t('table.openLead')}
                                                    disabled={!leadSearchText(l)}
                                                    onClick={() => openLead(l)}
                                                >
                                                    <ArrowSquareOut size={16} />
                                                </button>
                                                <button
                                                    type="button"
                                                    className="rounded p-1 text-success-600 hover:bg-success-50 disabled:opacity-50"
                                                    aria-label={t('table.call')}
                                                    title={t('table.call')}
                                                    disabled={!l.lead_phone || placeCall.isPending}
                                                    onClick={() =>
                                                        placeCall.mutate({
                                                            userId: l.user_id,
                                                            leadName: l.lead_name ?? undefined,
                                                        })
                                                    }
                                                >
                                                    <Phone size={16} />
                                                </button>
                                                <MyButton
                                                    buttonType="secondary"
                                                    scale="small"
                                                    onClick={() => onReassign(l)}
                                                >
                                                    <ArrowsClockwise size={14} /> {t('table.reassign')}
                                                </MyButton>
                                            </div>
                                        </TableCell>
                                    </TableRow>
                                    {isOpen && (
                                        <TableRow className="bg-neutral-50">
                                            <TableCell />
                                            <TableCell colSpan={6}>
                                                <LeadTransferChain
                                                    instituteId={instituteId}
                                                    leadUserId={l.user_id}
                                                />
                                            </TableCell>
                                        </TableRow>
                                    )}
                                </Fragment>
                            );
                        })}
                    </TableBody>
                </Table>
            </div>
            {totalElements > PAGE_SIZE && (
                <div className="flex items-center justify-between">
                    <span className="text-caption text-neutral-500">
                        {t('pagination.showingRange', {
                            from: page * PAGE_SIZE + 1,
                            to: Math.min((page + 1) * PAGE_SIZE, totalElements),
                            total: totalElements,
                        })}
                        {isFetching ? t('pagination.loadingSuffix') : ''}
                    </span>
                    <MyPagination
                        currentPage={page}
                        totalPages={totalPages}
                        onPageChange={setPage}
                    />
                </div>
            )}
        </div>
    );
}
