/**
 * profile-ui — shared presentational primitives for the Student Profile side view.
 *
 * Every tab body (Overview, Progress, Programs, Tests, …) renders from these so
 * the drawer reads as one consistent surface: neutral cards, uniform label/value
 * rows, and matching loading / empty / error states. Purely presentational — no
 * data fetching, no business logic.
 */
import * as React from 'react';
import { useTranslation } from 'react-i18next';
import { cn } from '@/lib/utils';
import { Skeleton } from '@/components/ui/skeleton';
import {
    ArrowClockwise,
    Copy,
    Check,
    Envelope,
    Phone,
    Circle,
    type Icon as PhosphorIcon,
} from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { Stat } from '@/components/design-system/stat-strip';
import { isMaskedContact } from '@/lib/privacy/data-privacy';
import { WhatsAppQuickChat } from './whatsapp-quick-chat';
import { EmptyState } from '@/components/design-system/empty-state';
import { Meter } from '@/components/design-system/meter';

export type Tone = 'neutral' | 'primary' | 'success' | 'warning' | 'danger' | 'info';

// ── Section card ──────────────────────────────────────────────────────────────

export const ProfileSectionCard = ({
    heading,
    action,
    className,
    bodyClassName,
    children,
}: {
    heading?: string;
    action?: React.ReactNode;
    className?: string;
    bodyClassName?: string;
    children: React.ReactNode;
}) => (
    <section className={cn('rounded-lg border border-neutral-200 bg-card p-3', className)}>
        {(heading || action) && (
            <div className="mb-1.5 flex items-center justify-between gap-2">
                {heading && (
                    <h3 className="min-w-0 truncate text-body font-semibold text-neutral-900">
                        {heading}
                    </h3>
                )}
                {action && <div className="ms-auto shrink-0">{action}</div>}
            </div>
        )}
        <div className={bodyClassName}>{children}</div>
    </section>
);

// ── Label / value row ─────────────────────────────────────────────────────────

export const ProfileFieldRow = ({
    label,
    value,
    copied,
    onCopy,
    action,
}: {
    label: string;
    value: React.ReactNode;
    copied?: boolean;
    onCopy?: () => void;
    /** Optional control rendered after the copy button — e.g. the click-to-call
     *  button on the mobile row. Shown only when the row has a real value, so a
     *  blank field never offers an action that cannot work. */
    action?: React.ReactNode;
}) => {
    const { t } = useTranslation('manageStudentsProfileUi');
    // A value counts as "empty" — rendered as an em-dash with NO copy icon — when
    // it's nullish or a blank/placeholder string (whitespace, N/A, null, a dash).
    // Non-string nodes (badges, links) are always treated as present.
    const isEmpty =
        value === null ||
        value === undefined ||
        (typeof value === 'string' &&
            ['', 'n/a', 'null', 'undefined', '-', '—'].includes(value.trim().toLowerCase()));
    return (
        <div className="group flex items-center justify-between gap-3 rounded-md py-1 transition-colors hover:bg-muted/40">
            <dt className="shrink-0 text-2xs text-muted-foreground">{label}</dt>
            <dd
                className={cn(
                    'flex min-w-0 items-center justify-end gap-1.5 text-right text-2xs font-medium',
                    isEmpty ? 'text-muted-foreground' : 'text-card-foreground'
                )}
            >
                <span
                    className="truncate"
                    title={typeof value === 'string' && !isEmpty ? value : undefined}
                >
                    {isEmpty ? '—' : value}
                </span>
                {onCopy && !isEmpty && (
                    <button
                        type="button"
                        onClick={onCopy}
                        aria-label={t('fieldRow.copyAriaLabel', { label })}
                        className="shrink-0 rounded p-1 text-muted-foreground transition-colors hover:bg-muted hover:text-card-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-400"
                    >
                        {copied ? (
                            <Check className="size-3.5 text-success-600" />
                        ) : (
                            <Copy className="size-3.5" />
                        )}
                    </button>
                )}
                {action && !isEmpty && <span className="shrink-0">{action}</span>}
            </dd>
        </div>
    );
};

