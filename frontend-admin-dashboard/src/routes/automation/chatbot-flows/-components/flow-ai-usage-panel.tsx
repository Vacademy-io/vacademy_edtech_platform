import { useEffect, useState } from 'react';
import { Warning, ArrowClockwise } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import {
    fetchChatbotFlowAiUsage,
    fetchChatbotFlowAiLogs,
    FlowAiUsageSummary,
    FlowAiUsageLogRow,
} from '../-services/chatbot-flow-api';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { MyButton } from '@/components/design-system/button';
import { ErrorState } from '@/components/design-system/empty-state';
import { Segmented } from '@/components/design-system/segmented';
import { Skeleton } from '@/components/ui/skeleton';
import { formatDateTime } from '@/lib/formatters';

const DAY_MS = 24 * 60 * 60 * 1000;
const WINDOWS = [7, 30, 90];

const fmtCredits = (n: number) => (Number.isFinite(n) ? n.toFixed(2) : '0.00');
const fmtWhen = (ms: number | null, fallback: string) => (ms ? formatDateTime(ms) : fallback);

/**
 * AI credit consumption of the chatbot flows' AI_RESPONSE nodes.
 *
 * Every AI reply is charged to the institute's AI credits, the same wallet the rest
 * of the platform's AI features draw on, so this reads the shared credit ledger
 * rather than anything chatbot-specific. When the balance runs out the engine stops
 * calling the model and hands those conversations to a human — the banner says so,
 * because from the admin's side the bot simply going quiet is otherwise a mystery.
 */
