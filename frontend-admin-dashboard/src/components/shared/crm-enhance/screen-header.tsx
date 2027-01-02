import type { ReactNode } from 'react';
import type { Icon } from '@phosphor-icons/react';
import { PageHeader } from '@/components/design-system/page-header';
import { Segmented } from '@/components/design-system/segmented';
import {
    StatusPill as HouseStatusPill,
    type StatusTone,
} from '@/components/design-system/status-chips';
import { cn } from '@/lib/utils';

/*
 * Page header, status label and quick-filter tabs shared by the Manage Institute, Admissions
 * and marketing screens. Thin layers over the design system: every action is passed in by the
 * page, so the page keeps its own handlers.
 */

export type PillTone = 'success' | 'warning' | 'danger' | 'info' | 'primary' | 'neutral';

const HOUSE_TONE: Record<PillTone, StatusTone> = {
    success: 'success',
    warning: 'warning',
    danger: 'danger',
    info: 'info',
    primary: 'brand',
    neutral: 'neutral',
};

/** A rounded status label with a coloured dot. */
export function StatusPill({
    tone = 'neutral',
    children,
    className,
}: {
    tone?: PillTone;
    children: ReactNode;
    className?: string;
}) {
    return (
        <HouseStatusPill tone={HOUSE_TONE[tone]} className={cn('whitespace-nowrap', className)}>
            {children}
        </HouseStatusPill>
    );
}

/** A grey count chip, e.g. beside a title or a section heading. */
export function CountChip({ children, className }: { children: ReactNode; className?: string }) {
    return (
        <span
            className={cn(
                'inline-flex w-fit items-center whitespace-nowrap rounded-full bg-neutral-100 px-2 py-0.5 text-caption font-medium tabular-nums text-neutral-700',
                className
            )}
        >
            {children}
        </span>
    );
}

export function ScreenHeader({
    title,
    badge,
    subtitle,
    actions,
    back,
    className,
}: {
    /** Kept so callers need no change; page titles are type only. */
    icon?: Icon;
    title: ReactNode;
    badge?: ReactNode;
    subtitle?: ReactNode;
    actions?: ReactNode;
    /** Optional "Back to …" link rendered above the title. */
    back?: ReactNode;
    className?: string;
}) {
    return (
        <div className={cn('flex flex-col gap-2', className)}>
            {back}
            <PageHeader title={title} meta={badge} description={subtitle} actions={actions} />
        </div>
    );
}

export interface PillTab {
    key: string;
    label: string;
    count?: number | null;
}

/** Quick-filter tabs (no counts fetched: labels only, or counts already loaded). */
export function PillTabs({
    tabs,
    value,
    onChange,
    className,
}: {
    tabs: PillTab[];
    value: string;
    onChange: (key: string) => void;
    className?: string;
}) {
    return (
        <Segmented
            asTabs
            options={tabs.map((tab) => ({ value: tab.key, label: tab.label, count: tab.count }))}
            value={value}
            onChange={onChange}
            className={className}
        />
    );
}
