import { useMemo, useState, type ReactNode } from 'react';
import { cn } from '@/lib/utils';
import { REPORT_COLORS, scoreColor } from './palette';
import { Stat, type StatTone } from '@/components/design-system/stat-strip';
import { Meter } from '@/components/design-system/meter';
import { JoinedContext } from '@/components/design-system/joined-context';

/**
 * Report building blocks in the style of the assessment AI report: a tagged block with a
 * headline and a one-line explanation, big coloured stat tiles, a hero banner with an
 * illustration, mastery pips and the Bloom pyramid.
 */

export const ReportBlock = ({
    tag,
    title,
    lede,
    action,
    children,
    className,
}: {
    tag: string;
    title: string;
    lede?: string;
    /** Not used for the heading any more; charts inside the block take it themselves. */
    brand?: string;
    action?: ReactNode;
    children: ReactNode;
    className?: string;
}) => (
    <section
        className={cn(
            'flex flex-col gap-3 rounded-xl border border-neutral-200 bg-card p-4 md:px-5',
            className
        )}
    >
        <header className="flex items-start justify-between gap-3">
            <div className="flex min-w-0 flex-col gap-0.5">
                <span className="text-caption text-neutral-600">{tag}</span>
                <h3 className="text-title text-neutral-900">{title}</h3>
                {lede && <p className="text-caption text-neutral-600">{lede}</p>}
            </div>
            {action}
        </header>
        {children}
    </section>
);

const TONE_OF: Record<string, StatTone> = {
    [REPORT_COLORS.good]: 'success',
    [REPORT_COLORS.warn]: 'warning',
    [REPORT_COLORS.bad]: 'danger',
};

/** One number of a report, inside a `StatStrip`. A colour only when it is good or bad news. */
export const StatTile = ({
    value,
    label,
    color,
}: {
    value: string | number;
    label: string;
    /** From `scoreColor`; any other colour is ignored. */
    color?: string;
}) => <Stat value={value} label={label} tone={color ? TONE_OF[color] : undefined} />;

/** Institute logo on a white tile; hides itself when the image cannot load. */
const HeroLogo = ({ url, name }: { url: string; name?: string | null }) => {
    const [ok, setOk] = useState(true);
    if (!ok) return null;
    return (
        <div className="flex items-center gap-2">
            <div className="flex h-10 items-center rounded-lg border border-neutral-200 bg-white px-2">
                <img
                    src={url}
                    alt=""
                    crossOrigin="anonymous"
                    className="h-7 w-auto max-w-[120px] object-contain"
                    onError={() => setOk(false)}
                />
            </div>
            {name && <span className="text-sm font-semibold text-neutral-700">{name}</span>}
        </div>
    );
};

/** The top of a report: the finding in words, and the one number behind it. */
export const ReportHero = ({
    logo,
    kicker,
    headline,
    subline,
    bigValue,
    bigSuffix,
    bigCaption,
    track,
    compact = false,
    children,
}: {
    /** Institute logo shown above the kicker. */
    logo?: { url?: string | null; name?: string | null } | null;
    kicker: string;
    headline: string;
    subline?: string;
    bigValue: string;
    bigSuffix?: string;
    bigCaption?: string;
    /** A thin progress track under the headline, e.g. "Better than 72% of the class". */
    track?: { value: number; left: ReactNode; right?: ReactNode } | null;
    compact?: boolean;
    /** The strip of numbers that belongs to the headline. */
    children?: ReactNode;
}) => (
    <section className="overflow-hidden rounded-xl border border-neutral-200 bg-card">
        <div className={cn('flex flex-col gap-4', compact ? 'p-4' : 'p-4 md:p-5')}>
            {logo?.url && <HeroLogo url={logo.url} name={logo.name} />}
            <div className="flex flex-wrap items-end justify-between gap-x-8 gap-y-3">
                <div className="flex min-w-0 flex-1 flex-col gap-0.5">
                    <span className="text-caption text-neutral-600">{kicker}</span>
                    <h2
                        className={cn(
                            'text-pretty text-neutral-900',
                            compact ? 'text-title' : 'text-h2'
                        )}
                    >
                        {headline}
                    </h2>
                    {subline && <p className="text-body text-neutral-600">{subline}</p>}
                </div>
                <div className="flex shrink-0 flex-col items-end">
                    <span className={cn('text-neutral-900', compact ? 'text-h1' : 'text-display')}>
                        {bigValue}
                        {bigSuffix && <span className="text-title">{bigSuffix}</span>}
                    </span>
                    {bigCaption && (
                        <span className="text-caption text-neutral-600">{bigCaption}</span>
                    )}
                </div>
            </div>
            {track && (
                <div className="flex flex-col gap-1.5">
                    <div className="flex justify-between gap-2 text-caption text-neutral-600">
                        <span>{track.left}</span>
                        {track.right && <span>{track.right}</span>}
                    </div>
                    <Meter value={track.value} />
                </div>
            )}
        </div>
        {children && (
            <div className="border-t border-neutral-200">
                <JoinedContext.Provider value>{children}</JoinedContext.Provider>
            </div>
        )}
    </section>
);

