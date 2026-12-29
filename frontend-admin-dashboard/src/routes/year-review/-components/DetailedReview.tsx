import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { WarningCircle } from '@phosphor-icons/react';
import { clsx } from 'clsx';
import type { DetailBlock, Finding, ReviewDetail, ReviewTheme } from '../-services/year-review';
import { Chart } from './Charts';
import { DetailTable } from './DetailTable';

const HEADING = 'text-h3 font-semibold text-neutral-700';
const anchor = (chapter: string) => `review-${chapter}`;

function goTo(chapter: string) {
    const target = document.getElementById(anchor(chapter));
    const calm = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    target?.scrollIntoView({ behavior: calm ? 'auto' : 'smooth' });
    target?.focus({ preventScroll: true });
}

/** The long review: what needs attention, what went well, then a chapter for each part. */
export function DetailedReview({
    detail,
    period,
    theme,
}: {
    detail: ReviewDetail;
    period: string;
    theme: ReviewTheme;
}) {
    const { t } = useTranslation('yearReview');
    return (
        <>
            <header className="flex flex-col gap-6">
                <p className="text-body text-neutral-500">
                    {t('period', { school: theme.name, period })}
                </p>
                <div
                    className="rounded-xl p-6 md:p-10"
                    // The institute's own colours, from its record.
                    style={{ backgroundColor: theme.bg, color: theme.fg }}
                >
                    <h2 className="max-w-3xl text-h1 font-semibold text-inherit">{detail.title}</h2>
                    <p className="mt-3 max-w-prose text-subtitle text-inherit">{detail.lead}</p>
                </div>
            </header>
            <div className="grid grid-cols-1 gap-x-10 gap-y-8 lg:grid-cols-2">
                <Findings title={t('detail.attention')} findings={detail.attention} />
                <Findings title={t('detail.good')} findings={detail.good} />
            </div>
            <div className="flex flex-col gap-6 2xl:flex-row 2xl:items-start 2xl:gap-8">
                <ChapterList detail={detail} />
                <div className="flex min-w-0 flex-1 flex-col gap-12">
                    {detail.chapters.map((chapter) => (
                        <section
                            key={chapter.id}
                            id={anchor(chapter.id)}
                            tabIndex={-1}
                            className="scroll-mt-36 focus:outline-none 2xl:scroll-mt-24"
                        >
                            <h2 className={HEADING}>{chapter.title}</h2>
                            {chapter.text && (
                                <p className="mt-1 max-w-prose text-subtitle text-neutral-600">
                                    {chapter.text}
                                </p>
                            )}
                            <div className="mt-5 flex flex-col gap-5">
                                {chapter.blocks.map((block, index) => (
                                    <Block key={index} block={block} color={theme.chart} />
                                ))}
                            </div>
                        </section>
                    ))}
                </div>
            </div>
        </>
    );
}

function Findings({ title, findings }: { title: string; findings: Finding[] }) {
    return (
        <section>
            <h2 className={HEADING}>{title}</h2>
            <ul className="mt-3 divide-y divide-neutral-200 border-y border-neutral-200">
                {findings.map((finding) => (
                    <li key={finding.text}>
                        <button
                            type="button"
                            onClick={() => goTo(finding.chapter)}
                            className="group flex w-full flex-col gap-x-4 rounded-sm py-3 text-start focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring sm:flex-row sm:items-baseline"
                        >
                            <strong className="shrink-0 text-h3 font-semibold text-neutral-700 sm:w-28">
                                {finding.value}
                            </strong>
                            <span className="text-body text-neutral-600 underline-offset-4 group-hover:underline">
                                {finding.text}
                            </span>
                        </button>
                    </li>
                ))}
            </ul>
        </section>
    );
}

