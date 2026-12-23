import { useState } from 'react';
import { format } from 'date-fns';
import { ArrowSquareOut, ChartBar } from '@phosphor-icons/react';
import type { EngineTraffic } from '../../-services/blog-topics-api';

/**
 * Blog engine → Results: the readers the engine's posts brought in the last
 * 30 days, counted by the pages showing them (once per browser a day), how
 * many came from a search engine, Google Search clicks when Search Console is
 * connected, readers per day and the busiest posts. What the engine is worth,
 * in numbers.
 */

const fmt = (n: number) => n.toLocaleString('en-IN');

const Stat = ({ label, value, hint }: { label: string; value: string; hint?: string }) => (
    <div className="rounded-lg bg-neutral-50 px-3 py-2.5">
        <p className="text-xs text-neutral-500">{label}</p>
        <p className="mt-0.5 text-xl font-semibold tabular-nums text-neutral-900">{value}</p>
        {hint && <p className="text-xs text-neutral-500">{hint}</p>}
    </div>
);

/** Readers per day: one bar a day (days with none are shown as no bar), hover for the number. */
const DailyBars = ({ daily, days }: { daily: EngineTraffic['daily']; days: number }) => {
    const [hover, setHover] = useState<number | null>(null);
    const byDay = new Map(daily.map((d) => [d.day, d.visitors]));
    const today = new Date();
    const series = Array.from({ length: days }, (_, i) => {
        const d = new Date(today);
        d.setDate(today.getDate() - (days - 1 - i));
        const key = format(d, 'yyyy-MM-dd');
        return { key, date: d, visitors: byDay.get(key) ?? 0 };
    });
    const max = Math.max(1, ...series.map((s) => s.visitors));
    const shown = hover !== null ? series[hover] : null;
    return (
        <div>
            <div className="flex items-baseline justify-between">
                <p className="text-xs font-medium text-neutral-600">Readers per day</p>
                <p className="text-xs tabular-nums text-neutral-500" aria-live="polite">
                    {shown
                        ? `${format(shown.date, 'EEE d MMM')}: ${fmt(shown.visitors)} readers`
                        : `Most in a day: ${fmt(max)}`}
                </p>
            </div>
            <div
                className="mt-2 flex h-24 items-end gap-[2px] border-b border-neutral-200"
                role="img"
                aria-label={`Readers per day for the last ${days} days, most in a day ${max}`}
                onMouseLeave={() => setHover(null)}
            >
                {series.map((s, i) => (
                    <div
                        key={s.key}
                        className="flex h-full flex-1 items-end"
                        onMouseEnter={() => setHover(i)}
                        title={`${format(s.date, 'd MMM')}: ${s.visitors} readers`}
                    >
                        {s.visitors > 0 && (
                            <div
                                className={
                                    hover === i
                                        ? 'w-full rounded-t bg-primary-600'
                                        : 'w-full rounded-t bg-primary-400'
                                }
                                style={{ height: `${Math.max(4, (s.visitors / max) * 100)}%` }}
                            />
                        )}
                    </div>
                ))}
            </div>
            <div className="mt-1 flex justify-between text-[11px] text-neutral-400">
                <span>{format(series[0]?.date ?? today, 'd MMM')}</span>
                <span>Today</span>
            </div>
        </div>
    );
};

export const TrafficCard = ({
    traffic,
    isWebsite,
}: {
    traffic: EngineTraffic;
    isWebsite: boolean;
}) => {
    const searchShare = traffic.visitors
        ? Math.round((100 * traffic.from_search) / traffic.visitors)
        : 0;
    const none = traffic.visitors === 0;
    return (
        <section className="rounded-xl border border-neutral-200 bg-white p-4">
            <p className="flex items-center gap-2 text-sm font-semibold text-neutral-800">
                <ChartBar className="size-4 text-primary-500" /> Results: readers from these posts
            </p>
            <p className="mt-0.5 text-xs text-neutral-500">
                Last {traffic.days} days. A reader is one browser a day, counted on the page showing
                the post.
            </p>

            <div className="mt-3 grid grid-cols-2 gap-2 sm:grid-cols-4">
                <Stat
                    label="Readers"
                    value={fmt(traffic.visitors)}
                    hint={`${fmt(traffic.visitors_7d)} in the last 7 days`}
                />
                <Stat
                    label="From Google and other search"
                    value={fmt(traffic.from_search)}
                    hint={traffic.visitors ? `${searchShare}% of readers` : undefined}
                />
                <Stat label="Posts live" value={fmt(traffic.posts_live)} />
                {traffic.google_clicks !== null && traffic.google_clicks !== undefined ? (
                    <Stat
                        label="Google Search clicks"
                        value={fmt(traffic.google_clicks)}
                        hint={`shown ${fmt(traffic.google_impressions ?? 0)} times`}
                    />
                ) : (
                    <Stat
                        label="Page opens"
                        value={fmt(traffic.views)}
                        hint="including repeat visits"
                    />
                )}
            </div>

            {none ? (
                <p className="mt-3 text-sm text-neutral-500">
                    {traffic.posts_live
                        ? isWebsite
                            ? 'No readers counted yet. New posts take a few days to show up on Google. If this stays at 0, check that your website added the reader counter from the setup code.'
                            : 'No readers counted yet. New posts take a few days to show up on Google.'
                        : 'Readers show here once the engine’s posts are published.'}
                </p>
            ) : (
                <div className="mt-4 grid gap-5 lg:grid-cols-2">
                    <DailyBars daily={traffic.daily} days={traffic.days} />
                    <div>
                        <p className="text-xs font-medium text-neutral-600">
                            Posts bringing the most readers
                        </p>
                        <table className="mt-1 w-full text-left text-sm">
                            <thead className="text-xs text-neutral-500">
                                <tr>
                                    <th className="py-1 font-normal">Post</th>
                                    <th className="py-1 text-right font-normal">Readers</th>
                                    <th className="py-1 text-right font-normal">From search</th>
                                </tr>
                            </thead>
                            <tbody>
                                {traffic.top
                                    .filter((p) => p.visitors > 0)
                                    .slice(0, 5)
                                    .map((p) => (
                                        <tr
                                            key={p.post_id}
                                            className="border-t border-neutral-100 text-neutral-700"
                                        >
                                            <td className="max-w-0 truncate py-1.5 pr-2">
                                                {p.url ? (
                                                    <a
                                                        href={p.url}
                                                        target="_blank"
                                                        rel="noreferrer"
                                                        className="hover:text-primary-600"
                                                    >
                                                        {p.title}{' '}
                                                        <ArrowSquareOut className="inline size-3" />
                                                    </a>
                                                ) : (
                                                    p.title
                                                )}
                                            </td>
                                            <td className="py-1.5 text-right tabular-nums">
                                                {fmt(p.visitors)}
                                            </td>
                                            <td className="py-1.5 text-right tabular-nums">
                                                {fmt(p.from_search)}
                                            </td>
                                        </tr>
                                    ))}
                            </tbody>
                        </table>
                    </div>
                </div>
            )}
        </section>
    );
};
