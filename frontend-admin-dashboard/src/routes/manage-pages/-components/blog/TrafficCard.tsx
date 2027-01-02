import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { format } from 'date-fns';
import { ArrowSquareOut } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { Tooltip, TooltipContent, TooltipProvider, TooltipTrigger } from '@/components/ui/tooltip';
import {
    getEngineTraffic,
    TRAFFIC_PERIODS,
    type EngineTraffic,
} from '../../-services/blog-topics-api';
import { SectionCard } from '@/components/design-system/section-card';
import { Segmented } from '@/components/design-system/segmented';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import {
    Table,
    TableBody,
    TableCell,
    TableHead,
    TableHeader,
    TableRow,
} from '@/components/ui/table';

/**
 * Blog engine → Results: the readers the engine's posts brought, counted by
 * the pages showing them (once per browser a day), how many came from a
 * search engine, Google Search clicks when Search Console is connected,
 * readers per day and the busiest posts. Filter by period (7 days to 12
 * months) and by post; each period is compared with the one before it.
 */

const fmt = (n: number) => n.toLocaleString('en-IN');
const DEFAULT_DAYS = 30;
const ALL = 'all';

export const periodLabel = (days: number) => (days === 365 ? '12 months' : `${days} days`);

/** "up 40% on the 30 days before", "first readers…": how this period compares with the one before. */
export const changeText = (now: number, before: number | undefined, days: number) => {
    if (before === undefined) return null;
    const period = periodLabel(days);
    if (before === 0) return now > 0 ? `none in the ${period} before` : null;
    const pct = Math.round((100 * (now - before)) / before);
    if (pct === 0) return `same as the ${period} before`;
    return `${pct > 0 ? 'up' : 'down'} ${Math.abs(pct)}% on the ${period} before (${fmt(before)})`;
};

/** One sentence that says what the numbers mean. */
export const summaryText = (t: EngineTraffic, postTitle: string | null) => {
    const period = periodLabel(t.days);
    const who = postTitle ? `“${postTitle}”` : 'Your posts';
    const parts = [
        `${who} brought ${fmt(t.visitors)} reader${t.visitors === 1 ? '' : 's'} in the last ${period}`,
    ];
    const change = changeText(t.visitors, t.previous?.visitors, t.days);
    if (change) parts[0] += `, ${change}`;
    parts[0] += '.';
    if (t.visitors) {
        parts.push(
            t.from_search
                ? `${fmt(t.from_search)} came from Google and other search engines (${Math.round((100 * t.from_search) / t.visitors)}%), the readers SEO brings.`
                : 'None came from Google yet: they opened a link directly (shared, emailed or your own team). New posts usually start showing on Google after 1 to 3 weeks.'
        );
    }
    const top = t.top.find((p) => p.visitors > 0);
    if (!postTitle && top && t.top.filter((p) => p.visitors > 0).length > 1) {
        parts.push(`Most read: “${top.title}” (${fmt(top.visitors)}).`);
    }
    return parts.join(' ');
};