const MASTERY_STEPS: Record<string, number> = {
    beginner: 1,
    developing: 2,
    proficient: 3,
    expert: 4,
};

/** Four pips for Beginner, Developing, Proficient, Expert. */
export const MasteryPips = ({ level, brand }: { level?: string | null; brand: string }) => {
    const n = MASTERY_STEPS[(level ?? '').trim().toLowerCase()] ?? 0;
    if (n === 0) return null;
    return (
        <span className="inline-flex items-center gap-0.5" title={level ?? undefined}>
            {[1, 2, 3, 4].map((i) => (
                <span
                    key={i}
                    className="h-1.5 w-2.5 rounded-sm"
                    style={{ background: i <= n ? brand : REPORT_COLORS.line }}
                />
            ))}
        </span>
    );
};

export interface TopicRow {
    topic: string;
    accuracy: number | null;
    correct: number;
    questions: number;
    mastery_level?: string | null;
}

/** One column of topics (strengths or needs work) with accuracy bars and mastery pips. */
const TopicBar = ({ t, brand }: { t: TopicRow; brand: string }) => (
    <div className="flex flex-col gap-1">
        <div className="flex items-center justify-between gap-2 text-xs">
            <span className="truncate font-medium text-neutral-700" title={t.topic}>
                {t.topic}
            </span>
            <span className="flex shrink-0 items-center gap-1.5 text-neutral-500">
                {t.correct}/{t.questions}
                <MasteryPips level={t.mastery_level} brand={brand} />
            </span>
        </div>
        <div className="h-1.5 w-full rounded-full bg-neutral-100">
            <div
                className="h-full rounded-full"
                style={{
                    width: `${Math.max(3, Math.min(100, t.accuracy ?? 0))}%`,
                    background: scoreColor(t.accuracy),
                }}
            />
        </div>
    </div>
);

const PAGE = 50;

/**
 * One column of topics (strengths or needs work) with accuracy bars and mastery pips.
 * {@code expandable} adds "Show all": a searchable, scrollable list loaded 50 at a time.
 */
