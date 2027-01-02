import type { ReactNode } from 'react';
import { cn } from '@/lib/utils';
import { InfoTip } from './info-tip';
import { JoinedContext } from './joined-context';

export interface SectionCardProps {
    /** For links that jump to this block. */
    id?: string;
    title?: ReactNode;
    description?: ReactNode;
    /** Explains the block, in a tooltip beside the title. */
    info?: ReactNode;
    /** Before the title: a step number, a logo. Not an icon for decoration. */
    leading?: ReactNode;
    actions?: ReactNode;
    footer?: ReactNode;
    /** The content (a table, a strip of numbers) runs to the edges and drops its own frame. */
    flush?: boolean;
    /** Something in this block stops the person from going on. */
    invalid?: boolean;
    className?: string;
    bodyClassName?: string;
    'data-testid'?: string;
    'aria-label'?: string;
    children?: ReactNode;
}

/**
 * A titled block on a page. The heading is type alone: no icon tile, no coloured header.
 * Use it for things that belong together; a page is not a pile of cards, so leave plain
 * lists and tables on the sheet itself.
 */
export function SectionCard({
    id,
    title,
    description,
    info,
    leading,
    actions,
    footer,
    flush = false,
    invalid = false,
    className,
    bodyClassName,
    'data-testid': testId,
    'aria-label': ariaLabel,
    children,
}: SectionCardProps) {
    // Only a title and a control (a switch, a button): no empty body under them.
    const bare = children === undefined || children === null || children === false;
    return (
        <section
            id={id}
            data-testid={testId}
            aria-label={ariaLabel}
            className={cn(
                'flex min-w-0 flex-col rounded-xl border bg-card text-card-foreground',
                // Only a table or a strip needs cutting at the corners; a menu must not be cut.
                flush && 'overflow-hidden',
                invalid ? 'border-danger-400' : 'border-neutral-200',
                id && 'scroll-mt-24',
                className
            )}
        >
            {(title || actions) && (
                <div
                    className={cn(
                        'flex flex-wrap items-start justify-between gap-x-4 gap-y-2 px-4 pt-4 md:px-5',
                        flush && !bare && 'border-b border-neutral-200 pb-3',
                        bare && 'pb-4'
                    )}
                >
                    <div className="flex min-w-0 flex-1 basis-48 items-start gap-3">
                        {leading}
                        <div className="min-w-0">
                            {title && (
                                <h2 className="flex items-center gap-1.5 text-title text-neutral-900">
                                    <span className="min-w-0">{title}</span>
                                    {info && <InfoTip text={info} />}
                                </h2>
                            )}
                            {description && (
                                <div className="text-pretty text-body text-neutral-600">
                                    {description}
                                </div>
                            )}
                        </div>
                    </div>
                    {actions && (
                        <div className="flex min-w-0 max-w-full flex-wrap items-center gap-2">
                            {actions}
                        </div>
                    )}
                </div>
            )}
            {!bare && (
                <div className={cn('min-w-0 flex-1', !flush && 'p-4 md:px-5', bodyClassName)}>
                    <JoinedContext.Provider value={flush}>{children}</JoinedContext.Provider>
                </div>
            )}
            {footer && (
                <div className="border-t border-neutral-200 px-4 py-3 text-caption text-neutral-600 md:px-5">
                    {footer}
                </div>
            )}
        </section>
    );
}
