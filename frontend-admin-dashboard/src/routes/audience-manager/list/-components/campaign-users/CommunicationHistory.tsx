import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { PaperPlaneTilt } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { EmptyState, ErrorState } from '@/components/design-system/empty-state';
import { MyPagination } from '@/components/design-system/pagination';
import { SectionCard } from '@/components/design-system/section-card';
import { StatStripSkeleton } from '@/components/design-system/stat-strip';
import { StatusPill, type StatusTone } from '@/components/design-system/status-chips';
import { Skeleton } from '@/components/ui/skeleton';
import {
    Table,
    TableBody,
    TableCell,
    TableHead,
    TableHeader,
    TableRow,
} from '@/components/ui/table';
import { StatStrip } from '@/components/shared/crm-enhance';
import { codeToWords, formatDateTime, formatNumber, formatPercent } from '@/lib/formatters';
import {
    getAudienceCommunications,
    type AudienceCommunicationItem,
} from '../../-services/send-audience-message';

interface CommunicationHistoryProps {
    campaignId: string;
    /** Opens the page's Send Message dialog (same dialog as the toolbar button). */
    onSendMessage?: () => void;
}

const STATUS_TONE: Record<string, StatusTone> = {
    COMPLETED: 'success',
    PROCESSING: 'info',
    PARTIAL: 'warning',
    FAILED: 'danger',
    PENDING: 'neutral',
};

function buildChannelLabels(t: TFunction): Record<string, string> {
    return {
        WHATSAPP: t('channels.whatsapp'),
        EMAIL: t('channels.email'),
        PUSH: t('channels.push'),
        SYSTEM_ALERT: t('channels.systemAlert'),
    };
}

function buildStatusLabels(t: TFunction): Record<string, string> {
    return {
        COMPLETED: t('statuses.completed'),
        PROCESSING: t('statuses.processing'),
        PARTIAL: t('statuses.partial'),
        FAILED: t('statuses.failed'),
        PENDING: t('statuses.pending'),
    };
}

/** What was sent to this list's leads: totals of the latest sends, then one row per send. */
export function CommunicationHistory({ campaignId, onSendMessage }: CommunicationHistoryProps) {
    const { t } = useTranslation('audienceManagerCommunicationHistory');
    const [page, setPage] = useState(0);
    const pageSize = 10;

    const { data, isLoading, isError, isFetching, refetch } = useQuery({
        queryKey: ['audienceCommunications', campaignId, page],
        queryFn: () => getAudienceCommunications(campaignId, page, pageSize),
        enabled: !!campaignId,
    });

    const channelLabels = buildChannelLabels(t);
    const statusLabels = buildStatusLabels(t);

    const sendButton = onSendMessage ? (
        <MyButton buttonType="secondary" scale="medium" onClick={onSendMessage}>
            <PaperPlaneTilt size={16} />
            {t('sendMessage')}
        </MyButton>
    ) : undefined;

    if (isLoading) {
        return (
            <div className="flex flex-col gap-4" aria-label={t('loading')}>
                <StatStripSkeleton />
                <Skeleton className="h-64 rounded-xl" />
            </div>
        );
    }
    if (isError) {
        return <ErrorState onRetry={() => void refetch()} retrying={isFetching} />;
    }
    if (!data || data.content.length === 0) {
        return <EmptyState title={t('emptyState')} action={sendButton} />;
    }

    // Totals of the sends on this page (the endpoint returns no overall sums).
    const items = data.content;
    const recipients = items.reduce((s, i) => s + (i.recipient_count || 0), 0);
    const accepted = items.reduce((s, i) => s + (i.successful || 0), 0);
    const failed = items.reduce((s, i) => s + (i.failed || 0), 0);
    const pageNote = t('summary.latest', { count: items.length });

    return (
        <div className="flex flex-col gap-4">
            <StatStrip
                items={[
                    {
                        key: 'sent',
                        label: t('summary.sent'),
                        value: data.totalElements,
                        detail: t('summary.sentDetail'),
                    },
                    {
                        key: 'recipients',
                        label: t('summary.recipients'),
                        value: recipients,
                        detail: pageNote,
                    },
                    {
                        key: 'accepted',
                        label: t('summary.accepted'),
                        value: recipients
                            ? formatPercent(accepted / recipients, { maximumFractionDigits: 0 })
                            : formatNumber(accepted),
                        detail: t('summary.acceptedDetail', {
                            accepted: formatNumber(accepted),
                            total: formatNumber(recipients),
                        }),
                    },
                    {
                        key: 'failed',
                        tint: 'danger',
                        label: t('summary.failed'),
                        value: failed,
                        detail: pageNote,
                    },
                ]}
            />
            <SectionCard
                flush
                title={t('heading')}
                description={t('subtitle')}
                actions={sendButton}
            >
                <Table>
                    <TableHeader>
                        <TableRow>
                            <TableHead className="ps-5">{t('table.sentAt')}</TableHead>
                            <TableHead>{t('table.channel')}</TableHead>
                            <TableHead>{t('table.templateSubject')}</TableHead>
                            <TableHead className="text-end">{t('table.recipients')}</TableHead>
                            <TableHead>{t('table.result')}</TableHead>
                            <TableHead className="pe-5">{t('table.status')}</TableHead>
                        </TableRow>
                    </TableHeader>
                    <TableBody>
                        {items.map((item: AudienceCommunicationItem) => {
                            const name = item.template_name || item.subject;
                            return (
                                <TableRow key={item.id}>
                                    <TableCell className="whitespace-nowrap ps-5 text-neutral-600">
                                        {formatDateTime(item.created_at) || item.created_at}
                                    </TableCell>
                                    <TableCell>
                                        {channelLabels[item.channel] || codeToWords(item.channel)}
                                    </TableCell>
                                    <TableCell className="max-w-56 truncate" title={name}>
                                        {name || t('noValuePlaceholder')}
                                    </TableCell>
                                    <TableCell className="text-end tabular-nums">
                                        {formatNumber(item.recipient_count)}
                                    </TableCell>
                                    <TableCell className="whitespace-nowrap tabular-nums">
                                        {formatNumber(item.successful)}
                                        {item.failed > 0 && (
                                            <span className="text-danger-700">
                                                {' · '}
                                                {t('failedCount', { count: item.failed })}
                                            </span>
                                        )}
                                    </TableCell>
                                    <TableCell className="pe-5">
                                        <StatusPill tone={STATUS_TONE[item.status] ?? 'neutral'}>
                                            {statusLabels[item.status] || codeToWords(item.status)}
                                        </StatusPill>
                                    </TableCell>
                                </TableRow>
                            );
                        })}
                    </TableBody>
                </Table>
            </SectionCard>
            <MyPagination currentPage={page} totalPages={data.totalPages} onPageChange={setPage} />
        </div>
    );
}
