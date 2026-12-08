import { useTranslation } from 'react-i18next';
import { MagnifyingGlass } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import { useGlobalSearch } from './global-search-store';

const isMac = typeof navigator !== 'undefined' && /Mac|iPhone|iPad/.test(navigator.platform);

/**
 * The search box in the top bar of every page. It opens the global search
 * palette (sidebar-search.tsx); it is not an input itself, so the palette keeps
 * one place to type and one keyboard model.
 */
export function TopBarSearch({ compact = false }: { compact?: boolean }) {
    const { t } = useTranslation('sidebarSearch');
    const mounted = useGlobalSearch((s) => s.mounted);
    const setOpen = useGlobalSearch((s) => s.setOpen);
    if (!mounted) return null;

    return (
        <>
            {/* Phones: icon only */}
            <button
                type="button"
                onClick={() => setOpen(true)}
                aria-label={t('topBarPlaceholder')}
                className="flex items-center justify-center rounded-full p-1.5 text-neutral-700 hover:bg-neutral-200 md:hidden"
            >
                <MagnifyingGlass className="size-5" weight="bold" />
            </button>
            {/* Wider screens: a search box */}
            <button
                type="button"
                onClick={() => setOpen(true)}
                className={cn(
                    'hidden items-center gap-2 rounded-lg border border-neutral-200 bg-neutral-50 px-3 text-left text-sm text-neutral-500 transition-colors hover:border-primary-300 hover:bg-white md:flex',
                    compact ? 'h-8 w-56' : 'h-10 w-64 lg:w-80'
                )}
            >
                <MagnifyingGlass className="size-4 shrink-0" weight="bold" />
                <span className="flex-1 truncate">{t('topBarPlaceholder')}</span>
                <kbd className="rounded border border-neutral-200 bg-white px-1.5 py-0.5 text-2xs font-medium text-neutral-500">
                    {isMac ? '⌘K' : 'Ctrl K'}
                </kbd>
            </button>
        </>
    );
}
