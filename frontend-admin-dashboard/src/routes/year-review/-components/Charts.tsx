import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { clsx } from 'clsx';
import { Card } from '@/components/ui/card';
import { Tooltip, TooltipContent, TooltipProvider, TooltipTrigger } from '@/components/ui/tooltip';
import { cn } from '@/lib/utils';
import { formatCount, type ReviewChart } from '../-services/year-review';

/** More month names than this are cut to one letter where the chart is narrow. */
const SHORT_LABELS = 7;
/** Of more labels than this only every third is written: the hours of the day. */
const SPARSE_LABELS = 12;
const MONTH = /^[A-Z][a-z]{2}$/;

/** One of the review's charts, in the institute's own colour. */
export function Chart({
    chart,
    color,
    labelled = false,
}: {
    chart: ReviewChart;
    color: string;
    /** Every column has its value written on it, where there is room. */
    labelled?: boolean;
}) {
    return (
        <Card className="min-w-0 rounded-xl p-5 shadow-none">
            <h3 className="text-subtitle font-semibold text-neutral-700">{chart.title}</h3>
            {chart.note && <p className="text-caption text-neutral-500">{chart.note}</p>}
            {chart.kind === 'bars' ? (
                <Bars chart={chart} color={color} />
            ) : (
                <Columns chart={chart} color={color} labelled={labelled} />
            )}
        </Card>
    );
}

function written(value: number, { decimals, percent, suffix }: ReviewChart) {
    const number = decimals ? value.toFixed(decimals) : formatCount(value);
    return `${number}${percent ? '%' : suffix ?? ''}`;
}

/** "16k" on a column, where "16,240" would not fit. */
function brief(value: number, chart: ReviewChart) {
    return value >= 10_000 ? `${Math.round(value / 1000)}k` : written(value, chart);
}

function Columns({
    chart,
    color,
    labelled,
}: {
    chart: ReviewChart;
    color: string;
    labelled: boolean;
}) {
    const { t } = useTranslation('yearReview');
    const most = Math.max(...chart.data.map(([, value]) => value ?? 0)) || 1;
    // Which column's tooltip is open. By itself a tooltip does not open for a tap on a phone.
    const [open, setOpen] = useState<string | null>(null);
    const [, partName] = chart.legend ?? [];
    return (
        <TooltipProvider delayDuration={0} disableHoverableContent>
            {chart.legend && <Legend chart={chart} color={color} />}
            <div className="mt-5 flex h-44 border-b border-neutral-300">
                {chart.data.map(([label, value, extra]) => {
                    const part = typeof extra === 'number' ? extra : undefined;
                    const amount = value === null ? t('detail.tooFew') : written(value, chart);
                    const inside = part === undefined ? '' : `${formatCount(part)} ${partName}`;
                    return (
                        <Tooltip
                            key={label}
                            open={open === label}
                            onOpenChange={(opens) =>
                                setOpen((now) => (opens ? label : now === label ? null : now))
                            }
                        >
                            <TooltipTrigger asChild>
                                <div
                                    tabIndex={0}
                                    role="img"
                                    aria-label={[`${label}: ${amount} ${chart.unit ?? ''}`, inside]
                                        .filter(Boolean)
                                        .join(', ')}
                                    onClick={(event) => {
                                        // Or the trigger closes what the tap opens.
                                        event.preventDefault();
                                        setOpen(label);
                                    }}
                                    className="group flex min-w-0 flex-1 flex-col items-center justify-end rounded-sm focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                                >
                                    {value !== null && value > 0 && (
                                        <ColumnValue
                                            text={brief(value, chart)}
                                            always={value === most || !!chart.mark?.includes(label)}
                                            labelled={labelled}
                                        />
                                    )}
                                    <span
                                        className={cn(
                                            'flex w-3/4 max-w-6 flex-col justify-end overflow-hidden rounded-t transition-opacity group-hover:opacity-80',
                                            part !== undefined && 'bg-neutral-300'
                                        )}
                                        // The height is the value, the colour is the institute's.
                                        style={{
                                            height: value
                                                ? `${Math.max(1.5, (value / most) * 85)}%`
                                                : 0,
                                            backgroundColor: part === undefined ? color : undefined,
                                        }}
                                    >
                                        {part !== undefined && value ? (
                                            <span
                                                className={chart.warn ? 'bg-danger-500' : undefined}
                                                // The part of the value, in the same colours.
                                                style={{
                                                    height: `${(part / value) * 100}%`,
                                                    backgroundColor: chart.warn ? undefined : color,
                                                }}
                                            />
                                        ) : null}
                                    </span>
                                </div>
                            </TooltipTrigger>
                            <TooltipContent className="bg-neutral-800 text-white">
                                <span className="font-semibold">{amount}</span>{' '}
                                {[chart.unit, label].filter(Boolean).join(', ')}
                                {inside && <span className="block">{inside}</span>}
                            </TooltipContent>
                        </Tooltip>
                    );
                })}
            </div>
            <div className="flex pt-1.5" aria-hidden="true">
                {chart.data.map(([label], index) => (
                    <span
                        key={label}
                        className="flex min-w-0 flex-1 justify-center whitespace-nowrap text-caption text-neutral-500"
                    >
                        <AxisLabel label={label} index={index} of={chart.data.length} />
                    </span>
                ))}
            </div>
        </TooltipProvider>
    );
}

