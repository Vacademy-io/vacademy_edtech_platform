import { useState } from 'react';
import { ArrowSquareOut, CalendarX, ClockCounterClockwise } from '@phosphor-icons/react';
import { format, parse, parseISO } from 'date-fns';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { StatusChip } from '@/components/design-system/status-chips';
import { Skeleton } from '@/components/ui/skeleton';
import { cn } from '@/lib/utils';
import {
    useCancelledClasses,
    type DashboardCancelledClass,
    type LiveClassDashboardParams,
} from '../../-services/live-class-dashboard';
import { formatTimeRange } from '../../-utils/live-sesstions';
import RescheduleDateDialog from '../reschedule-date-dialog';
import { EmptyChart, SectionCard } from './dashboard-charts';
import { instructorNames } from './dashboard-tables';

const PAGE = 5;

const dayParts = (iso: string) => {
    const d = parse(iso.slice(0, 10), 'yyyy-MM-dd', new Date());
    if (Number.isNaN(d.getTime())) return null;
    return { day: format(d, 'dd'), month: format(d, 'MMM'), weekday: format(d, 'EEE') };
};

const cancelledOn = (iso: string | null) => {
    if (!iso) return null;
    const d = parseISO(iso);
    return Number.isNaN(d.getTime()) ? null : format(d, 'dd MMM, h:mm a');
};

/**
 * Dates of recurring classes cancelled in the range. Reschedule brings the same
 * class back on a new date: same batches, teacher and class link.
 */
export function CancelledClassesCard({
    params,
    batchLabel,
    classesTerm,
    onOpenClass,
}: {
    params: LiveClassDashboardParams;
    batchLabel: (id: string) => string;
    classesTerm: string;
    onOpenClass: (row: { session_id: string }) => void;
}) {
    const { t } = useTranslation('studyLibraryLiveClassDashboard');
    const { data, isLoading, error, refetch } = useCancelledClasses(params);
    const [showAll, setShowAll] = useState(false);
    const [moving, setMoving] = useState<DashboardCancelledClass | null>(null);

    const classes = data?.classes ?? [];
    const missed = classes.filter((c) => c.past).length;
    const visible = showAll ? classes : classes.slice(0, PAGE);
    const term = classesTerm.toLowerCase();

    return (
        <SectionCard
            icon={CalendarX}
            title={t('cancelled.title', { term: classesTerm })}
            subtitle={t('cancelled.subtitle', { term })}
            right={
                classes.length > 0 ? (
                    <div className="flex flex-wrap items-center gap-2 text-caption">
                        <span className="rounded-full bg-danger-50 px-2.5 py-1 font-medium text-danger-700">
                            {t('cancelled.count', { count: classes.length })}
                        </span>
                        {missed > 0 && (
                            <span className="rounded-full bg-warning-50 px-2.5 py-1 font-medium text-warning-700">
                                {t('cancelled.missedCount', { count: missed })}
                            </span>
                        )}
                    </div>
                ) : undefined
            }
        >
            {isLoading ? (
                <div className="flex flex-col gap-3">
                    {Array.from({ length: 2 }).map((_, i) => (
                        <Skeleton key={i} className="h-20 rounded-xl" />
                    ))}
                </div>
            ) : error ? (
                <div className="flex flex-col items-center gap-3 py-6 text-body text-neutral-600">
                    {t('error.body')}
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="medium"
                        onClick={() => refetch()}
                    >
                        {t('error.retry')}
                    </MyButton>
                </div>
            ) : classes.length === 0 ? (
                <EmptyChart className="h-20" text={t('cancelled.empty', { term })} />
            ) : (
                <>
                    <ul className="flex flex-col divide-y divide-neutral-100">
                        {visible.map((c) => (
                            <CancelledRow
                                key={c.schedule_id}
                                row={c}
                                batchLabel={batchLabel}
                                onReschedule={() => setMoving(c)}
                                onOpen={() => onOpenClass(c)}
                            />
                        ))}
                    </ul>
                    {(classes.length > PAGE || data?.truncated) && (
                        <div className="mt-3 flex flex-col items-center gap-2" data-print-hide>
                            {classes.length > PAGE && (
                                <MyButton
                                    type="button"
                                    buttonType="secondary"
                                    scale="medium"
                                    onClick={() => setShowAll((v) => !v)}
                                >
                                    {showAll
                                        ? t('cancelled.showLess')
                                        : t('cancelled.showMore', { n: classes.length - PAGE })}
                                </MyButton>
                            )}
                            {data?.truncated && (
                                <p className="text-caption text-neutral-500">
                                    {t('cancelled.truncated', { n: data.limit })}
                                </p>
                            )}
                        </div>
                    )}
                </>
            )}

            {moving && (
                <RescheduleDateDialog
                    open={!!moving}
                    onOpenChange={(open) => !open && setMoving(null)}
                    scheduleId={moving.schedule_id}
                    current={{
                        meeting_date: moving.meeting_date,
                        start_time: moving.start_time ?? '',
                        last_entry_time: moving.last_entry_time ?? '',
                    }}
                    cancelled={{ past: moving.past }}
                    onSuccess={() => setMoving(null)}
                />
            )}
        </SectionCard>
    );
}