// ── Loading skeleton ──────────────────────────────────────────────────────────

export const ProfileSkeleton = ({ blocks = 3 }: { blocks?: number }) => (
    <div className="flex flex-col gap-3">
        <Skeleton className="h-9 w-full rounded-md" />
        {Array.from({ length: blocks }).map((_, i) => (
            <Skeleton key={i} className="h-24 w-full rounded-lg" />
        ))}
    </div>
);

// ── Empty state ───────────────────────────────────────────────────────────────

export const ProfileEmpty = ({
    title,
    hint,
    action,
}: {
    title: string;
    hint?: string;
    action?: React.ReactNode;
}) => <EmptyState compact title={title} description={hint} action={action} />;

// ── Error state ───────────────────────────────────────────────────────────────

export const ProfileError = ({
    title,
    hint,
    onRetry,
}: {
    title?: string;
    hint?: string;
    onRetry?: () => void;
}) => {
    const { t } = useTranslation('manageStudentsProfileUi');
    const resolvedTitle = title ?? t('error.defaultTitle');
    const resolvedHint = hint ?? t('error.defaultHint');
    return (
        <EmptyState
            compact
            tone="danger"
            title={resolvedTitle}
            description={resolvedHint}
            action={onRetry && (
                <MyButton buttonType="secondary" scale="small" onClick={onRetry}>
                    <ArrowClockwise className="size-4" />
                    {t('error.retry')}
                </MyButton>
            )}
        />
    );
};

// ── Circular progress ring ────────────────────────────────────────────────────

export const ProfileRing = ({ value }: { value: number }) => {
    const size = 64;
    const stroke = 6;
    const r = (size - stroke) / 2;
    const circumference = 2 * Math.PI * r;
    const clamped = Math.min(100, Math.max(0, value));
    const offset = circumference - (clamped / 100) * circumference;
    const tone =
        clamped >= 75
            ? 'text-success-500'
            : clamped >= 40
              ? 'text-primary-500'
              : 'text-warning-500';
    return (
        <div className="relative size-16 shrink-0">
            <svg viewBox="0 0 64 64" className="size-full -rotate-90">
                <circle
                    cx="32"
                    cy="32"
                    r={r}
                    fill="none"
                    strokeWidth={stroke}
                    className="stroke-neutral-100"
                />
                <circle
                    cx="32"
                    cy="32"
                    r={r}
                    fill="none"
                    stroke="currentColor"
                    strokeWidth={stroke}
                    strokeLinecap="round"
                    strokeDasharray={circumference}
                    strokeDashoffset={offset}
                    className={cn('transition-all duration-500', tone)}
                />
            </svg>
            <div className="absolute inset-0 flex items-center justify-center text-sm font-semibold text-neutral-800">
                {Math.round(clamped)}%
            </div>
        </div>
    );
};

// ── Tone helpers ──────────────────────────────────────────────────────────────

const TONE_TEXT: Record<Tone, string> = {
    neutral: 'text-neutral-700',
    primary: 'text-primary-600',
    success: 'text-success-600',
    warning: 'text-warning-600',
    danger: 'text-danger-600',
    info: 'text-info-600',
};

// ── Hero zone (per-tab headline metric / status) ──────────────────────────────
//
// One per tab, at the top: the same card as the others with a larger title. The slot at the
// end holds the tab's primary action (e.g. "Create Invoice", "Open Portal").