export const TopicColumn = ({
    title,
    icon,
    rows,
    brand,
    empty,
    max = 6,
    expandable = false,
}: {
    title: string;
    icon?: ReactNode;
    rows: TopicRow[];
    brand: string;
    empty: string;
    max?: number;
    expandable?: boolean;
}) => {
    const [open, setOpen] = useState(false);
    const [search, setSearch] = useState('');
    const [shown, setShown] = useState(PAGE);
    const filtered = useMemo(() => {
        const needle = search.trim().toLowerCase();
        return needle ? rows.filter((r) => r.topic.toLowerCase().includes(needle)) : rows;
    }, [rows, search]);
    const canExpand = expandable && rows.length > max;

    return (
        <div className="flex flex-col gap-2">
            <span className="flex items-center gap-1.5 text-sm font-semibold text-neutral-700">
                {icon}
                {title}
                <span className="text-xs font-normal text-neutral-500">({rows.length})</span>
                {canExpand && (
                    <button
                        type="button"
                        onClick={() => {
                            setOpen((o) => !o);
                            setSearch('');
                            setShown(PAGE);
                        }}
                        className="ml-auto text-xs font-medium hover:underline"
                        style={{ color: brand }}
                    >
                        {open ? 'Show less' : `Show all ${rows.length}`}
                    </button>
                )}
            </span>
            {rows.length === 0 ? (
                <p className="text-xs text-neutral-500">{empty}</p>
            ) : open ? (
                <div className="flex flex-col gap-2">
                    <input
                        value={search}
                        onChange={(e) => {
                            setSearch(e.target.value);
                            setShown(PAGE);
                        }}
                        placeholder="Search topics"
                        className="h-8 rounded-md border border-neutral-200 px-2 text-xs outline-none focus:border-neutral-400"
                    />
                    <div className="flex max-h-80 flex-col gap-2 overflow-y-auto pr-1">
                        {filtered.slice(0, shown).map((t) => (
                            <TopicBar key={t.topic} t={t} brand={brand} />
                        ))}
                        {filtered.length === 0 && (
                            <p className="text-xs text-neutral-500">No topic matches.</p>
                        )}
                        {filtered.length > shown && (
                            <button
                                type="button"
                                onClick={() => setShown((n) => n + PAGE)}
                                className="self-start text-xs font-medium hover:underline"
                                style={{ color: brand }}
                            >
                                Show {Math.min(PAGE, filtered.length - shown)} more of{' '}
                                {filtered.length - shown}
                            </button>
                        )}
                    </div>
                </div>
            ) : (
                rows.slice(0, max).map((t) => <TopicBar key={t.topic} t={t} brand={brand} />)
            )}
        </div>
    );
};

const BLOOM_ORDER = [
    ['create', 'Create', 'designing something new'],
    ['evaluate', 'Evaluate', 'judging and justifying'],
    ['analyze', 'Analyse', 'reading data and set-ups'],
    ['apply', 'Apply', 'solving with methods'],
    ['understand', 'Understand', 'explaining ideas'],
    ['remember', 'Remember', 'recalling facts'],
] as const;

export interface BloomInput {
    level: string;
    total?: number | null;
    correct?: number | null;
    accuracy?: number | null;
}

/** Bloom levels as a pyramid, remembering at the wide base and creating at the tip. */
export const BloomPyramid = ({ levels }: { levels: BloomInput[] }) => {
    const byKey = new Map(
        levels.map((l) => [l.level.trim().toLowerCase().replace('analyse', 'analyze'), l])
    );
    return (
        <div className="flex flex-col items-center gap-1">
            {BLOOM_ORDER.map(([key, name, hint], i) => {
                const l = byKey.get(key);
                const tested = !!l && (l.total ?? 0) > 0;
                const acc =
                    l?.accuracy ??
                    (tested && l?.correct != null ? ((l.correct ?? 0) / (l.total ?? 1)) * 100 : null);
                return (
                    <div
                        key={key}
                        className="flex items-center justify-between gap-2 rounded-md px-3 py-1.5 text-xs"
                        style={{
                            width: `${46 + i * 10.8}%`,
                            background: tested ? scoreColor(acc) : REPORT_COLORS.line,
                            color: tested ? '#fff' : REPORT_COLORS.muted,
                        }}
                        title={hint}
                    >
                        <span className="font-semibold">{name}</span>
                        <span className="font-medium">
                            {tested
                                ? `${l?.correct ?? 0}/${l?.total} · ${Math.round(acc ?? 0)}%`
                                : 'not tested'}
                        </span>
                    </div>
                );
            })}
        </div>
    );
};
