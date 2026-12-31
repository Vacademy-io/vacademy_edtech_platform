import { useTranslation } from 'react-i18next';
import { MagnifyingGlass } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import { useGlobalSearch } from './global-search-store';

const isMac = typeof navigator !== 'undefined' && /Mac|iPhone|iPad/.test(navigator.platform);

/**
 * The search bar in the top bar of every page. It opens the global search
 * palette (sidebar-search.tsx); it is not an input itself, so the palette keeps
 * one place to type and one keyboard model.
 *
 * `bar`: the wide box in the middle of the top bar (laptops and up).
 * `panel`: a compact box at the top of the menu panel, under the institute name.
 * `icon`: a search button for phones and tablets, where the bar would not fit.
 */
export function TopBarSearch({
    variant,
    compact = false,
}: {
    variant: 'bar' | 'panel' | 'icon';
    compact?: boolean;
}) {
    const { t } = useTranslation('sidebarSearch');
    const mounted = useGlobalSearch((s) => s.mounted);
    const setOpen = useGlobalSearch((s) => s.setOpen);
    if (!mounted) return null;

    if (variant === 'icon') {
        return (
            <button
                type="button"
                onClick={() => setOpen(true)}
                aria-label={t('topBarPlaceholder')}
                className="flex size-9 items-center justify-center rounded-md text-neutral-600 transition-colors hover:bg-neutral-200/60 hover:text-neutral-900"
            >
                <MagnifyingGlass className="size-5" />
            </button>
        );
    }

    if (variant === 'panel') {
        return (
            <button
                type="button"
                onClick={() => setOpen(true)}
                className="flex h-9 w-full items-center gap-2 rounded-md border bg-background px-2.5 text-start text-nav font-normal text-neutral-500 transition-colors hover:border-neutral-400 focus-visible:border-primary-500 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring/20"
            >
                <MagnifyingGlass className="size-4 shrink-0" />
                <span className="flex-1 truncate">{t('panelPlaceholder')}</span>
                <kbd className="font-sans text-2xs text-neutral-500">{isMac ? '⌘K' : 'Ctrl K'}</kbd>
            </button>
        );
    }

    return (
        <button
            type="button"
            onClick={() => setOpen(true)}
            className={cn(
                'flex w-full items-center gap-2.5 rounded-lg border bg-background px-3 text-start text-body text-neutral-500 transition-colors',
                'hover:border-neutral-400 focus-visible:border-primary-500 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring/20',
                compact ? 'h-8' : 'h-9'
            )}
        >
            <MagnifyingGlass className="size-4 shrink-0" />
            <span className="flex-1 truncate">{t('topBarPlaceholder')}</span>
            <kbd className="hidden font-sans text-2xs text-neutral-500 xl:inline">
                {isMac ? '⌘K' : 'Ctrl K'}
            </kbd>
        </button>
    );
}