export const ProfileHero = ({
    eyebrow,
    title,
    subtitle,
    action,
    children,
    className,
}: {
    eyebrow?: string;
    title: React.ReactNode;
    subtitle?: React.ReactNode;
    action?: React.ReactNode;
    children?: React.ReactNode;
    className?: string;
}) => (
    <section className={cn('rounded-lg border border-neutral-200 bg-card p-3', className)}>
        <div className="flex items-start justify-between gap-3">
            <div className="min-w-0 flex-1">
                {eyebrow && <p className="text-caption text-neutral-600">{eyebrow}</p>}
                <div className="text-title text-neutral-900">{title}</div>
                {subtitle && (
                    <div className="mt-0.5 text-caption text-neutral-600">{subtitle}</div>
                )}
            </div>
            {action && <div className="shrink-0">{action}</div>}
        </div>
        {children && <div className="mt-3">{children}</div>}
    </section>
);

// ── One number in the strip at the top of a tab ───────────────────────────────

export const ProfileHeroStat = ({
    label,
    value,
    tone = 'neutral',
    onClick,
    selected,
}: {
    label: string;
    value: React.ReactNode;
    tone?: Tone;
    onClick?: () => void;
    selected?: boolean;
}) => (
    <Stat
        label={label}
        value={value}
        tone={tone === 'primary' || tone === 'info' ? 'neutral' : tone}
        onClick={onClick}
        active={selected}
    />
);

// ── Action bar (row of primary/secondary buttons under a hero) ────────────────

export const ProfileActionBar = ({
    children,
    className,
}: {
    children: React.ReactNode;
    className?: string;
}) => <div className={cn('flex flex-wrap items-center gap-2', className)}>{children}</div>;

// ── Quick contact (mailto / tel / WhatsApp chips) ─────────────────────────────
//
// Email and call are plain <a href> chips; WhatsApp opens the chat in the app
// (see WhatsAppQuickChat). Renders only the channels for which a value exists.
// Skips chips silently when the value is empty / 'N/A'.

const isUsableValue = (v: string | null | undefined): v is string =>
    !!v && v.trim() !== '' && v.trim() !== 'N/A';

const QUICK_CHIP =
    'flex size-9 items-center justify-center rounded-md border border-neutral-200 bg-white text-neutral-600 transition hover:border-primary-300 hover:bg-primary-50 hover:text-primary-600 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-400';

export const ProfileQuickContact = ({
    email,
    phone,
    whatsapp,
    name,
    className,
}: {
    email?: string | null;
    phone?: string | null;
    /** If omitted, falls back to phone. */
    whatsapp?: string | null;
    /** Heading of the in-app chat. */
    name?: string | null;
    className?: string;
}) => {
    const { t } = useTranslation('manageStudentsProfileUi');
    const items: Array<{
        key: 'email' | 'call';
        href: string;
        label: string;
        title: string;
        Icon: PhosphorIcon;
    }> = [];
    if (isUsableValue(email)) {
        items.push({
            key: 'email',
            href: `mailto:${email.trim()}`,
            label: t('quickContact.email'),
            title: email.trim(),
            Icon: Envelope,
        });
    }
    if (isUsableValue(phone)) {
        items.push({
            key: 'call',
            href: `tel:${phone.trim()}`,
            label: t('quickContact.call'),
            title: phone.trim(),
            Icon: Phone,
        });
    }
    const waSource = isUsableValue(whatsapp) ? whatsapp : isUsableValue(phone) ? phone : null;
    // A number hidden from this role keeps only its last two digits, and still gets the button.
    const waNumber =
        waSource && (isMaskedContact(waSource) || waSource.replace(/\D/g, '').length >= 6)
            ? waSource
            : null;
    if (!items.length && !waNumber) return null;
    return (
        <div className={cn('flex items-center gap-1.5', className)}>
            {items.map((it) => (
                <a
                    key={it.key}
                    href={it.href}
                    title={`${it.label}: ${it.title}`}
                    aria-label={`${it.label} ${it.title}`}
                    className={QUICK_CHIP}
                >
                    <it.Icon className="size-4" />
                </a>
            ))}
            {waNumber && <WhatsAppQuickChat phone={waNumber} name={name} className={QUICK_CHIP} />}
        </div>
    );
};

// ── Context strip (sticky-under-header chips visible on every tab) ────────────