function CancelledRow({
    row,
    batchLabel,
    onReschedule,
    onOpen,
}: {
    row: DashboardCancelledClass;
    batchLabel: (id: string) => string;
    onReschedule: () => void;
    onOpen: () => void;
}) {
    const { t } = useTranslation('studyLibraryLiveClassDashboard');
    const parts = dayParts(row.meeting_date);
    const teachers = instructorNames(row.instructors);
    const batches = row.batch_ids.map(batchLabel).join(', ');
    const when = cancelledOn(row.cancelled_at);

    return (
        <li className="flex flex-col gap-3 py-3 first:pt-0 last:pb-0 sm:flex-row sm:items-center">
            <div className="flex min-w-0 flex-1 items-center gap-3">
                <div
                    className={cn(
                        'flex w-14 shrink-0 flex-col items-center rounded-lg border py-1.5 leading-tight',
                        row.past
                            ? 'border-danger-100 bg-danger-50 text-danger-700'
                            : 'border-warning-100 bg-warning-50 text-warning-700'
                    )}
                >
                    {parts ? (
                        <>
                            <span className="text-caption font-medium capitalize">
                                {parts.weekday}
                            </span>
                            <span className="text-h3 font-semibold tabular-nums">{parts.day}</span>
                            <span className="text-caption font-medium capitalize">
                                {parts.month}
                            </span>
                        </>
                    ) : (
                        <span className="text-caption">{row.meeting_date}</span>
                    )}
                </div>
                <div className="flex min-w-0 flex-col gap-0.5">
                    <div className="flex min-w-0 items-center gap-2">
                        <span className="truncate text-body font-semibold text-neutral-900">
                            {row.title || t('cancelled.untitled')}
                        </span>
                        <span className="shrink-0">
                            <StatusChip
                                text={
                                    row.past
                                        ? t('cancelled.badge.missed')
                                        : t('cancelled.badge.upcoming')
                                }
                                textSize="text-caption"
                                status={row.past ? 'DANGER' : 'WARNING'}
                                showIcon={false}
                            />
                        </span>
                    </div>
                    <span className="truncate text-caption text-neutral-600">
                        {[formatTimeRange(row.start_time, row.last_entry_time), teachers]
                            .filter(Boolean)
                            .join(' · ')}
                    </span>
                    {batches && (
                        <span className="truncate text-caption text-neutral-500" title={batches}>
                            {batches}
                        </span>
                    )}
                    {when && (
                        <span className="flex items-center gap-1 text-caption text-neutral-500">
                            <ClockCounterClockwise size={12} aria-hidden />
                            {t('cancelled.cancelledOn', { when })}
                        </span>
                    )}
                </div>
            </div>
            <div className="flex shrink-0 items-center gap-2 sm:justify-end" data-print-hide>
                <MyButton
                    type="button"
                    buttonType="secondary"
                    scale="medium"
                    onClick={onOpen}
                    aria-label={t('cancelled.open')}
                    title={t('cancelled.open')}
                >
                    <ArrowSquareOut size={16} />
                </MyButton>
                <MyButton type="button" buttonType="primary" scale="medium" onClick={onReschedule}>
                    {t('cancelled.reschedule')}
                </MyButton>
            </div>
        </li>
    );
}
