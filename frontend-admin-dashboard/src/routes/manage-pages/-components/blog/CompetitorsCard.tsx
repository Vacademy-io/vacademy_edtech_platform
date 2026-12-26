import { useState } from 'react';
import { formatDistanceToNow } from 'date-fns';
import { TrendDown, TrendUp, X } from '@phosphor-icons/react';
import type { CompetitionSummary } from '../../-services/blog-topics-api';

/**
 * Blog engine → a website's tab → Competitors: the competitors' websites the
 * engine reads every week (no AI credits), and what came out of it: how much
 * each one writes and which buyer posts, whether people search for it by name
 * (Google Trends), the topics two or more of them cover and your website does
 * not (picked first), and searched competitors' pricing and alternatives.
 */

export const MAX_COMPETITORS = 8;

const hostOf = (s: string): string | null => {
    const v = s.trim().toLowerCase();
    if (!v) return null;
    try {
        const host = new URL(v.includes('://') ? v : `https://${v}`).hostname.replace(/^www\./, '');
        return /^[a-z0-9-]+(\.[a-z0-9-]+)+$/.test(host) ? host : null;
    } catch {
        return null;
    }
};

const Trend = ({ trend }: { trend: string }) =>
    trend === 'rising' ? (
        <TrendUp className="inline size-3.5 text-success-600" aria-label="rising" />
    ) : trend === 'falling' ? (
        <TrendDown className="inline size-3.5 text-neutral-400" aria-label="falling" />
    ) : null;

interface CompetitorsCardProps {
    /** the competitors in the settings being edited */
    value: string[];
    onChange: (hosts: string[]) => void;
    summary?: CompetitionSummary | null;
    editable: boolean;
    /** the saved list differs from the one being edited */
    unsaved: boolean;
    websiteName?: string | null;
}

