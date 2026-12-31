import { SectionCard } from '@/components/design-system/section-card';
import { Skeleton } from '@/components/ui/skeleton';
import { cn } from '@/lib/utils';
import { formatCredits } from '../../-utils/report-format';
import type { RoiHeroView } from '../../-utils/report-roi';
import { SectionError } from './ReportSection';
import { useReportT } from './range-context';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';

interface RoiHeroProps {
    roi: RoiHeroView | null;
    isLoading: boolean;
    onRetry: () => void;
}

/**
 * The money story at the top of the report: what the engines cost, the revenue of the people
 * they reached, and the return on it.
 */
export function RoiHero({ roi, isLoading, onRetry }: RoiHeroProps) {
    const t = useReportT();
    if (isLoading && !roi) {
        return <Skeleton className="h-48 w-full rounded-xl" />;
    }
    // An older server sends no ROI block: nothing to show, nothing broken.
    if (!roi) return null;

    return (
        <SectionCard
            title={t('roi.title')}
            description={t('roi.subtitle')}
            actions={
                roi.rateHint && (
                    <span className="text-caption text-neutral-600">{roi.rateHint}</span>
                )
            }
            flush={roi.state !== 'failed'}
        >
            {roi.state === 'failed' ? (
                <SectionError message={t('roi.failed')} onRetry={onRetry} />
            ) : (
                <>
                    <StatStrip columns={3}>
                        <Stat label={t('roi.spend')} value={roi.spend} hint={t('roi.spendHint')} />
                        <Stat
                            label={t('roi.revenue')}
                            value={roi.revenue}
                            hint={t('roi.revenueHint')}
                        />
                        <Stat
                            label={t('roi.multiple')}
                            value={roi.multiple}
                            hint={t(`roi.state.${roi.state}`)}
                            tone={roi.tone}
                        />
                    </StatStrip>
                    <StatStrip compact className="border-t border-neutral-200">
                        <Stat label={t('roi.net')} value={roi.net} tone={roi.tone} />
                        <Stat label={t('roi.payingLeads')} value={roi.payingLeads} />
                        <Stat label={t('roi.payments')} value={roi.payments} />
                        <Stat label={t('roi.costPerPayingLead')} value={roi.costPerPayingLead} />
                    </StatStrip>
                    <div className="flex flex-col gap-3 border-t border-neutral-200 px-4 py-4 md:px-5">
                        {roi.breakdown.length > 0 && (
                            <div className="flex flex-wrap items-baseline gap-x-5 gap-y-1 text-body">
                                <span className="text-neutral-600">{t('roi.breakdown.title')}</span>
                                {roi.breakdown.map((b) => (
                                    <span
                                        key={b.key}
                                        className={cn(
                                            'text-neutral-900',
                                            b.excluded && 'text-neutral-500 line-through'
                                        )}
                                    >
                                        {b.credits === null
                                            ? t('roi.breakdown.moneyOnly', {
                                                  label: b.label,
                                                  money: b.money,
                                              })
                                            : t('roi.breakdown.item', {
                                                  label: b.label,
                                                  credits: formatCredits(b.credits),
                                                  money: b.money,
                                              })}
                                    </span>
                                ))}
                            </div>
                        )}
                        <div className="flex max-w-prose flex-col gap-1 text-caption text-neutral-600">
                            <p>{t('roi.attribution')}</p>
                            {roi.notes.map((note) => (
                                <p key={note}>{note}</p>
                            ))}
                        </div>
                    </div>
                </>
            )}
        </SectionCard>
    );
}
