import type { ReactNode } from 'react';
import { cn } from '@/lib/utils';
import { UnsavedChangesBar } from '@/components/common/unsaved-changes-bar';
import { PageHeader } from '@/components/design-system/page-header';

interface SettingsPageShellProps {
    /** Page title — rendered as the single `h1` for the settings tab, or used
     * only for a11y (Dialog title/aria-label) when `embedded` is true. */
    title: string;
    /** Optional one-line description under the title. */
    description?: string;
    /** Right-aligned header actions (selectors, buttons, etc.). */
    actions?: ReactNode;
    children: ReactNode;
    className?: string;
    /** Constrain content width. Defaults to `max-w-5xl`. Pass `false` for full width. */
    maxWidth?: string | false;

    /**
     * Save-bar wiring. When `onSave` is provided, a sticky `UnsavedChangesBar`
     * is rendered and appears whenever `dirty` is true. Omit these when the
     * page manages its own save bar (e.g. a parent that hosts several panels).
     */
    dirty?: boolean;
    saving?: boolean;
    onSave?: () => void;
    onDiscard?: () => void;
    saveLabel?: string;

    /**
     * Set when this settings page is rendered inside the quick-access popup
     * instead of the full /settings page. Suppresses the title/description
     * (the popup's own Dialog already shows a heading) and the save bar
     * (it's viewport-fixed and would visually escape the popup) — but keeps
     * `actions` visible, since it can be functionally required (e.g. a role
     * selector), not just decorative chrome.
     */
    embedded?: boolean;
}

/**
 * Canonical shell for a settings page: a consistent header (title + optional
 * description + actions) over a width-constrained content column, with the
 * shared `UnsavedChangesBar` wired in. Drop this around any settings tab so
 * they all share the same structure and save affordance.
 */
export function SettingsPageShell({
    title,
    description,
    actions,
    children,
    className,
    maxWidth = 'max-w-5xl',
    dirty,
    saving,
    onSave,
    onDiscard,
    saveLabel,
    embedded = false,
}: SettingsPageShellProps) {
    return (
        <div className={cn('w-full pb-24', maxWidth, className)}>
            {embedded ? (
                actions && (
                    <div className="mb-4 flex flex-wrap items-center justify-end gap-2">
                        {actions}
                    </div>
                )
            ) : (
                <PageHeader
                    className="mb-6"
                    title={title}
                    description={description}
                    actions={actions}
                />
            )}

            {children}

            {!embedded && onSave && (
                <UnsavedChangesBar
                    dirty={!!dirty}
                    saving={!!saving}
                    onSave={onSave}
                    onDiscard={onDiscard}
                    saveLabel={saveLabel}
                />
            )}
        </div>
    );
}
