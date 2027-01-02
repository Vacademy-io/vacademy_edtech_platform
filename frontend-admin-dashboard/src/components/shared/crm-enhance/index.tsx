import type { ReactNode } from 'react';
import type { Icon } from '@phosphor-icons/react';
import { Highlights, type HighlightTone } from '@/components/design-system/highlights';
import {
    percentDelta,
    Stat,
    StatStrip as HouseStatStrip,
    statColumns,
    type StatTone,
} from '@/components/design-system/stat-strip';
import type { Tint } from '@/routes/dashboard/-components/crm/crm-cards';
import { LINE_TABS, TabCount } from '@/components/ui/tabs';
import { HrefLink } from '@/components/design-system/href-link';

/*
 * The top of a CRM page: its numbers, quick-view counts and an insight row. They sit ABOVE a
 * page's existing table and never change it. All drawn with the design system's StatStrip and
 * Highlights, so every page opens the same way.
 */

const fmt = (n: number | null | undefined) =>
    n === null || n === undefined ? '—' : Math.round(n).toLocaleString('en-IN');

export interface StatItem {
    key: string;
    label: string;
    value: string | number | null | undefined;
    detail?: string;
    /** Kept so callers need no change; the house strip is type only. */
    icon?: Icon;
    /** Only 'danger' shows: it colours the number, and only while it is not zero. */
    tint?: Tint;
    delta?: number | null;
    lowerIsBetter?: boolean;
    spark?: number[];
    /** Opens the list this number counts. */
    href?: string;
    /** What the number means; shown in a tooltip from an info icon next to the label. */
    hint?: string;
    loading?: boolean;
}

/** Nothing overdue is not bad news, so a zero (or an unknown) stays plain ink. */
const isNothing = (value: StatItem['value']) =>
    value === null || value === undefined || !/[1-9]/.test(String(value));

const toneFor = (s: StatItem): StatTone =>
    s.tint === 'danger' && !isNothing(s.value) ? 'danger' : 'neutral';

/** The page's numbers; each links to the list it counts when `href` is set. */
export function StatStrip({
    items,
    deltaTitle,
    compact,
}: {
    items: StatItem[];
    deltaTitle?: string;
    /** Smaller, for detail pages. */
    compact?: boolean;
}) {
    if (items.length === 0) return null;
    return (
        <HouseStatStrip columns={statColumns(items.length)} compact={compact}>
            {items.map((s) => (
                <Stat
                    key={s.key}
                    label={s.label}
                    value={typeof s.value === 'number' ? fmt(s.value) : s.value ?? '—'}
                    hint={s.detail}
                    info={s.hint}
                    tone={toneFor(s)}
                    delta={percentDelta(s.delta, {
                        lowerIsBetter: s.lowerIsBetter,
                        title: deltaTitle,
                    })}
                    trend={s.spark}
                    href={s.href}
                    loading={s.loading}
                />
            ))}
        </HouseStatStrip>
    );
}

export interface QuickView {
    key: string;
    label: string;
    count: number | null | undefined;
    tone?: 'neutral' | 'danger' | 'warning' | 'success' | 'info';
    active?: boolean;
    /** Either navigate (href) or set a filter on the page (onSelect). */
    href?: string;
    onSelect?: () => void;
}

const quickTone = (v: QuickView): StatTone => {
    if (!v.count || !v.tone || v.tone === 'info') return 'neutral';
    return v.tone;
};

const COUNT_TONE: Record<StatTone, string | undefined> = {
    neutral: undefined,
    brand: undefined,
    success: undefined,
    warning: 'text-warning-700',
    danger: 'text-danger-600',
};

/**
 * Counts that act as quick filters for the table below. As `tabs` they are one line under the
 * page's numbers; use it when the page has no other row of tabs. Otherwise a strip of numbers.
 */
export function QuickViews({
    views,
    caption,
    look = 'numbers',
}: {
    views: QuickView[];
    caption?: string;
    look?: 'numbers' | 'tabs';
}) {
    if (views.length === 0) return null;
    return (
        <div className="flex flex-col gap-1.5">
            {look === 'tabs' ? (
                <div className={LINE_TABS.list}>
                    {views.map((v) => {
                        const body = (
                            <>
                                {v.label}
                                {v.count !== null && v.count !== undefined && (
                                    <TabCount className={COUNT_TONE[quickTone(v)]}>
                                        {fmt(v.count)}
                                    </TabCount>
                                )}
                            </>
                        );
                        return v.href ? (
                            <HrefLink key={v.key} href={v.href} className={LINE_TABS.trigger}>
                                {body}
                            </HrefLink>
                        ) : (
                            <button
                                key={v.key}
                                type="button"
                                aria-pressed={v.active ?? false}
                                data-state={v.active ? 'active' : 'inactive'}
                                onClick={v.onSelect}
                                className={LINE_TABS.trigger}
                            >
                                {body}
                            </button>
                        );
                    })}
                </div>
            ) : (
                <HouseStatStrip columns={statColumns(views.length)} compact>
                    {views.map((v) => (
                        <Stat
                            key={v.key}
                            label={v.label}
                            value={fmt(v.count)}
                            tone={quickTone(v)}
                            active={v.active}
                            href={v.href}
                            onClick={v.href ? undefined : v.onSelect}
                        />
                    ))}
                </HouseStatStrip>
            )}
            {caption && <p className="text-caption text-neutral-500">{caption}</p>}
        </div>
    );
}

export interface Insight {
    key: string;
    tone: Exclude<HighlightTone, 'neutral'>;
    title: string;
    text: string;
    href?: string;
}

/** Up to four plain-language highlights, each linking to what it is about. */
export function InsightStrip({ insights }: { insights: Insight[] }) {
    return <Highlights items={insights.slice(0, 4)} />;
}

/** Wraps an enhanced header so it is spaced like the rest of the page. */
export function EnhancedHeader({ children }: { children: ReactNode }) {
    return <div className="mb-4 flex flex-col gap-4">{children}</div>;
}