export const CompetitorsCard = ({
    value,
    onChange,
    summary,
    editable,
    unsaved,
    websiteName,
}: CompetitorsCardProps) => {
    const [text, setText] = useState('');
    const [error, setError] = useState<string | null>(null);
    const site = websiteName || 'your website';
    const found = value.length === 0 ? summary?.listed ?? [] : [];
    const read = summary?.read_at && !unsaved ? summary : null;

    const add = () => {
        const host = hostOf(text);
        if (!host) return setError('Enter a website, like competitor.com');
        if (value.includes(host)) return setError('Already in the list');
        if (value.length >= MAX_COMPETITORS)
            return setError(`Up to ${MAX_COMPETITORS} competitors`);
        onChange([...value, host]);
        setText('');
        setError(null);
    };

    return (
        <div className="space-y-4">
            <p className="text-sm text-neutral-600">
                Competitors&apos; websites the engine reads every week: what they write, and the
                topics they win buyers with that {site} has no post on yet. Those topics are picked
                first. No AI credits.
            </p>

            <div className="flex flex-wrap items-center gap-2">
                {value.map((h) => (
                    <span
                        key={h}
                        className="inline-flex items-center gap-1 rounded-full bg-neutral-100 px-2.5 py-1 text-sm text-neutral-800"
                    >
                        {h}
                        {editable && (
                            <button
                                type="button"
                                aria-label={`Remove ${h}`}
                                onClick={() => onChange(value.filter((x) => x !== h))}
                            >
                                <X className="size-3.5 text-neutral-500 hover:text-neutral-800" />
                            </button>
                        )}
                    </span>
                ))}
                {editable && value.length < MAX_COMPETITORS && (
                    <span className="inline-flex items-center gap-1">
                        <input
                            value={text}
                            onChange={(e) => {
                                setText(e.target.value);
                                setError(null);
                            }}
                            onKeyDown={(e) => {
                                if (e.key === 'Enter') {
                                    e.preventDefault();
                                    add();
                                }
                            }}
                            placeholder="competitor.com"
                            aria-label="Competitor website"
                            className="w-44 rounded-lg border border-neutral-300 px-2.5 py-1 text-sm"
                        />
                        <button
                            type="button"
                            onClick={add}
                            className="rounded-lg px-2 py-1 text-sm font-medium text-primary-600 hover:bg-primary-50"
                        >
                            Add
                        </button>
                    </span>
                )}
            </div>
            {error && <p className="text-sm text-rose-600">{error}</p>}
            {found.length > 0 && (
                <p className="text-xs text-neutral-500">
                    None added, so the engine reads the ones it found: {found.join(', ')}.{' '}
                    {editable && (
                        <button
                            type="button"
                            className="font-medium text-primary-600 hover:underline"
                            onClick={() => onChange(found.slice(0, MAX_COMPETITORS))}
                        >
                            Use these and edit
                        </button>
                    )}
                </p>
            )}
            {unsaved && (
                <p className="text-xs text-neutral-500">
                    Save settings to read these competitors (a minute or two).
                </p>
            )}

            {read && (
                <>
                    <div>
                        <p className="text-xs text-neutral-500">
                            Read{' '}
                            {formatDistanceToNow(new Date(read.read_at as string), {
                                addSuffix: true,
                            })}
                            . Read again every week.
                        </p>
                        <table className="mt-2 w-full text-left text-sm">
                            <thead className="text-xs text-neutral-500">
                                <tr>
                                    <th className="py-1 font-normal">Competitor</th>
                                    <th className="py-1 text-right font-normal">Blog posts</th>
                                    <th className="py-1 pl-3 font-normal">Buyer posts</th>
                                    <th className="py-1 font-normal">Searched by name on Google</th>
                                </tr>
                            </thead>
                            <tbody>
                                {read.competitors.map((c) => (
                                    <tr
                                        key={c.host}
                                        className="border-t border-neutral-100 align-top text-neutral-700"
                                    >
                                        <td className="py-1.5 pr-2 font-medium text-neutral-800">
                                            {c.host}
                                        </td>
                                        <td className="py-1.5 text-right">
                                            {c.ok ? c.posts.toLocaleString() : '—'}
                                        </td>
                                        <td className="py-1.5 pl-3 text-xs text-neutral-600">
                                            {!c.ok
                                                ? 'Could not read its website'
                                                : Object.entries(c.types)
                                                      .map(([k, n]) => `${n} ${k}`)
                                                      .join(', ') || '—'}
                                        </td>
                                        <td className="py-1.5 text-xs">
                                            {c.search ? (
                                                <span
                                                    className={
                                                        c.search.searched
                                                            ? 'text-neutral-800'
                                                            : 'text-neutral-500'
                                                    }
                                                >
                                                    {c.search.searched ? 'Yes' : 'Barely'}{' '}
                                                    <Trend trend={c.search.trend} />
                                                </span>
                                            ) : (
                                                <span className="text-neutral-400">—</span>
                                            )}
                                        </td>
                                    </tr>
                                ))}
                            </tbody>
                        </table>
                        {read.own_search && (
                            <p className="mt-1 text-xs text-neutral-500">
                                {site}:{' '}
                                {read.own_search.searched
                                    ? 'searched by name'
                                    : 'barely searched by name yet'}{' '}
                                (Google Trends, same comparison).
                            </p>
                        )}
                    </div>

                    <div>
                        <p className="text-sm font-medium text-neutral-800">
                            Topics they cover and {site} does not (picked first)
                        </p>
                        {read.gaps.length ? (
                            <ul className="mt-1.5 space-y-1">
                                {read.gaps.map((g) => (
                                    <li key={g.title} className="text-sm text-neutral-700">
                                        {g.title.charAt(0).toUpperCase() + g.title.slice(1)}
                                        <span className="text-xs text-neutral-500">
                                            {' '}
                                            · {g.hosts.join(', ')}
                                        </span>
                                    </li>
                                ))}
                            </ul>
                        ) : (
                            <p className="mt-1 text-sm text-neutral-500">
                                Every topic two or more of them write about already has a post on{' '}
                                {site}.
                            </p>
                        )}
                    </div>

                    {read.brand_topics.length > 0 && (
                        <div>
                            <p className="text-sm font-medium text-neutral-800">
                                Competitors people search for: posts to win those buyers
                            </p>
                            <p className="mt-1 text-sm text-neutral-700">
                                {read.brand_topics.map((b) => b.text).join(' · ')}
                            </p>
                            <p className="mt-1 text-xs text-neutral-500">
                                Written fairly, with facts and sources only, and {site} as one of
                                the options.
                            </p>
                        </div>
                    )}
                </>
            )}
        </div>
    );
};
