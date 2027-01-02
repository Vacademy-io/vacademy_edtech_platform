import type { ReactNode } from 'react';
import { X } from '@phosphor-icons/react';

/**
 * The Recent Leads filters, grouped by what they answer (pipeline, owner, activity,
 * campaign links, the institute's own fields). Columns side by side on wide screens,
 * stacked sections below that. Only layout lives here; every filter control and its
 * state stay with the page.
 */
export function LeadFiltersPanel({
    title,
    activeLabel,
    activeCount,
    closeLabel,
    onClose,
    actions,
    children,
}: {
    title: string;
    /** e.g. "3 active"; shown only when activeCount > 0. */
    activeLabel: string;
    activeCount: number;
    closeLabel: string;
    onClose: () => void;
    /** Right side of the header: Manage filters, Clear all. */
    actions?: ReactNode;
    children: ReactNode;
}) {
    return (
        <div className="overflow-hidden rounded-xl border border-neutral-200 bg-card">
            <div className="flex flex-wrap items-center justify-between gap-3 border-b border-neutral-100 px-4 py-2.5">
                <div className="flex items-center gap-2">
                    <h2 className="text-title text-neutral-900">{title}</h2>
                    {activeCount > 0 && (
                        <span className="text-body text-neutral-600">{activeLabel}</span>
                    )}
                </div>
                <div className="flex items-center gap-3">
                    {actions}
                    <button
                        type="button"
                        onClick={onClose}
                        aria-label={closeLabel}
                        title={closeLabel}
                        className="flex size-7 cursor-pointer items-center justify-center rounded-md text-neutral-400 transition-colors hover:bg-neutral-100 hover:text-neutral-700"
                    >
                        <X size={14} />
                    </button>
                </div>
            </div>
            <div className="flex flex-col divide-y divide-neutral-100 xl:flex-row xl:divide-x xl:divide-y-0">
                {children}
            </div>
        </div>
    );
}

/** One group of filters with its heading and how many of them are applied. */
export function LeadFilterSection({
    title,
    activeCount,
    children,
}: {
    title: string;
    activeCount: number;
    children: ReactNode;
}) {
    return (
        <section aria-label={title} className="flex min-w-0 flex-1 flex-col gap-2.5 p-4">
            <div className="flex items-center gap-2">
                <h3 className="truncate text-body font-medium text-neutral-700">{title}</h3>
                {activeCount > 0 && (
                    <span className="ms-auto min-w-5 rounded-full bg-primary px-1.5 text-center text-caption font-semibold tabular-nums text-primary-foreground">
                        {activeCount}
                    </span>
                )}
            </div>
            {/* Two across while sections are stacked, one under the other in columns. */}
            <div className="grid gap-2 sm:grid-cols-2 xl:grid-cols-1 [&>*]:w-full [&>*]:min-w-0 [&_[role=combobox]]:w-full [&_[role=combobox]]:max-w-none">
                {children}
            </div>
        </section>
    );
}