/** Readers per day (per week over 12 months): no bar on a day with none, hover for the number. */
const ReaderBars = ({ daily, days }: { daily: EngineTraffic['daily']; days: number }) => {
    const [hover, setHover] = useState<number | null>(null);
    const byDay = new Map(daily.map((d) => [d.day, d.visitors]));
    const today = new Date();
    const perDay = Array.from({ length: days }, (_, i) => {
        const d = new Date(today);
        d.setDate(today.getDate() - (days - 1 - i));
        return { date: d, visitors: byDay.get(format(d, 'yyyy-MM-dd')) ?? 0 };
    });
    const weekly = days > 90;
    const series = weekly
        ? Array.from({ length: Math.ceil(perDay.length / 7) }, (_, w) => {
              const chunk = perDay.slice(w * 7, w * 7 + 7);
              return {
                  date: chunk[0]!.date,
                  end: chunk[chunk.length - 1]!.date,
                  visitors: chunk.reduce((n, d) => n + d.visitors, 0),
              };
          })
        : perDay.map((d) => ({ ...d, end: d.date }));
    const max = Math.max(1, ...series.map((s) => s.visitors));
    const label = (s: (typeof series)[number]) =>
        weekly
            ? `${format(s.date, 'd MMM')} – ${format(s.end, 'd MMM')}: ${fmt(s.visitors)} readers`
            : `${format(s.date, 'EEE d MMM')}: ${fmt(s.visitors)} readers`;
    const shown = hover !== null ? series[hover] : null;
    return (
        <div>
            <div className="flex items-baseline justify-between">
                <p className="text-caption font-medium text-neutral-600">
                    Readers per {weekly ? 'week' : 'day'}
                </p>
                <p className="text-caption tabular-nums text-neutral-600" aria-live="polite">
                    {shown ? label(shown) : `Most in a ${weekly ? 'week' : 'day'}: ${fmt(max)}`}
                </p>
            </div>
            <div
                className="mt-2 flex h-24 items-end gap-[2px] border-b border-neutral-200"
                role="img"
                aria-label={`Readers per ${weekly ? 'week' : 'day'} for the last ${periodLabel(days)}, most ${max}`}
                onMouseLeave={() => setHover(null)}
            >
                {series.map((s, i) => (
                    <div
                        key={s.date.toISOString()}
                        className="flex h-full flex-1 items-end"
                        onMouseEnter={() => setHover(i)}
                        title={label(s)}
                    >
                        {s.visitors > 0 && (
                            <div
                                className={cn(
                                    'w-full rounded-t-sm',
                                    hover === i ? 'bg-primary-600' : 'bg-mark'
                                )}
                                style={{ height: `${Math.max(4, (s.visitors / max) * 100)}%` }}
                            />
                        )}
                    </div>
                ))}
            </div>
            <div className="mt-1 flex justify-between text-2xs text-neutral-600">
                <span>{format(series[0]?.date ?? today, 'd MMM')}</span>
                <span>Today</span>
            </div>
        </div>
    );
};

/** A post title: up to two lines, the full title on hover. */
const PostTitle = ({ title, url }: { title: string; url: string | null }) => (
    <Tooltip>
        <TooltipTrigger asChild>
            {url ? (
                <a
                    href={url}
                    target="_blank"
                    rel="noreferrer"
                    className="line-clamp-2 hover:text-primary-600"
                >
                    {title} <ArrowSquareOut className="inline size-3" />
                </a>
            ) : (
                <span className="line-clamp-2">{title}</span>
            )}
        </TooltipTrigger>
        <TooltipContent className="max-w-xs">{title}</TooltipContent>
    </Tooltip>
);

