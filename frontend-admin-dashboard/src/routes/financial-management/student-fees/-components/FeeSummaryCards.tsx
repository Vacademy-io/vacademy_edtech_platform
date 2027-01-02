import { useTranslation } from 'react-i18next';
import type { FeeMoney, FeeSummary } from '../-services/student-fees';
import { moneyAcross, paidPercent } from '../-utils/fees';
import { Stat, StatStrip, StatStripSkeleton } from '@/components/design-system/stat-strip';
import { Meter } from '@/components/design-system/meter';
import { Segmented } from '@/components/design-system/segmented';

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
        return <StatStripSkeleton count={5} />;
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
        },
        {
            label: t('card.paid'),
            value: show((r) => r.paid),
            note: t('card.paidNote', { percent }),
            progress: percent,
        },
        {
            label: t('card.pending'),
            value: show((r) => r.pending),
            note: t('card.pendingNote'),
        },
        {
            label: t('card.overdue'),
            value: show((r) => r.overdue),
            note: t('card.overdueNote', { count: overdueLearners }),
            tone: rows.some((r) => r.overdue > 0) ? ('danger' as const) : undefined,
        },
        {
            label: t('card.dueSoon'),
            value: show((r) => r.due_soon),
            note: t('card.dueSoonNote', { days: summary.due_soon_days }),
        },
    ];

    return (
        <div className="space-y-3">
            <StatStrip columns={5}>
                {cards.map((card) => (
                    <Stat
                        key={card.label}
                        label={card.label}
                        value={card.value}
                        hint={card.note}
                        tone={card.tone}
                    >
                        {card.progress !== undefined && (
                            <Meter value={card.progress} className="mt-2" />
                        )}
                    </Stat>
                ))}
            </StatStrip>
            {rows.some((r) => r.overdue > 0) && (
                <div className="flex flex-wrap items-center gap-2">
                    <span id="fee-age" className="text-caption text-neutral-600">
                        {t('age.title')}
                    </span>
                    <Segmented
                        labelledBy="fee-age"
                        value={activeBand}
                        onChange={(key) =>
                            onBand(
                                key === activeBand
                                    ? null
                                    : AGE_BANDS.find((band) => band.key === key) ?? null
                            )
                        }
                        options={AGE_BANDS.map((band) => ({
                            value: band.key,
                            label: t(`age.${band.key}`),
                            count: show(band.pick),
                            disabled:
                                activeBand !== band.key && !rows.some((r) => band.pick(r) > 0),
                        }))}
                    />
                </div>
            )}
        </div>
    );
}
