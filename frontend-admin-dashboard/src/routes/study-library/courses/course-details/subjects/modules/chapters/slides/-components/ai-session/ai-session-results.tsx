import { useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import type { ColumnDef } from '@tanstack/react-table';
import { ChatsCircle } from '@phosphor-icons/react';
import { MyTable, type TableData } from '@/components/design-system/table';
import { MyPagination } from '@/components/design-system/pagination';
import { MyDialog } from '@/components/design-system/dialog';
import { MyButton } from '@/components/design-system/button';
import { StatusChip } from '@/components/design-system/status-chips';
import { Skeleton } from '@/components/ui/skeleton';
import { cn } from '@/lib/utils';
import {
    getAiSessionTranscript,
    type AiSessionReportAttempt,
    type AiSessionReportLearner,
} from '@/services/tutor';
import { useAiSessionReport } from './use-ai-session-report';

const PAGE_SIZE = 20;

const formatScore = (score: number | null | undefined): string =>
    score == null ? '-' : `${Math.round(score)}%`;

const formatMinutes = (minutes: number | null | undefined): string => {
    const n = Number(minutes ?? 0);
    return Number.isInteger(n) ? String(n) : n.toFixed(1);
};

const formatDate = (iso: string | null | undefined, withTime = false): string => {
    if (!iso) return '-';
    const d = new Date(iso);
    if (Number.isNaN(d.getTime())) return '-';
    return withTime
        ? d.toLocaleString(undefined, { dateStyle: 'medium', timeStyle: 'short' })
        : d.toLocaleDateString(undefined, { dateStyle: 'medium' });
};

/** Results tab of an AI session slide: totals, one row per learner, transcripts on click. */
export function AiSessionResultsPanel({ slideId }: { slideId: string }) {
    const { t } = useTranslation('slideAiSession');
    const report = useAiSessionReport(slideId);
    const [page, setPage] = useState(0);
    const [selected, setSelected] = useState<AiSessionReportLearner | null>(null);

    const scored = report.data?.config?.scored === true;
    const learners = useMemo(() => report.data?.learners ?? [], [report.data]);
    const totalPages = Math.max(1, Math.ceil(learners.length / PAGE_SIZE));
    const currentPage = Math.min(page, totalPages - 1);

    const columns = useMemo<ColumnDef<AiSessionReportLearner>[]>(() => {
        const cols: ColumnDef<AiSessionReportLearner>[] = [
            {
                id: 'name',
                header: t('results.columns.name'),
                size: 220,
                cell: ({ row }) => (
                    <button
                        type="button"
                        onClick={() => setSelected(row.original)}
                        className="max-w-full truncate rounded-sm text-start text-primary-500 hover:underline focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-300"
                    >
                        {row.original.name || t('results.unnamed')}
                    </button>
                ),
            },
            {
                id: 'attempts',
                header: t('results.columns.attempts'),
                size: 110,
                cell: ({ row }) => <span className="tabular-nums">{row.original.attempts}</span>,
            },
            {
                id: 'best_score',
                header: t('results.columns.best'),
                size: 120,
                cell: ({ row }) => (
                    <span className="tabular-nums">{formatScore(row.original.best_score)}</span>
                ),
            },
            {
                id: 'latest_score',
                header: t('results.columns.latest'),
                size: 120,
                cell: ({ row }) => (
                    <span className="tabular-nums">{formatScore(row.original.latest_score)}</span>
                ),
            },
        ];
        if (scored) {
            cols.push({
                id: 'passed',
                header: t('results.columns.passed'),
                size: 110,
                cell: ({ row }) => (
                    <StatusChip
                        text={row.original.passed ? t('results.yes') : t('results.no')}
                        textSize="text-caption"
                        status={row.original.passed ? 'SUCCESS' : 'INFO'}
                        showIcon={false}
                    />
                ),
            });
        }
        cols.push(
            {
                id: 'minutes',
                header: t('results.columns.minutes'),
                size: 110,
                cell: ({ row }) => (
                    <span className="tabular-nums">{formatMinutes(row.original.minutes)}</span>
                ),
            },
            {
                id: 'last_at',
                header: t('results.columns.last'),
                size: 160,
                cell: ({ row }) => formatDate(row.original.last_at),
            }
        );
        return cols;
    }, [scored, t]);

    if (report.isPending) {
        return (
            <div className="space-y-3" role="status" aria-label={t('results.loading')}>
                <div className="grid grid-cols-2 gap-3 sm:grid-cols-4">
                    {[0, 1, 2, 3].map((i) => (
                        <Skeleton key={i} className="h-16 rounded-lg" />
                    ))}
                </div>
                <Skeleton className="h-40 rounded-lg" />
            </div>
        );
    }

    if (report.isError) {
        return (
            <div className="flex flex-col items-start gap-2 rounded-lg border border-danger-200 bg-danger-50 p-4">
                <p className="text-body text-danger-700">{t('results.error')}</p>
                <MyButton
                    type="button"
                    buttonType="secondary"
                    scale="small"
                    onClick={() => void report.refetch()}
                >
                    {t('results.retry')}
                </MyButton>
            </div>
        );
    }

    if (learners.length === 0) {
        return (
            <div className="flex flex-col items-center gap-2 rounded-lg border border-dashed border-neutral-200 p-8 text-center">
                <ChatsCircle size={28} aria-hidden className="text-neutral-400" />
                <p className="text-body font-medium text-neutral-700">{t('results.empty')}</p>
                <p className="text-caption text-neutral-500">{t('results.emptyHint')}</p>
            </div>
        );
    }

    const totals = report.data?.totals;
    const tiles: Array<{ label: string; value: string }> = [
        { label: t('results.totals.learners'), value: String(totals?.learners ?? 0) },
        { label: t('results.totals.attempts'), value: String(totals?.attempts ?? 0) },
        { label: t('results.totals.minutes'), value: formatMinutes(totals?.minutes) },
        {
            label: t('results.totals.averageBest'),
            value: formatScore(totals?.average_best_score),
        },
    ];
    if (scored && totals?.passed != null) {
        tiles.push({ label: t('results.totals.passed'), value: String(totals.passed) });
    }

    const tableData: TableData<AiSessionReportLearner> = {
        content: learners.slice(currentPage * PAGE_SIZE, (currentPage + 1) * PAGE_SIZE),
        total_pages: totalPages,
        page_no: currentPage,
        page_size: PAGE_SIZE,
        total_elements: learners.length,
        last: currentPage >= totalPages - 1,
    };

    return (
        <div className="space-y-4">
            <dl
                className={cn(
                    'grid grid-cols-2 gap-3',
                    tiles.length > 4 ? 'sm:grid-cols-5' : 'sm:grid-cols-4'
                )}
            >
                {tiles.map((tile) => (
                    <div
                        key={tile.label}
                        className="rounded-lg border border-neutral-200 bg-white p-3"
                    >
                        <dt className="text-caption text-neutral-500">{tile.label}</dt>
                        <dd className="text-subtitle font-semibold tabular-nums text-neutral-900">
                            {tile.value}
                        </dd>
                    </div>
                ))}
            </dl>
            <MyTable<AiSessionReportLearner>
                data={tableData}
                columns={columns}
                isLoading={false}
                error={null}
                currentPage={currentPage}
                enableColumnPinning={false}
                fillContainer
                onCellClick={(row) => setSelected(row)}
            />
            {totalPages > 1 && (
                <MyPagination
                    currentPage={currentPage}
                    totalPages={totalPages}
                    onPageChange={setPage}
                />
            )}
            {selected && (
                <LearnerAttemptsDialog
                    slideId={slideId}
                    learner={selected}
                    scored={scored}
                    onClose={() => setSelected(null)}
                />
            )}
        </div>
    );
}

function LearnerAttemptsDialog({
    slideId,
    learner,
    scored,
    onClose,
}: {
    slideId: string;
    learner: AiSessionReportLearner;
    scored: boolean;
    onClose: () => void;
}) {
    const { t } = useTranslation('slideAiSession');
    const sessions = learner.sessions ?? [];
    const [sessionId, setSessionId] = useState<string | null>(
        sessions.length === 1 ? sessions[0]!.tutor_session_id : null
    );

    return (
        <MyDialog
            heading={t('results.dialog.heading', { name: learner.name || t('results.unnamed') })}
            open
            onOpenChange={(open) => {
                if (!open) onClose();
            }}
            dialogWidth="max-w-4xl"
        >
            <div className="grid gap-4 p-4 md:grid-cols-3">
                <div className="space-y-2">
                    <h3 className="text-caption font-medium text-neutral-500">
                        {t('results.dialog.attempts')}
                    </h3>
                    {sessions.length === 0 ? (
                        <p className="text-body text-neutral-500">
                            {t('results.dialog.noAttempts')}
                        </p>
                    ) : (
                        <ul className="max-h-96 space-y-2 overflow-y-auto">
                            {sessions.map((s, index) => (
                                <li key={s.tutor_session_id}>
                                    <AttemptButton
                                        attempt={s}
                                        // Newest first in the list, but Attempt 1 is the first one taken.
                                        number={sessions.length - index}
                                        scored={scored}
                                        active={s.tutor_session_id === sessionId}
                                        onSelect={() => setSessionId(s.tutor_session_id)}
                                    />
                                </li>
                            ))}
                        </ul>
                    )}
                </div>
                <div className="md:col-span-2">
                    {sessionId ? (
                        <Transcript slideId={slideId} tutorSessionId={sessionId} />
                    ) : (
                        sessions.length > 0 && (
                            <p className="rounded-lg border border-dashed border-neutral-200 p-6 text-center text-body text-neutral-500">
                                {t('results.dialog.pick')}
                            </p>
                        )
                    )}
                </div>
            </div>
        </MyDialog>
    );
}

function AttemptButton({
    attempt,
    number,
    scored,
    active,
    onSelect,
}: {
    attempt: AiSessionReportAttempt;
    number: number;
    scored: boolean;
    active: boolean;
    onSelect: () => void;
}) {
    const { t } = useTranslation('slideAiSession');
    return (
        <button
            type="button"
            aria-pressed={active}
            onClick={onSelect}
            className={cn(
                'flex w-full flex-col gap-0.5 rounded-lg border p-3 text-start transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-300',
                active
                    ? 'border-primary-500 bg-primary-50'
                    : 'border-neutral-200 bg-white hover:bg-neutral-50'
            )}
        >
            <span className="flex items-center justify-between gap-2">
                <span className="text-body font-medium text-neutral-900">
                    {t('results.dialog.attempt', { n: number })}
                </span>
                <span className="text-body tabular-nums text-neutral-700">
                    {attempt.score == null ? t('results.notScored') : formatScore(attempt.score)}
                </span>
            </span>
            <span className="text-caption text-neutral-500">
                {formatDate(attempt.started_at, true)}
            </span>
            <span className="text-caption text-neutral-500">
                {t('results.dialog.minutes', { count: Math.round(attempt.minutes ?? 0) })}
                {scored && attempt.passed != null
                    ? ` · ${attempt.passed ? t('results.dialog.passed') : t('results.dialog.failed')}`
                    : ''}
            </span>
        </button>
    );
}

function Transcript({ slideId, tutorSessionId }: { slideId: string; tutorSessionId: string }) {
    const { t } = useTranslation('slideAiSession');
    const query = useQuery({
        queryKey: ['ai-session-transcript', slideId, tutorSessionId],
        queryFn: () => getAiSessionTranscript(slideId, tutorSessionId),
        staleTime: 5 * 60_000,
        retry: false,
    });

    if (query.isPending) {
        return (
            <div className="space-y-3" role="status" aria-label={t('results.dialog.loading')}>
                <Skeleton className="h-12 w-3/4 rounded-lg" />
                <Skeleton className="ms-auto h-12 w-2/3 rounded-lg" />
                <Skeleton className="h-12 w-3/4 rounded-lg" />
            </div>
        );
    }
    if (query.isError) {
        return (
            <div className="flex flex-col items-start gap-2 rounded-lg border border-danger-200 bg-danger-50 p-4">
                <p className="text-body text-danger-700">{t('results.dialog.error')}</p>
                <MyButton
                    type="button"
                    buttonType="secondary"
                    scale="small"
                    onClick={() => void query.refetch()}
                >
                    {t('results.retry')}
                </MyButton>
            </div>
        );
    }
    const lines = query.data?.lines ?? [];
    if (lines.length === 0) {
        return <p className="text-body text-neutral-500">{t('results.dialog.empty')}</p>;
    }
    return (
        <ol className="max-h-96 space-y-3 overflow-y-auto pe-1">
            {lines.map((line, index) => {
                const learner = line.role === 'learner';
                return (
                    <li
                        key={`${index}-${line.at ?? ''}`}
                        className={cn('flex flex-col gap-1', learner ? 'items-end' : 'items-start')}
                    >
                        <span className="text-caption text-neutral-500">
                            {learner ? t('results.dialog.learner') : t('results.dialog.teacher')}
                        </span>
                        <p
                            className={cn(
                                'max-w-prose whitespace-pre-wrap break-words rounded-lg px-3 py-2 text-body',
                                learner
                                    ? 'bg-primary-50 text-neutral-900'
                                    : 'bg-neutral-100 text-neutral-900'
                            )}
                        >
                            {line.text}
                        </p>
                        {line.score != null && (
                            <span className="text-caption font-medium tabular-nums text-neutral-600">
                                {t('results.dialog.score', { score: line.score })}
                            </span>
                        )}
                    </li>
                );
            })}
        </ol>
    );
}