export const TrafficCard = ({
    traffic: initial,
    isWebsite,
    engineId = null,
}: {
    traffic: EngineTraffic;
    isWebsite: boolean;
    engineId?: string | null;
}) => {
    const [days, setDays] = useState<number>(DEFAULT_DAYS);
    const [postId, setPostId] = useState<string>(ALL);
    const filtered = days !== initial.days || postId !== ALL;
    const query = useQuery({
        queryKey: ['blog-engine-traffic', engineId ?? 'own', days, postId],
        queryFn: () => getEngineTraffic(engineId, days, postId === ALL ? null : postId),
        enabled: filtered,
        placeholderData: (prev) => prev,
    });
    const traffic = filtered ? query.data ?? initial : initial;
    const loading = filtered && query.isFetching;
    const posts = initial.posts ?? [];
    const postTitle =
        postId === ALL ? null : posts.find((p) => p.post_id === postId)?.title ?? 'This post';

    const searchShare = traffic.visitors
        ? Math.round((100 * traffic.from_search) / traffic.visitors)
        : 0;
    const none = traffic.visitors === 0;
    const readersChange = changeText(traffic.visitors, traffic.previous?.visitors, traffic.days);
    const rows = traffic.top.filter((p) => p.visitors > 0).slice(0, 10);

    return (
        <TooltipProvider delayDuration={200}>
            <SectionCard
                title="Results: readers from these posts"
                description="A reader is one browser a day, counted on the page showing the post."
                actions={
                    <>
                        <Segmented<number>
                            label="Period"
                            size="small"
                            options={TRAFFIC_PERIODS.map((d) => ({
                                value: d,
                                label: periodLabel(d),
                            }))}
                            value={days}
                            onChange={setDays}
                        />
                        {posts.length > 1 && (
                            <Select value={postId} onValueChange={setPostId}>
                                <SelectTrigger
                                    className={cn(
                                        'h-8 w-56',
                                        postId !== ALL && 'border-primary-300 bg-primary-50'
                                    )}
                                    aria-label="Post"
                                >
                                    <SelectValue />
                                </SelectTrigger>
                                <SelectContent>
                                    <SelectItem value={ALL}>All posts</SelectItem>
                                    {posts.map((p) => (
                                        <SelectItem key={p.post_id} value={p.post_id}>
                                            <span
                                                className="line-clamp-1 max-w-72"
                                                title={p.title ?? ''}
                                            >
                                                {p.title || 'Untitled post'}
                                            </span>
                                        </SelectItem>
                                    ))}
                                </SelectContent>
                            </Select>
                        )}
                    </>
                }
            >
                <div
                    className={cn(
                        'flex flex-col gap-3 transition-opacity',
                        loading && 'opacity-60'
                    )}
                    aria-busy={loading}
                >
                    {!none && (
                        <p className="rounded-lg bg-neutral-50 px-3 py-2 text-body text-neutral-700">
                            {summaryText(traffic, postTitle)}
                        </p>
                    )}

                    <StatStrip columns={4} compact>
                        <Stat
                            label={`Readers · last ${periodLabel(traffic.days)}`}
                            value={fmt(traffic.visitors)}
                            hint={readersChange ?? `${fmt(traffic.visitors_7d)} in the last 7 days`}
                        />
                        <Stat
                            label="From Google and other search"
                            value={fmt(traffic.from_search)}
                            hint={
                                traffic.visitors
                                    ? `${searchShare}% of readers`
                                    : 'readers who clicked a search result'
                            }
                        />
                        {postId === ALL ? (
                            <Stat
                                label="Posts live"
                                value={fmt(traffic.posts_live)}
                                hint="published on the website"
                            />
                        ) : (
                            <Stat
                                label="Readers · last 7 days"
                                value={fmt(traffic.visitors_7d)}
                                hint="the most recent week"
                            />
                        )}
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
                    </StatStrip>

                    {none ? (
                        <p className="text-body text-neutral-600">
                            {filtered
                                ? `No readers in the last ${periodLabel(traffic.days)}${postTitle ? ' for this post' : ''}.`
                                : traffic.posts_live
                                  ? isWebsite
                                      ? 'No readers counted yet. New posts take a few days to show up on Google. If this stays at 0, check that your website added the reader counter from the setup code.'
                                      : 'No readers counted yet. New posts take a few days to show up on Google.'
                                  : 'Readers show here once the engine’s posts are published.'}
                        </p>
                    ) : (
                        <div className={cn('mt-1 grid gap-5', postId === ALL && 'lg:grid-cols-2')}>
                            <ReaderBars daily={traffic.daily} days={traffic.days} />
                            {postId === ALL && (
                                <div>
                                    <p className="text-caption font-medium text-neutral-600">
                                        Posts bringing the most readers
                                    </p>
                                    <Table compact flush className="mt-1">
                                        <TableHeader>
                                            <TableRow>
                                                <TableHead>Post</TableHead>
                                                <TableHead className="text-end">Readers</TableHead>
                                                <TableHead className="text-end">
                                                    From search
                                                </TableHead>
                                            </TableRow>
                                        </TableHeader>
                                        <TableBody>
                                            {rows.map((p) => (
                                                <TableRow key={p.post_id}>
                                                    <TableCell className="align-top">
                                                        <PostTitle
                                                            title={p.title || 'Untitled post'}
                                                            url={p.url}
                                                        />
                                                    </TableCell>
                                                    <TableCell className="text-end align-top">
                                                        {fmt(p.visitors)}
                                                    </TableCell>
                                                    <TableCell className="text-end align-top">
                                                        {fmt(p.from_search)}
                                                    </TableCell>
                                                </TableRow>
                                            ))}
                                        </TableBody>
                                    </Table>
                                </div>
                            )}
                        </div>
                    )}
                </div>
            </SectionCard>
        </TooltipProvider>
    );
};