export interface ContextStripItem {
    label: string;
    value: React.ReactNode;
    tone?: Tone;
}
export const ProfileContextStrip = ({
    items,
    className,
}: {
    items: Array<ContextStripItem | null | false | undefined>;
    className?: string;
}) => {
    const visible = items.filter(Boolean) as ContextStripItem[];
    if (!visible.length) return null;
    return (
        // Surface-3 strip per the handoff hero meta row: warm grey bg with no
        // border (the bg-card+border-border above provides the seam), 26px
        // column gaps, and slightly larger value typography so the strip reads
        // as an at-a-glance ID/Joined/Email/Phone row instead of fading out.
        <div
            className={cn(
                'flex flex-wrap items-center gap-x-6 gap-y-1.5 rounded-md bg-neutral-50 px-4 py-2.5',
                className
            )}
        >
            {visible.map((it, i) => (
                <div key={i} className="flex min-w-0 items-baseline gap-2">
                    <span className="shrink-0 text-caption font-medium text-muted-foreground">
                        {it.label}
                    </span>
                    <span
                        className={cn(
                            'truncate text-body font-semibold',
                            it.tone ? TONE_TEXT[it.tone] : 'text-card-foreground'
                        )}
                        title={typeof it.value === 'string' ? it.value : undefined}
                    >
                        {it.value}
                    </span>
                </div>
            ))}
        </div>
    );
};

// ── Vertical timeline (event icon · title · time · optional body) ─────────────

export interface ProfileTimelineItem {
    id: string | number;
    icon?: PhosphorIcon;
    tone?: Tone;
    title: React.ReactNode;
    meta?: React.ReactNode;
    body?: React.ReactNode;
}
export const ProfileTimeline = ({
    items,
    className,
}: {
    items: ProfileTimelineItem[];
    className?: string;
}) => {
    if (!items.length) return null;
    return (
        <ol className={cn('relative space-y-4 ps-7', className)}>
            <span aria-hidden className="absolute inset-y-2 start-2 w-px bg-neutral-200" />
            {items.map((it) => {
                const Icon = it.icon ?? Circle;
                const tone = it.tone ?? 'neutral';
                return (
                    <li key={it.id} className="relative">
                        <span
                            className={cn(
                                'absolute -start-7 top-0.5 bg-card py-0.5',
                                tone === 'primary' ? 'text-neutral-500' : TONE_TEXT[tone]
                            )}
                        >
                            <Icon size={16} />
                        </span>
                        <div className="flex items-start justify-between gap-3">
                            {/* truncate so a long title (e.g. an email subject) is
                                clipped to one line instead of overflowing on top of
                                the meta/timestamp on the right. */}
                            <div className="min-w-0 flex-1 truncate text-body font-medium text-neutral-900">
                                {it.title}
                            </div>
                            {it.meta && (
                                <div className="shrink-0 text-caption text-neutral-500">{it.meta}</div>
                            )}
                        </div>
                        {/* Body sits BELOW the title+meta row so it spans the full
                            width — the meta no longer reserves space beside it. */}
                        {it.body && (
                            <div className="mt-1.5 text-caption text-neutral-600">{it.body}</div>
                        )}
                    </li>
                );
            })}
        </ol>
    );
};

// ── Inline mini progress bar (for in-row completion %) ────────────────────────

export const ProfileMiniBar = ({
    value,
    tone,
    label,
    className,
}: {
    value: number;
    /** Only when the share itself is good or bad news. */
    tone?: 'success' | 'warning' | 'danger';
    /** Defaults to `${pct}%`; pass empty string to suppress. */
    label?: string;
    className?: string;
}) => {
    const share = Math.min(100, Math.max(0, value));
    return (
        <div className={cn('flex min-w-0 items-center gap-2', className)}>
            <Meter value={share} tone={tone} className="flex-1" />
            {label !== '' && (
                <span className="shrink-0 text-caption tabular-nums text-neutral-700">
                    {label ?? `${Math.round(share)}%`}
                </span>
            )}
        </div>
    );
};