function ColumnValue({
    text,
    always,
    labelled,
}: {
    text: string;
    always: boolean;
    labelled: boolean;
}) {
    if (!always && !labelled) return null;
    return (
        <span
            // Not cn(): it takes the size and the colour for the same thing and drops the size.
            className={clsx(
                'mb-1 whitespace-nowrap text-caption text-neutral-700',
                always ? 'font-semibold' : 'hidden 2xl:block'
            )}
        >
            {text}
        </span>
    );
}

function Legend({ chart, color }: { chart: ReviewChart; color: string }) {
    const [rest, part] = chart.legend ?? [];
    return (
        <p className="mt-3 flex flex-wrap gap-x-4 gap-y-1 text-caption text-neutral-600">
            <span className="flex items-center gap-1.5">
                <span className="size-2.5 rounded-sm bg-neutral-300" />
                {rest}
            </span>
            <span className="flex items-center gap-1.5">
                <span
                    className={cn('size-2.5 rounded-sm', chart.warn && 'bg-danger-500')}
                    // The institute's own colour.
                    style={{ backgroundColor: chart.warn ? undefined : color }}
                />
                {part}
            </span>
        </p>
    );
}

function AxisLabel({ label, index, of }: { label: string; index: number; of: number }) {
    if (of > SPARSE_LABELS) return index % 3 === 0 ? label : null;
    if (of <= SHORT_LABELS || !MONTH.test(label)) return label;
    return (
        <>
            <span className="xl:hidden">{label.slice(0, 1)}</span>
            <span className="hidden xl:inline">{label}</span>
        </>
    );
}

function Bars({ chart, color }: { chart: ReviewChart; color: string }) {
    const most = Math.max(...chart.data.map(([, value]) => value ?? 0)) || 1;
    return (
        <ul className="mt-4 flex flex-col gap-3.5">
            {chart.data.map(([label, value, remark]) => (
                <li key={label}>
                    <div className="flex justify-between gap-3 text-body text-neutral-700">
                        <span className="min-w-0 break-words">{label}</span>
                        <span className="shrink-0 text-end">
                            <span className="font-semibold">{written(value ?? 0, chart)}</span>
                            {remark !== undefined && (
                                <span className="ms-1.5 text-caption text-neutral-500">
                                    {remark}
                                </span>
                            )}
                        </span>
                    </div>
                    <div
                        className="mt-1 h-2 rounded-e"
                        // The width is the value, the colour is the institute's.
                        style={{
                            width: `${((value ?? 0) / most) * 100}%`,
                            backgroundColor: color,
                        }}
                    />
                </li>
            ))}
        </ul>
    );
}
