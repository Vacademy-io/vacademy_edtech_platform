import { useState } from 'react';
import { ArrowSquareOut, CaretDown, CaretUp, Info } from '@phosphor-icons/react';
import type { EvidenceItem, FindWhy, ResearchTrail } from '../../-services/blog-topics-api';
import { ResearchTrailView } from './EngineRunViews';
import { TopicWhy } from './TopicWhy';

/**
 * Why a topic will bring buyers, in what the research actually found: what
 * buyers type into Google, what people ask, who is on Google today, demand,
 * the page it leads to, competitors and the news. Only what has real data is
 * shown; the counts, every check and the runners-up are under Details.
 */

const Section = ({ title, children }: { title: string; children: React.ReactNode }) => (
    <div>
        <p className="text-xs font-semibold uppercase tracking-wide text-neutral-500">{title}</p>
        <div className="mt-1">{children}</div>
    </div>
);

const Linked = ({ item }: { item: EvidenceItem }) =>
    item.url ? (
        <a
            href={item.url}
            target="_blank"
            rel="noreferrer"
            className="text-neutral-800 hover:text-primary-600"
        >
            {item.text} <ArrowSquareOut className="inline size-3 text-neutral-400" />
        </a>
    ) : (
        <span className="text-neutral-800">{item.text}</span>
    );

const NO_DATA = /no search volume data|not measured/i;

export const TopicInsights = ({
    trail,
    why,
}: {
    trail?: ResearchTrail | null;
    why?: FindWhy | null;
}) => {
    const [details, setDetails] = useState(false);
    if (!trail && !why)
        return <p className="text-xs text-neutral-500">The research was not saved for this run.</p>;
    const ev = trail?.evidence ?? {};
    const searches = ev.searches ?? [];
    const questions = ev.questions ?? [];
    const news = ev.news ?? [];
    const rivals = trail?.competitors_covering?.length
        ? trail.competitors_covering
        : (ev.competitors ?? []).map((c) => c.where || c.text);
    const check = (key: string) => trail?.checks.find((c) => c.key === key)?.result || null;
    const demand = [check('volume'), check('momentum')].filter(
        (x): x is string => !!x && !NO_DATA.test(x)
    );
    const difficulty = check('winnability');
    const google = (trail?.top_results ?? []).slice(0, 3);
    const headline = why?.reasons?.[0];
    const realItems = searches.length + questions.length + news.length;
    const summary =
        trail?.summary ??
        (trail
            ? `Compared ${trail.considered} topics; checked ${trail.posts_checked} existing posts so it is not a repeat.`
            : null);

    return (
        <div className="space-y-3.5">
            {headline && (
                <p className="text-sm text-neutral-800">
                    <span className="font-semibold">Why this topic: </span>
                    {headline}.
                </p>
            )}

            {searches.length > 0 && (
                <Section title="What buyers type into Google">
                    <div className="flex flex-wrap gap-1.5">
                        {searches.map((s) => (
                            <span
                                key={s.text}
                                title={s.where}
                                className="rounded-full bg-neutral-100 px-2.5 py-0.5 text-sm text-neutral-800"
                            >
                                {s.text}
                            </span>
                        ))}
                    </div>
                </Section>
            )}

            {questions.length > 0 && (
                <Section title="What people ask">
                    <ul className="space-y-1 text-sm">
                        {questions.map((q) => (
                            <li key={q.text}>
                                <Linked item={q} />
                                {q.where && (
                                    <span className="text-xs text-neutral-500"> · {q.where}</span>
                                )}
                            </li>
                        ))}
                    </ul>
                </Section>
            )}

            {google.length > 0 && (
                <Section
                    title={`On Google today${trail?.keyword ? ` for “${trail.keyword}”` : ''}`}
                >
                    <p className="text-sm text-neutral-800">
                        {google
                            .map((g, i) => `#${g.position ?? i + 1} ${g.domain || g.title}`)
                            .join(' · ')}
                        {difficulty && <span className="text-neutral-500"> · {difficulty}</span>}
                    </p>
                </Section>
            )}

            {demand.length > 0 && (
                <Section title="Demand">
                    <p className="text-sm text-neutral-800">{demand.join(' · ')}</p>
                </Section>
            )}

            {trail?.target_page && (
                <Section title="Leads readers to">
                    <p className="text-sm text-neutral-800">
                        {trail.target_page}
                        {trail.fills_gap && (
                            <span className="text-neutral-500">
                                {' '}
                                · a selling page no post led to yet
                            </span>
                        )}
                    </p>
                </Section>
            )}

            {rivals.length > 0 && (
                <Section title="Competitors already writing about it">
                    <p className="text-sm text-neutral-800">
                        {Array.from(new Set(rivals)).join(', ')}
                    </p>
                </Section>
            )}

            {news.length > 0 && (
                <Section title="In the news">
                    <ul className="space-y-1 text-sm">
                        {news.map((n) => (
                            <li key={n.text}>
                                <Linked item={n} />
                                {n.where && (
                                    <span className="text-xs text-neutral-500"> · {n.where}</span>
                                )}
                            </li>
                        ))}
                    </ul>
                </Section>
            )}

            {trail && realItems <= 1 && (
                <p className="flex items-start gap-1.5 rounded-lg bg-amber-50 px-3 py-2 text-xs text-amber-900">
                    <Info className="mt-0.5 size-3.5 shrink-0" />
                    {realItems === 0
                        ? 'Little real evidence behind this topic: no search phrase or question was found for it.'
                        : 'Little real evidence behind this topic: one search phrase. Consider changing it.'}
                </p>
            )}

            <div className="flex flex-wrap items-center gap-x-3 gap-y-1 border-t border-neutral-100 pt-2">
                {summary && <p className="text-xs text-neutral-500">{summary}</p>}
                <button
                    type="button"
                    className="flex items-center gap-1 text-xs font-medium text-primary-600"
                    aria-expanded={details}
                    onClick={() => setDetails((v) => !v)}
                >
                    Details{' '}
                    {details ? <CaretUp className="size-3" /> : <CaretDown className="size-3" />}
                </button>
            </div>
            {details && (
                <div className="space-y-3 rounded-lg bg-neutral-50 p-3">
                    {trail && <ResearchTrailView trail={trail} />}
                    {why && <TopicWhy why={why} />}
                </div>
            )}
        </div>
    );
};
