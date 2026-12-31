import { useEffect, useRef, type ReactNode } from 'react';
import { ArrowLeft } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { cn } from '@/lib/utils';
import { usePageTitleStore } from '@/stores/layout-container/usePageTitleStore';

interface PageTitleProps {
    children: ReactNode;
    className?: string;
}

/**
 * The name of the page: always this size, this weight and this ink. When the top bar says the
 * same (setNavHeading, as on most pages) the two never show at once: this one until it scrolls
 * away, then the top bar's. The top bar compares the words.
 */
export function PageTitle({ children, className }: PageTitleProps) {
    const heading = useRef<HTMLHeadingElement>(null);
    const setPageTitle = usePageTitleStore((s) => s.setPageTitle);
    const setPageTitleInView = usePageTitleStore((s) => s.setPageTitleInView);

    // The title is often a count or a name that arrives later, so read it after every render.
    useEffect(() => {
        setPageTitle(heading.current?.textContent ?? null);
    });
    useEffect(() => () => setPageTitle(null), [setPageTitle]);

    useEffect(() => {
        const node = heading.current;
        if (!node) return;
        setPageTitleInView(true);
        if (typeof IntersectionObserver === 'undefined') {
            return () => setPageTitleInView(false);
        }
        const observer = new IntersectionObserver(
            ([entry]) => entry && setPageTitleInView(entry.isIntersecting),
            // The top bar covers the first 72px of the window.
            { rootMargin: '-72px 0px 0px 0px' }
        );
        observer.observe(node);
        return () => {
            observer.disconnect();
            setPageTitleInView(false);
        };
    }, [setPageTitleInView]);

    return (
        <h1
            ref={heading}
            className={cn('text-balance break-words text-h2 text-neutral-900', className)}
        >
            {children}
        </h1>
    );
}

interface PageHeaderProps {
    title: ReactNode;
    /** One plain sentence: what this page is for. */
    description?: ReactNode;
    /** A status or a count that belongs to the title. */
    meta?: ReactNode;
    /** Buttons for the whole page. The main one goes last. */
    actions?: ReactNode;
    /** Shows a back arrow before the title. */
    onBack?: () => void;
    className?: string;
}

/**
 * The top of a page: its name, one sentence about it, and what you can do here.
 * Every page starts with this one, so the title is always the same size in the same place.
 */
export function PageHeader({
    title,
    description,
    meta,
    actions,
    onBack,
    className,
}: PageHeaderProps) {
    const { t } = useTranslation('designSystem');
    return (
        <div
            className={cn(
                // The buttons drop under the title when the two do not fit side by side.
                'flex flex-col gap-3 sm:flex-row sm:flex-wrap sm:items-start sm:justify-between sm:gap-x-6',
                className
            )}
        >
            <div className="flex min-w-0 items-start gap-2 sm:flex-1 sm:basis-64">
                {onBack && (
                    <button
                        type="button"
                        onClick={onBack}
                        aria-label={t('pageHeader.back')}
                        className="-ms-1.5 flex size-8 shrink-0 items-center justify-center rounded-md text-neutral-600 transition-colors hover:bg-accent hover:text-neutral-900 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                    >
                        <ArrowLeft className="size-5 rtl:-scale-x-100" />
                    </button>
                )}
                <div className="min-w-0">
                    <div className="flex flex-wrap items-center gap-x-3 gap-y-1">
                        <PageTitle>{title}</PageTitle>
                        {meta}
                    </div>
                    {description && (
                        <p className="mt-0.5 max-w-prose text-pretty text-body text-neutral-600">
                            {description}
                        </p>
                    )}
                </div>
            </div>
            {actions && (
                <div className="flex max-w-full flex-wrap items-center gap-2">{actions}</div>
            )}
        </div>
    );
}
