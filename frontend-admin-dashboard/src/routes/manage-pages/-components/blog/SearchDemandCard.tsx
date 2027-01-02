import { useState } from 'react';
import { formatDistanceToNow } from 'date-fns';
import { ArrowClockwise, CheckCircle, CircleNotch, Copy, MagnifyingGlass } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import type { SearchConsoleSummary } from '../../-services/blog-topics-api';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';

/**
 * Blog engine → a website's tab: real search demand from Google.
 * - Google Search Console: the searches the website already shows up for, read
 *   with the platform's Google account once the website owner adds it as a user.
 *   Searches the site nearly ranks for are picked first.
 * - Google Trends: always on, compares interest between candidate topics.
 * Nothing here is estimated by AI.
 */

const ERRORS: Record<string, string> = {
    no_access: 'Google has not given access to this website yet. Add the address below, then check again.',
    unreachable: 'Google could not be reached. Try again in a few minutes.',
};

const errorText = (code: string | null) =>
    !code ? null : ERRORS[code] ?? 'Google did not answer as expected. Try again later.';

const fmt = (n: number) => n.toLocaleString('en-IN');

interface SearchDemandCardProps {
    summary: SearchConsoleSummary;
    host?: string | null;
    canManage: boolean;
    pending: boolean;
    onCheck: () => void;
}

export const SearchDemandCard = ({ summary, host, canManage, pending, onCheck }: SearchDemandCardProps) => {
    const [copied, setCopied] = useState(false);
    const when = summary.checked_at ? formatDistanceToNow(new Date(summary.checked_at), { addSuffix: true }) : null;
    const site = host || 'your website';

    const copy = async () => {
        if (!summary.email) return;
        await navigator.clipboard?.writeText(summary.email);
        setCopied(true);
        setTimeout(() => setCopied(false), 2000);
    };

    return (
        <section className="rounded-xl border border-neutral-200 bg-white p-4">
            <div className="flex flex-wrap items-start justify-between gap-3">
                <div>
                    <p className="flex items-center gap-2 text-sm font-semibold text-neutral-800">
                        <MagnifyingGlass className="size-4 text-primary-500" /> Search demand from Google
                    </p>
                    <p className="mt-0.5 text-xs text-neutral-500">
                        Real numbers from Google, never guessed. Google Trends compares interest between topics on
                        every run.
                        {summary.connected
                            ? ' Search Console adds the searches your website already shows up for.'
                            : ' Connect Search Console to add the searches your website already shows up for.'}
                    </p>
                </div>
                {canManage && summary.configured && (
                    <MyButton buttonType="secondary" scale="small" disable={pending} onClick={onCheck}>
                        {pending ? <CircleNotch className="size-4 animate-spin" /> : <ArrowClockwise className="size-4" />}
                        {pending ? 'Checking…' : summary.connected ? 'Read again' : 'Check connection'}
                    </MyButton>
                )}
            </div>

            <div className="mt-3 flex flex-wrap gap-2 text-xs">
                <span className="inline-flex items-center gap-1 rounded-full bg-success-50 px-2 py-0.5 text-success-700">
                    <CheckCircle className="size-3.5" /> Google Trends: on
                </span>
                <span
                    className={
                        summary.connected
                            ? 'inline-flex items-center gap-1 rounded-full bg-success-50 px-2 py-0.5 text-success-700'
                            : 'inline-flex items-center gap-1 rounded-full bg-neutral-100 px-2 py-0.5 text-neutral-600'
                    }
                >
                    {summary.connected && <CheckCircle className="size-3.5" />}
                    Search Console: {summary.connected ? 'connected' : summary.configured ? 'not connected' : 'not available yet'}
                </span>
            </div>

            {!summary.configured && (
                <p className="mt-3 text-xs text-neutral-500">
                    Search Console is not set up on this platform yet. Topics still use Google Trends and Google&apos;s
                    own suggestions.
                </p>
            )}

            {summary.configured && !summary.connected && (
                <div className="mt-3 rounded-lg bg-neutral-50 p-3 text-xs text-neutral-700">
                    {errorText(summary.error) && <p className="mb-2 text-warning-700">{errorText(summary.error)}</p>}
                    <p className="font-medium text-neutral-800">Connect in 1 minute (whoever manages {site} on Google):</p>
                    <ol className="mt-1 list-decimal space-y-0.5 pl-4">
                        <li>
                            Open <span className="font-medium">Google Search Console</span> and choose {site}.
                        </li>
                        <li>
                            Go to <span className="font-medium">Settings → Users and permissions → Add user</span>.
                        </li>
                        <li>
                            Paste this address, choose <span className="font-medium">Restricted</span>, and save:
                            {summary.email && (
                                <span className="mt-1 flex items-center gap-2">
                                    <code className="rounded bg-white px-1.5 py-0.5 text-[11px] text-neutral-800 ring-1 ring-neutral-200">
                                        {summary.email}
                                    </code>
                                    <button
                                        type="button"
                                        onClick={copy}
                                        className="inline-flex items-center gap-1 text-primary-600 hover:underline"
                                    >
                                        <Copy className="size-3.5" /> {copied ? 'Copied' : 'Copy'}
                                    </button>
                                </span>
                            )}
                        </li>
                        <li>
                            Come back and press <span className="font-medium">Check connection</span>.
                        </li>
                    </ol>
                    <p className="mt-2 text-neutral-500">
                        Restricted means read-only: it can see search numbers, never change the website.
                    </p>
                </div>
            )}

            {summary.connected && (
                <div className="mt-3 space-y-3 text-xs">
                    <p className="text-neutral-500">
                        {summary.period
                            ? `${summary.period.start} to ${summary.period.end}`
                            : 'Last 28 days'}
                        {when ? ` · read ${when}` : ''}
                        {summary.totals
                            ? ` · ${fmt(summary.totals.searches)} searches, shown ${fmt(summary.totals.impressions)} times, ${fmt(summary.totals.clicks)} clicks`
                            : ''}
                    </p>
                    {summary.opportunities.length > 0 ? (
                        <div>
                            <p className="font-medium text-neutral-800">
                                Searches your website nearly ranks for (picked first)
                            </p>
                            <Table compact flush className="mt-1">
                                <TableHeader>
                                    <TableRow>
                                        <TableHead>Search</TableHead>
                                        <TableHead className="text-end">Shown</TableHead>
                                        <TableHead className="text-end">Clicks</TableHead>
                                        <TableHead className="text-end">Position</TableHead>
                                    </TableRow>
                                </TableHeader>
                                <TableBody>
                                    {summary.opportunities.map((q) => (
                                        <TableRow key={q.query}>
                                            <TableCell>{q.query}</TableCell>
                                            <TableCell className="text-end">{fmt(q.impressions)}</TableCell>
                                            <TableCell className="text-end">{fmt(q.clicks)}</TableCell>
                                            <TableCell className="text-end">{q.position}</TableCell>
                                        </TableRow>
                                    ))}
                                </TableBody>
                            </Table>
                        </div>
                    ) : (
                        <p className="text-neutral-500">
                            No searches where the website is close to page one yet. Topics still use Google Trends.
                        </p>
                    )}
                </div>
            )}
        </section>
    );
};
