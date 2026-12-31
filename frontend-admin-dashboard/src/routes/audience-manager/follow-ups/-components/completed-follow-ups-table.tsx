import { format } from 'date-fns';
import { useTranslation } from 'react-i18next';
import { LeadAvatar } from '@/components/shared/leads/lead-avatar';
import { LeadEmptyState } from '@/components/shared/leads';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import { useLeadSettings } from '@/hooks/use-lead-settings';
import type { CompletedFollowUp } from '../-services/get-completed-follow-ups';
import {
    Table,
    TableBody,
    TableCell,
    TableHead,
    TableHeader,
    TableRow,
} from '@/components/ui/table';

/**
 * CompletedFollowUpsTable — one row per CLOSED follow-up.
 *
 * Not LeadTable, because these rows are not leads: the same lead can appear
 * twice here (two calls, both completed) and also in Upcoming at the same time.
 * None of LeadTable's columns or row actions fit — a completed follow-up has no
 * due date to be overdue against and nothing left to mark complete.
 */

interface CompletedFollowUpsTableProps {
    rows: CompletedFollowUp[];
    isLoading: boolean;
    /** Opens the lead's side sheet, same as clicking a row in the other buckets. */
    onOpenLead: (row: CompletedFollowUp) => void;
    counsellorName: (userId: string | null) => string;
}

/** Backend sends bare ISO strings without a zone; read them as UTC. */
const toDate = (raw: string | null): Date | null => {
    if (!raw) return null;
    const hasZone = /Z$|[+-]\d{2}:?\d{2}$/i.test(raw);
    const d = new Date(hasZone ? raw : `${raw.replace(' ', 'T')}Z`);
    return Number.isNaN(d.getTime()) ? null : d;
};

export function CompletedFollowUpsTable({
    rows,
    isLoading,
    onOpenLead,
    counsellorName,
}: CompletedFollowUpsTableProps) {
    const { t } = useTranslation('audienceManagerFollowUpsCompletedTable');
    const { followUpFields } = useLeadSettings();

    /**
     * What the counsellor recorded on the call — shown only for institutes that
     * configured these fields, and only the ones they actually configured. An
     * institute with the block off sees exactly the six columns it saw before.
     */
    const extraColumns = (
        [
            ['interestLevel', 'interest_level', followUpFields.interestLevels],
            ['studentResponse', 'student_response', followUpFields.studentResponses],
            ['followUpMode', 'follow_up_mode', followUpFields.followUpModes],
            ['nextAction', 'next_action', followUpFields.nextActions],
        ] as const
    ).filter(([, , options]) => followUpFields.enabled && options.length > 0);

    if (isLoading) return <DashboardLoader />;
    if (rows.length === 0) {
        return <LeadEmptyState title={t('empty.title')} description={t('empty.description')} />;
    }

    const cell = (d: Date | null) => (d ? format(d, 'd MMM yyyy, h:mm a') : '—');

    return (
        <div className="overflow-x-auto rounded-xl border border-neutral-200">
            <Table>
                <TableHeader className="bg-neutral-50">
                    <TableRow>
                        {[
                            'lead',
                            'contact',
                            ...(followUpFields.showHistory ? ['createdAt'] : []),
                            'wasDue',
                            'completedAt',
                            'completedBy',
                            'outcome',
                            ...extraColumns.map(([headerKey]) => headerKey),
                        ].map((k) => (
                            <TableHead key={k} className="whitespace-nowrap">
                                {t(`headers.${k}`)}
                            </TableHead>
                        ))}
                    </TableRow>
                </TableHeader>
                <TableBody>
                    {rows.map((row) => (
                        <TableRow
                            key={row.id}
                            onClick={() => onOpenLead(row)}
                            className="cursor-pointer"
                        >
                            <TableCell>
                                <span className="flex items-center gap-2">
                                    <LeadAvatar name={row.lead_name || '—'} />
                                    <span className="truncate font-medium text-neutral-800">
                                        {row.lead_name || t('unnamedLead')}
                                    </span>
                                </span>
                            </TableCell>
                            <TableCell className="text-neutral-600">
                                {row.lead_mobile || '—'}
                            </TableCell>
                            {/* Created date only with the follow-up history switch on. */}
                            {followUpFields.showHistory && (
                                <TableCell className="whitespace-nowrap text-neutral-600">
                                    {cell(toDate(row.created_at ?? null))}
                                </TableCell>
                            )}
                            <TableCell className="whitespace-nowrap text-neutral-600">
                                {cell(toDate(row.schedule_time))}
                            </TableCell>
                            <TableCell className="whitespace-nowrap">
                                {cell(toDate(row.closed_at))}
                            </TableCell>
                            <TableCell className="text-neutral-600">
                                {counsellorName(row.closed_by)}
                            </TableCell>
                            <TableCell className="max-w-xs text-neutral-600">
                                <span className="block truncate" title={row.closer_reason ?? ''}>
                                    {row.closer_reason || '—'}
                                </span>
                            </TableCell>
                            {extraColumns.map(([headerKey, field]) => (
                                <TableCell key={headerKey} className="max-w-xs text-neutral-600">
                                    <span className="block truncate" title={row[field] ?? ''}>
                                        {row[field] || '—'}
                                    </span>
                                </TableCell>
                            ))}
                        </TableRow>
                    ))}
                </TableBody>
            </Table>
        </div>
    );
}