export function FlowAiUsagePanel({ flowId }: { flowId?: string }) {
    const { t } = useTranslation('automationFlowAiUsagePanel');
    const [days, setDays] = useState(30);
    const [summary, setSummary] = useState<FlowAiUsageSummary | null>(null);
    const [logs, setLogs] = useState<FlowAiUsageLogRow[]>([]);
    const [loading, setLoading] = useState(true);
    const [failed, setFailed] = useState(false);

    const load = async (windowDays: number) => {
        setLoading(true);
        setFailed(false);
        const startDate = Date.now() - windowDays * DAY_MS;
        try {
            const [usage, page] = await Promise.all([
                fetchChatbotFlowAiUsage(startDate),
                fetchChatbotFlowAiLogs(flowId, 0, 20, startDate),
            ]);
            setSummary(usage);
            setLogs(page.content ?? []);
        } catch {
            // Usage reporting is never worth breaking the flows screen over.
            setFailed(true);
        } finally {
            setLoading(false);
        }
    };

    useEffect(() => {
        load(days);
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [days, flowId]);

    if (loading && !summary) {
        return (
            <div className="flex flex-col gap-3" role="status" aria-label={t('loading')}>
                <Skeleton className="h-20 w-full" />
                <Skeleton className="h-40 w-full" />
            </div>
        );
    }

    if (failed) {
        return <ErrorState message={t('loadFailed')} onRetry={() => load(days)} />;
    }

    const rows = flowId ? (summary?.byFlow ?? []).filter((r) => r.flowId === flowId) : (summary?.byFlow ?? []);

    return (
        <div className="space-y-4">
            <div className="flex flex-wrap items-center justify-between gap-2">
                <h2 className="text-title text-neutral-900">{t('heading')}</h2>
                <div className="flex items-center gap-2">
                    <Segmented
                        label={t('windows.label')}
                        value={days}
                        onChange={setDays}
                        options={WINDOWS.map((w) => ({
                            value: w,
                            label: t('windows.days', { count: w }),
                        }))}
                    />
                    <MyButton
                        buttonType="secondary"
                        layoutVariant="icon"
                        onClick={() => load(days)}
                        title={t('refresh')}
                        aria-label={t('refresh')}
                    >
                        <ArrowClockwise size={16} />
                    </MyButton>
                </div>
            </div>

            {summary && !summary.aiEnabled && (
                <div className="flex items-start gap-2 rounded-lg border border-warning-200 bg-warning-50 p-3 text-body text-neutral-700">
                    <Warning size={18} className="mt-0.5 shrink-0 text-warning-600" />
                    <div>
                        <p className="font-medium text-neutral-900">{t('aiPaused.title')}</p>
                        <p className="mt-0.5">{t('aiPaused.body')}</p>
                    </div>
                </div>
            )}

            <StatStrip compact>
                <Stat
                    label={t('stats.creditsUsed')}
                    value={fmtCredits(summary?.totalCredits ?? 0)}
                />
                <Stat label={t('stats.aiReplies')} value={String(summary?.turnCount ?? 0)} />
                <Stat label={t('stats.peopleRepliedTo')} value={String(summary?.userCount ?? 0)} />
                <Stat label={t('stats.balance')} value={
                        summary?.currentBalance != null ? fmtCredits(summary.currentBalance) : t('notAvailable')
                    } tone={summary != null && !summary.aiEnabled ? 'warning' : 'neutral'} />
            </StatStrip>

            {!flowId && rows.length > 0 && (
                <div className="overflow-hidden rounded-xl border border-neutral-200">
                    <Table>
                        <TableHeader className="bg-neutral-50">
                            <TableRow>
                                <TableHead>{t('table.flow')}</TableHead>
                                <TableHead className="text-end">{t('table.credits')}</TableHead>
                                <TableHead className="text-end">{t('table.replies')}</TableHead>
                                <TableHead className="text-end">{t('table.people')}</TableHead>
                                <TableHead className="text-end">{t('table.lastUsed')}</TableHead>
                            </TableRow>
                        </TableHeader>
                        <TableBody>
                            {rows.map((r) => (
                                <TableRow key={r.flowId ?? 'unattributed'}>
                                    <TableCell>
                                        {r.flowName ?? r.flowId ?? t('table.unattributed')}
                                    </TableCell>
                                    <TableCell className="text-end">
                                        {fmtCredits(r.totalCredits)}
                                    </TableCell>
                                    <TableCell className="text-end text-neutral-600">
                                        {r.turnCount}
                                    </TableCell>
                                    <TableCell className="text-end text-neutral-600">
                                        {r.userCount}
                                    </TableCell>
                                    <TableCell className="text-end text-caption text-neutral-600">
                                        {fmtWhen(r.lastUsedAt, t('notAvailable'))}
                                    </TableCell>
                                </TableRow>
                            ))}
                        </TableBody>
                    </Table>
                </div>
            )}

            <div>
                <h2 className="mb-2 text-title text-neutral-900">{t('recentReplies.heading')}</h2>
                {logs.length === 0 ? (
                    <p className="py-6 text-center text-body text-neutral-500">
                        {t('recentReplies.empty')}
                    </p>
                ) : (
                    <div className="overflow-hidden rounded-xl border border-neutral-200">
                        <Table>
                            <TableHeader className="bg-neutral-50">
                                <TableRow>
                                    <TableHead>{t('recentReplies.when')}</TableHead>
                                    <TableHead>{t('recentReplies.repliedTo')}</TableHead>
                                    <TableHead>{t('recentReplies.model')}</TableHead>
                                    <TableHead className="text-end">{t('recentReplies.credits')}</TableHead>
                                </TableRow>
                            </TableHeader>
                            <TableBody>
                                {logs.map((l) => (
                                    <TableRow key={l.id}>
                                        <TableCell className="whitespace-nowrap text-caption text-neutral-600">
                                            {fmtWhen(l.createdAt, t('notAvailable'))}
                                        </TableCell>
                                        <TableCell>
                                            {l.name ?? l.email ?? (
                                                <span className="text-neutral-500">{t('recentReplies.unidentifiedContact')}</span>
                                            )}
                                        </TableCell>
                                        <TableCell className="text-caption text-neutral-600">
                                            {l.model ?? t('notAvailable')}
                                        </TableCell>
                                        <TableCell className="text-end">
                                            {fmtCredits(l.credits)}
                                        </TableCell>
                                    </TableRow>
                                ))}
                            </TableBody>
                        </Table>
                    </div>
                )}
            </div>
        </div>
    );
}
