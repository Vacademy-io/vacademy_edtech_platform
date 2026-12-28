import { useState } from 'react';
import { Card } from '@/components/ui/card';
import { Tooltip, TooltipContent, TooltipProvider, TooltipTrigger } from '@/components/ui/tooltip';
import { formatCount, type ReviewChart } from '../-services/year-review';

/** More labels than this are cut to one letter where the chart is narrow: the months. */
const SHORT_LABELS = 7;
/** Of more labels than this only every third is written: the hours of the day. */
const SPARSE_LABELS = 12;

/** One of the review's charts, in the institute's own colour. */
export function Chart({ chart, color }: { chart: ReviewChart; color: string }) {
    return (
        <Card className="min-w-0 rounded-xl p-5 shadow-none">
            <h3 className="text-subtitle font-semibold text-neutral-700">{chart.title}</h3>
            {chart.note && <p className="text-caption text-neutral-500">{chart.note}</p>}
            {chart.kind === 'bars' ? (
                <Bars chart={chart} color={color} />
            ) : (
                <Columns chart={chart} color={color} />
            )}
        </Card>
    );
}

function Columns({ chart, color }: { chart: ReviewChart; color: string }) {
    const most = Math.max(1, ...chart.data.map(([, value]) => value));
    // Which column's tooltip is open. By itself a tooltip does not open for a tap on a phone.
    const [open, setOpen] = useState<string | null>(null);
    return (
        <TooltipProvider delayDuration={0} disableHoverableContent>
            <div className="mt-5 flex h-44 border-b border-neutral-300">
                {chart.data.map(([label, value]) => (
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
                                aria-label={`${label}: ${formatCount(value)} ${chart.unit ?? ''}`}
                                onClick={(event) => {
                                    // Or the trigger closes what the tap opens.
                                    event.preventDefault();
                                    setOpen(label);
                                }}
                                className="group flex min-w-0 flex-1 flex-col items-center justify-end rounded-sm focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                            >
                                {value > 0 && (value === most || chart.mark?.includes(label)) && (
                                    <span className="mb-1 text-caption font-semibold text-neutral-700">
                                        {formatCount(value)}
                                    </span>
                                )}
                                <span
                                    className="block w-3/4 max-w-6 rounded-t transition-opacity group-hover:opacity-80"
                                    // The height is the value, the colour is the institute's.
                                    style={{
                                        height:
                                            value > 0
                                                ? `${Math.max(1.5, (value / most) * 85)}%`
                                                : 0,
                                        backgroundColor: color,
                                    }}
                                />
                            </div>
                        </TooltipTrigger>
                        <TooltipContent className="bg-neutral-800 text-white">
                            <span className="font-semibold">{formatCount(value)}</span>{' '}
                            {[chart.unit, label].filter(Boolean).join(', ')}
                        </TooltipContent>
                    </Tooltip>
                ))}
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

function AxisLabel({ label, index, of }: { label: string; index: number; of: number }) {
    if (of > SPARSE_LABELS) return index % 3 === 0 ? label : null;
    if (of <= SHORT_LABELS) return label;
    return (
        <>
            <span className="xl:hidden">{label.slice(0, 1)}</span>
            <span className="hidden xl:inline">{label}</span>
        </>
    );
}

function Bars({ chart, color }: { chart: ReviewChart; color: string }) {
    const most = Math.max(1, ...chart.data.map(([, value]) => value));
    return (
        <ul className="mt-4 flex flex-col gap-3.5">
            {chart.data.map(([label, value]) => (
                <li key={label}>
                    <div className="flex justify-between gap-3 text-body text-neutral-700">
                        <span className="min-w-0 break-words">{label}</span>
                        <span className="font-semibold">{formatCount(value)}</span>
                    </div>
                    <div
                        className="mt-1 h-2 rounded-e"
                        // The width is the value, the colour is the institute's.
                        style={{ width: `${(value / most) * 100}%`, backgroundColor: color }}
                    />
                </li>
            ))}
        </ul>
    );
}