/** Beside the chapters where there is room, else a strip that stays above them. */
function ChapterList({ detail }: { detail: ReviewDetail }) {
    const { t } = useTranslation('yearReview');
    const [current, setCurrent] = useState<string | null>(null);
    const strip = useRef<HTMLElement>(null);

    useEffect(() => {
        const nav = strip.current;
        const button = nav?.querySelector<HTMLElement>('[aria-current]');
        // Only the strip moves: scrollIntoView would move the page too.
        if (nav && button) nav.scrollTo({ left: button.offsetLeft - nav.clientWidth / 3 });
    }, [current]);

    useEffect(() => {
        if (typeof IntersectionObserver === 'undefined') return;
        // The chapter that crosses a line a quarter down the window is the one being read.
        const observer = new IntersectionObserver(
            (entries) => {
                const reading = entries.find((entry) => entry.isIntersecting);
                if (reading) setCurrent(reading.target.id);
            },
            { rootMargin: '-25% 0px -74% 0px' }
        );
        detail.chapters.forEach(({ id }) => {
            const chapter = document.getElementById(anchor(id));
            if (chapter) observer.observe(chapter);
        });
        return () => observer.disconnect();
    }, [detail]);

    return (
        <nav
            ref={strip}
            aria-label={t('detail.chapters')}
            className="no-scrollbar sticky top-12 z-10 flex gap-1 overflow-x-auto border-b border-neutral-200 bg-background py-2 2xl:top-24 2xl:w-44 2xl:shrink-0 2xl:flex-col 2xl:overflow-visible 2xl:border-0 2xl:py-0"
        >
            {detail.chapters.map(({ id, nav }) => (
                <button
                    key={id}
                    type="button"
                    onClick={() => goTo(id)}
                    aria-current={current === anchor(id) ? 'true' : undefined}
                    // Not cn(): it would drop the size for the colour.
                    className={clsx(
                        'shrink-0 rounded-md px-3 py-1.5 text-start text-body text-neutral-600 hover:bg-neutral-100 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-ring',
                        current === anchor(id) && 'bg-neutral-100 font-semibold text-neutral-700'
                    )}
                >
                    {nav}
                </button>
            ))}
        </nav>
    );
}

function Block({ block, color }: { block: DetailBlock; color: string }) {
    switch (block.kind) {
        case 'columns':
        case 'bars':
            return <Chart chart={block} color={color} labelled />;
        case 'table':
            return <DetailTable table={block} />;
        case 'pair':
            return (
                <div className="grid grid-cols-1 gap-5 lg:grid-cols-2">
                    {block.blocks.map((inner, index) => (
                        <Block key={index} block={inner} color={color} />
                    ))}
                </div>
            );
        case 'note':
            return <p className="max-w-prose text-body text-neutral-600">{block.text}</p>;
        case 'alert':
            return (
                <div className="flex gap-3 rounded-xl border border-danger-200 bg-danger-50 p-5">
                    <WarningCircle
                        aria-hidden="true"
                        weight="fill"
                        className="mt-0.5 size-5 shrink-0 text-danger-600"
                    />
                    <div>
                        <h3 className="text-subtitle font-semibold text-neutral-700">
                            {block.title}
                        </h3>
                        <p className="mt-1 max-w-prose text-body text-neutral-600">{block.text}</p>
                    </div>
                </div>
            );
        case 'list':
            return (
                <ul className="flex max-w-prose list-disc flex-col gap-1.5 ps-5 text-body text-neutral-600">
                    {block.items.map((item) => (
                        <li key={item}>{item}</li>
                    ))}
                </ul>
            );
        case 'timeline':
            return (
                <ol className="divide-y divide-neutral-200 border-y border-neutral-200">
                    {block.items.map((item) => (
                        <li
                            key={item.date + item.title}
                            className="flex flex-col gap-x-6 gap-y-1 py-3 text-body text-neutral-600 sm:flex-row"
                        >
                            <span className="shrink-0 font-semibold text-neutral-700 sm:w-28">
                                {item.date}
                            </span>
                            <p className="max-w-prose">
                                <span className="font-semibold text-neutral-700">{item.title}</span>{' '}
                                {item.text}{' '}
                                {item.link && (
                                    <a
                                        href={item.link.url}
                                        target="_blank"
                                        rel="noopener noreferrer"
                                        className="underline underline-offset-4"
                                    >
                                        {item.link.label}
                                    </a>
                                )}
                            </p>
                        </li>
                    ))}
                </ol>
            );
        case 'plan':
            return (
                <ol className="divide-y divide-neutral-200 border-y border-neutral-200">
                    {block.items.map((item, index) => (
                        <li key={item.title} className="flex gap-4 py-4">
                            <span className="w-5 shrink-0 text-title font-semibold text-neutral-500">
                                {index + 1}
                            </span>
                            <div className="flex min-w-0 flex-1 flex-col gap-x-6 gap-y-2 sm:flex-row sm:justify-between">
                                <div className="max-w-prose">
                                    <h3 className="text-subtitle font-semibold text-neutral-700">
                                        {item.title}
                                    </h3>
                                    <p className="text-body text-neutral-600">{item.text}</p>
                                </div>
                                <p className="shrink-0 text-caption text-neutral-500 sm:w-40 sm:text-end">
                                    <strong className="me-1.5 text-title font-semibold text-neutral-700 sm:me-0 sm:block">
                                        {item.value}
                                    </strong>
                                    {item.unit}
                                </p>
                            </div>
                        </li>
                    ))}
                </ol>
            );
        default:
            // A block this version of the app does not know yet.
            return null;
    }
}
