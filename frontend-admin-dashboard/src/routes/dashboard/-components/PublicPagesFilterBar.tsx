import { useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { CaretDown, X } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { Checkbox } from '@/components/ui/checkbox';
import {
    Command,
    CommandEmpty,
    CommandGroup,
    CommandInput,
    CommandItem,
    CommandList,
} from '@/components/ui/command';
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover';
import { cn } from '@/lib/utils';
import {
    entityKey,
    type PublicPagesLink,
    type PublicPagesTypeFilter,
} from '../-services/public-pages-analytics';

export const PAGE_TYPE_FILTERS: PublicPagesTypeFilter[] = ['invite', 'audience_form', 'product_page'];

/** Colour of each page family, matching the widget's donut and link badges. */
export const PAGE_TYPE_DOT: Record<string, string> = {
    invite: 'bg-primary-500',
    product_page: 'bg-info-500',
    audience_form: 'bg-warning-500',
};

interface Props {
    /** Chosen page families; empty means all. */
    types: PublicPagesTypeFilter[];
    onTypes: (types: PublicPagesTypeFilter[]) => void;
    /** Picked links and forms. */
    picked: PublicPagesLink[];
    onPicked: (picked: PublicPagesLink[]) => void;
    /** Every link and form with activity in the range. */
    entities: PublicPagesLink[];
}

/**
 * Narrows the analytics to any mix of page families (invite links, forms,
 * product pages) and, within them, to any number of links or forms.
 *
 * A picked link narrows only its own family: Invite links + Forms with form X
 * picked shows every invite link and just form X. Picking links with no family
 * chosen shows only those links.
 */
export function PublicPagesFilterBar({ types, onTypes, picked, onPicked, entities }: Props) {
    const { t } = useTranslation('dashboardPublicPagesWidget');
    const [open, setOpen] = useState(false);

    const pickedKeys = useMemo(() => new Set(picked.map(entityKey)), [picked]);

    // The picker lists the chosen families only, grouped by family.
    const groups = useMemo(
        () =>
            PAGE_TYPE_FILTERS.filter((ty) => types.length === 0 || types.includes(ty))
                .map((ty) => ({ type: ty, items: entities.filter((e) => e.pageType === ty) }))
                .filter((g) => g.items.length > 0),
        [entities, types]
    );

    const toggleType = (ty: PublicPagesTypeFilter) => {
        if (types.includes(ty)) {
            onTypes(types.filter((x) => x !== ty));
            // Links of a family that is switched off would otherwise keep it in.
            onPicked(picked.filter((p) => p.pageType !== ty));
        } else {
            onTypes([...types, ty]);
        }
    };

    const togglePicked = (link: PublicPagesLink) => {
        const key = entityKey(link);
        onPicked(
            pickedKeys.has(key) ? picked.filter((p) => entityKey(p) !== key) : [...picked, link]
        );
    };

    const clearAll = () => {
        onTypes([]);
        onPicked([]);
    };

    const triggerLabel =
        picked.length === 1
            ? picked[0]!.name || picked[0]!.entityId
            : picked.length > 1
              ? t('filter.selected', { count: picked.length })
              : types.length === 1
                ? t(`filter.allOf.${types[0]}`)
                : t('filter.allOf.all');

    const hasFilter = types.length > 0 || picked.length > 0;

    return (
        <div className="mt-3 space-y-2">
            <div className="flex flex-wrap items-center gap-2">
                <div
                    role="group"
                    aria-label={t('filter.group')}
                    className="flex items-center gap-0.5 rounded-lg border border-neutral-200 bg-neutral-50 p-0.5"
                >
                    <button
                        type="button"
                        onClick={() => onTypes([])}
                        aria-pressed={types.length === 0}
                        className={cn(
                            'cursor-pointer rounded-md px-2.5 py-1 text-xs font-medium transition-colors',
                            types.length === 0
                                ? 'bg-white text-primary-500 shadow-sm'
                                : 'text-neutral-600 hover:bg-neutral-100'
                        )}
                    >
                        {t('filter.types.all')}
                    </button>
                    {PAGE_TYPE_FILTERS.map((ty) => {
                        const on = types.includes(ty);
                        return (
                            <button
                                key={ty}
                                type="button"
                                onClick={() => toggleType(ty)}
                                aria-pressed={on}
                                className={cn(
                                    'flex cursor-pointer items-center gap-1.5 rounded-md px-2.5 py-1 text-xs font-medium transition-colors',
                                    on
                                        ? 'bg-white text-primary-500 shadow-sm'
                                        : 'text-neutral-600 hover:bg-neutral-100'
                                )}
                            >
                                <span className={cn('size-2 shrink-0 rounded-full', PAGE_TYPE_DOT[ty])} />
                                {t(`filter.types.${ty}`)}
                            </button>
                        );
                    })}
                </div>

                <Popover open={open} onOpenChange={setOpen}>
                    <PopoverTrigger asChild>
                        <MyButton
                            buttonType="secondary"
                            scale="small"
                            aria-label={t('filter.pick')}
                            className="max-w-64"
                        >
                            {picked.length === 1 && (
                                <span
                                    className={cn(
                                        'size-2 shrink-0 rounded-full',
                                        PAGE_TYPE_DOT[picked[0]!.pageType] ?? 'bg-neutral-300'
                                    )}
                                />
                            )}
                            <span className="truncate">{triggerLabel}</span>
                            <CaretDown size={12} className="shrink-0" />
                        </MyButton>
                    </PopoverTrigger>
                    <PopoverContent className="w-80 p-0" align="start">
                        <Command>
                            <CommandInput placeholder={t('filter.search')} />
                            <CommandList>
                                <CommandEmpty>{t('filter.none')}</CommandEmpty>
                                {groups.map((g) => (
                                    <CommandGroup key={g.type} heading={t(`filter.types.${g.type}`)}>
                                        {g.items.map((e) => {
                                            const selected = pickedKeys.has(entityKey(e));
                                            return (
                                                <CommandItem
                                                    key={entityKey(e)}
                                                    // Searchable by name and by code (invite code, audience id).
                                                    value={`${e.name ?? ''} ${e.entityId} ${e.pageType}`}
                                                    // The list stays open so several can be picked in a row.
                                                    onSelect={() => togglePicked(e)}
                                                >
                                                    <Checkbox
                                                        checked={selected}
                                                        tabIndex={-1}
                                                        aria-hidden
                                                        className="pointer-events-none me-2"
                                                    />
                                                    <span
                                                        className={cn(
                                                            'me-2 size-2 shrink-0 rounded-full',
                                                            PAGE_TYPE_DOT[e.pageType] ?? 'bg-neutral-300'
                                                        )}
                                                    />
                                                    <span className="min-w-0 flex-1 truncate">
                                                        {e.name || e.entityId}
                                                    </span>
                                                    <span className="ms-2 shrink-0 text-xs tabular-nums text-neutral-400">
                                                        {e.views.toLocaleString()}
                                                    </span>
                                                </CommandItem>
                                            );
                                        })}
                                    </CommandGroup>
                                ))}
                            </CommandList>
                            {picked.length > 0 && (
                                <div className="flex items-center justify-between border-t border-neutral-100 px-3 py-2">
                                    <span className="text-xs text-neutral-500">
                                        {t('filter.selected', { count: picked.length })}
                                    </span>
                                    <MyButton
                                        buttonType="text"
                                        scale="small"
                                        className="h-auto p-0"
                                        onClick={() => onPicked([])}
                                    >
                                        {t('filter.clearSelection')}
                                    </MyButton>
                                </div>
                            )}
                        </Command>
                    </PopoverContent>
                </Popover>

                {hasFilter && (
                    <MyButton buttonType="text" scale="small" className="h-auto p-0" onClick={clearAll}>
                        {t('filter.clear')}
                    </MyButton>
                )}
            </div>

            {picked.length > 0 && (
                <ul className="flex flex-wrap gap-1.5" aria-label={t('filter.pickedList')}>
                    {picked.map((p) => (
                        <li
                            key={entityKey(p)}
                            className="flex max-w-60 items-center gap-1.5 rounded-full border border-neutral-200 bg-white py-0.5 pe-1 ps-2 text-xs text-neutral-700"
                        >
                            <span
                                className={cn(
                                    'size-2 shrink-0 rounded-full',
                                    PAGE_TYPE_DOT[p.pageType] ?? 'bg-neutral-300'
                                )}
                            />
                            <span className="truncate" title={p.name || p.entityId}>
                                {p.name || p.entityId}
                            </span>
                            <button
                                type="button"
                                onClick={() => togglePicked(p)}
                                aria-label={t('filter.remove', { name: p.name || p.entityId })}
                                className="flex size-4 shrink-0 cursor-pointer items-center justify-center rounded-full text-neutral-400 hover:bg-neutral-100 hover:text-neutral-700"
                            >
                                <X size={10} />
                            </button>
                        </li>
                    ))}
                </ul>
            )}
        </div>
    );
}
