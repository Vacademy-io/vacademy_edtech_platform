import { useTranslation } from 'react-i18next';
import { Progress } from '@/components/ui/progress';
import { Skeleton } from '@/components/ui/skeleton';
import { cn } from '@/lib/utils';
import type { FeeMoney, FeeSummary } from '../-services/student-fees';
import { moneyAcross, paidPercent } from '../-utils/fees';

export interface AgeBand {
    key: 'upTo30' | 'from31' | 'from61' | 'over90';
    min: number;
    max?: number;
    pick: (row: FeeMoney) => number;
}

/** How long the overdue money has been overdue. `min` is "more than", `max` is "at most". */
export const AGE_BANDS: AgeBand[] = [
    { key: 'upTo30', min: 0, max: 30, pick: (r) => r.ageing.up_to30 },
    { key: 'from31', min: 30, max: 60, pick: (r) => r.ageing.from31_to60 },
    { key: 'from61', min: 60, max: 90, pick: (r) => r.ageing.from61_to90 },
    { key: 'over90', min: 90, pick: (r) => r.ageing.over90 },
];

export function FeeSummaryCards({
    summary,
    isLoading,
    currency,
    activeBand,
    onBand,
}: {
    summary: FeeSummary | undefined;
    isLoading: boolean;
    /** The institute's own, for a figure the server has no currency for. */
    currency: string;
    activeBand: AgeBand['key'] | null;
    onBand: (band: AgeBand | null) => void;
}) {
    const { t } = useTranslation('studentFees');
    if (isLoading || !summary) {
        return (
            <div className="grid grid-cols-2 gap-3 lg:grid-cols-5">
                {Array.from({ length: 5 }, (_, i) => (
                    <Skeleton key={i} className="h-28 rounded-lg" />
                ))}
            </div>
        );
    }
    const rows = summary.money;
    const main = rows[0];
    const show = (pick: (row: FeeMoney) => number) => moneyAcross(rows, pick, currency);
    const overdueLearners = summary.statuses.find((s) => s.status === 'OVERDUE')?.learners ?? 0;
    const percent = main ? paidPercent(main.paid, main.total) : 0;

    const cards = [
        {
            label: t('card.total'),
            value: show((r) => r.total),
            note: t('card.totalNote', { count: summary.learners }),
            tone: 'text-neutral-700',
        },
        {
            label: t('card.paid'),
            value: show((r) => r.paid),
            note: t('card.paidNote', { percent }),
            tone: 'text-success-600',
            progress: percent,
        },
        {
            label: t('card.pending'),
            value: show((r) => r.pending),
            note: t('card.pendingNote'),
            tone: 'text-neutral-700',
        },
        {
            label: t('card.overdue'),
            value: show((r) => r.overdue),
            note: t('card.overdueNote', { count: overdueLearners }),
            tone: 'text-danger-600',
        },
        {
            label: t('card.dueSoon'),
            value: show((r) => r.due_soon),
            note: t('card.dueSoonNote', { days: summary.due_soon_days }),
            tone: 'text-warning-600',
        },
    ];

    return (
        <div className="space-y-3">
            <div className="grid grid-cols-2 gap-3 lg:grid-cols-5">
                {cards.map((card) => (
                    <div
                        key={card.label}
                        className="flex min-w-0 flex-col gap-1 rounded-lg border border-neutral-200 bg-white p-4"
                    >
                        <span className="text-caption text-neutral-500">{card.label}</span>
                        <span className={cn('break-words text-h3 font-semibold', card.tone)}>
                            {card.value}
                        </span>
                        <span className="text-caption text-neutral-500">{card.note}</span>
                        {card.progress !== undefined && (
                            <Progress
                                value={card.progress}
                                className="mt-1 h-1.5 !bg-neutral-100"
                            />
                        )}
                    </div>
                ))}
            </div>
            {rows.some((r) => r.overdue > 0) && (
                <div className="flex flex-wrap items-center gap-2">
                    <span className="text-caption text-neutral-500">{t('age.title')}</span>
                    {AGE_BANDS.map((band) => {
                        const active = activeBand === band.key;
                        return (
                            <button
                                key={band.key}
                                type="button"
                                aria-pressed={active}
                                disabled={!active && !rows.some((r) => band.pick(r) > 0)}
                                onClick={() => onBand(active ? null : band)}
                                className={cn(
                                    'rounded-full border px-3 py-1 transition-colors disabled:opacity-50',
                                    active
                                        ? 'border-danger-400 bg-danger-50 text-danger-600'
                                        : 'border-neutral-200 bg-white text-neutral-600 hover:bg-neutral-50'
                                )}
                            >
                                <span className="text-caption">
                                    {t(`age.${band.key}`)}{' '}
                                    <span className="font-semibold">{show(band.pick)}</span>
                                </span>
                            </button>
                        );
                    })}
                </div>
            )}
        </div>
    );
}
