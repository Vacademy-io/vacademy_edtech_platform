import { useTranslation } from 'react-i18next';
import { ListMagnifyingGlass, MagnifyingGlass } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import { useGlobalSearch } from './global-search-store';

const isMac = typeof navigator !== 'undefined' && /Mac|iPhone|iPad/.test(navigator.platform);

/**
 * The search bar in the top bar of every page. It opens the global search
 * palette (sidebar-search.tsx); it is not an input itself, so the palette keeps
 * one place to type and one keyboard model.
 *
 * `bar`: the wide box in the middle of the top bar (tablets and up).
 * `icon`: a search button for phones, where the bar would not fit.
 */
export function TopBarSearch({
    variant,
    compact = false,
}: {
    variant: 'bar' | 'icon';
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
                className="flex items-center justify-center rounded-full p-1.5 text-neutral-700 hover:bg-neutral-200"
            >
                <MagnifyingGlass className="size-5" weight="bold" />
            </button>
        );
    }

    return (
        <button
            type="button"
            onClick={() => setOpen(true)}
            className={cn(
                'group flex w-full items-center gap-3 rounded-lg border border-neutral-300 bg-white px-3 text-left text-sm text-neutral-500 shadow-sm transition-colors',
                'hover:border-primary-400 focus-visible:border-primary-500 focus-visible:outline-none focus-visible:ring-4 focus-visible:ring-primary-100',
                compact ? 'h-9' : 'h-11'
            )}
        >
            <ListMagnifyingGlass className="size-5 shrink-0 text-neutral-600" />
            <span className="flex-1 truncate">{t('topBarPlaceholder')}</span>
            <kbd className="hidden rounded border border-neutral-200 bg-neutral-50 px-1.5 py-0.5 text-2xs font-medium text-neutral-500 xl:inline">
                {isMac ? '⌘K' : 'Ctrl K'}
            </kbd>
        </button>
    );
}
