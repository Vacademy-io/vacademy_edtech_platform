import { useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { CaretDown, Check } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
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
import type { PublicPagesLink, PublicPagesTypeFilter } from '../-services/public-pages-analytics';

export type TypeFilter = 'all' | PublicPagesTypeFilter;

export const TYPE_FILTERS: TypeFilter[] = ['all', 'invite', 'audience_form', 'product_page'];

/** Colour of each page family, matching the widget's donut and link badges. */
export const PAGE_TYPE_DOT: Record<string, string> = {
    invite: 'bg-primary-500',
    product_page: 'bg-info-500',
    audience_form: 'bg-warning-500',
};

interface Props {
    type: TypeFilter;
    onType: (type: TypeFilter) => void;
    entity: PublicPagesLink | null;
    onEntity: (entity: PublicPagesLink | null) => void;
    /** Every link and form with activity in the range. */
    entities: PublicPagesLink[];
}

/**
 * Narrows the public-pages widget to one page family (invite links, forms,
 * product pages) and, within it, to one link or form, picked from those that
 * had activity in the range.
 */
export function PublicPagesFilterBar({ type, onType, entity, onEntity, entities }: Props) {
    const { t } = useTranslation('dashboardPublicPagesWidget');
    const [open, setOpen] = useState(false);

    const options = useMemo(
        () => (type === 'all' ? entities : entities.filter((e) => e.pageType === type)),
        [entities, type]
    );

    const label = entity ? entity.name || entity.entityId : t(`filter.allOf.${type}`);

    return (
        <div className="mt-3 flex flex-wrap items-center gap-2">
            <div
                role="group"
                aria-label={t('filter.group')}
                className="flex items-center gap-0.5 rounded-lg border border-neutral-200 bg-neutral-50 p-0.5"
            >
                {TYPE_FILTERS.map((f) => (
                    <button
                        key={f}
                        type="button"
                        onClick={() => {
                            onType(f);
                            onEntity(null);
                        }}
                        aria-pressed={type === f}
                        className={cn(
                            'cursor-pointer rounded-md px-2.5 py-1 text-xs font-medium transition-colors',
                            type === f
                                ? 'bg-white text-primary-500 shadow-sm'
                                : 'text-neutral-600 hover:bg-neutral-100'
                        )}
                    >
                        {t(`filter.types.${f}`)}
                    </button>
                ))}
            </div>

            <Popover open={open} onOpenChange={setOpen}>
                <PopoverTrigger asChild>
                    <MyButton
                        buttonType="secondary"
                        scale="small"
                        aria-label={t('filter.pick')}
                        className="max-w-64"
                    >
                        {entity && (
                            <span
                                className={cn(
                                    'size-2 shrink-0 rounded-full',
                                    PAGE_TYPE_DOT[entity.pageType] ?? 'bg-neutral-300'
                                )}
                            />
                        )}
                        <span className="truncate">{label}</span>
                        <CaretDown size={12} className="shrink-0" />
                    </MyButton>
                </PopoverTrigger>
                <PopoverContent className="w-80 p-0" align="start">
                    <Command>
                        <CommandInput placeholder={t('filter.search')} />
                        <CommandList>
                            <CommandEmpty>{t('filter.none')}</CommandEmpty>
                            <CommandGroup>
                                <CommandItem
                                    value="__all__"
                                    onSelect={() => {
                                        onEntity(null);
                                        setOpen(false);
                                    }}
                                >
                                    <Check
                                        size={14}
                                        className={cn('me-2', entity ? 'opacity-0' : 'opacity-100')}
                                    />
                                    {t(`filter.allOf.${type}`)}
                                </CommandItem>
                                {options.map((e) => {
                                    const selected =
                                        entity?.entityId === e.entityId && entity?.pageType === e.pageType;
                                    return (
                                        <CommandItem
                                            key={`${e.pageType}:${e.entityId}`}
                                            // Searchable by name and by code (invite code, audience id).
                                            value={`${e.name ?? ''} ${e.entityId} ${e.pageType}`}
                                            onSelect={() => {
                                                onType(e.pageType as PublicPagesTypeFilter);
                                                onEntity(e);
                                                setOpen(false);
                                            }}
                                        >
                                            <Check
                                                size={14}
                                                className={cn('me-2 shrink-0', selected ? 'opacity-100' : 'opacity-0')}
                                            />
                                            <span
                                                className={cn(
                                                    'me-2 size-2 shrink-0 rounded-full',
                                                    PAGE_TYPE_DOT[e.pageType] ?? 'bg-neutral-300'
                                                )}
                                            />
                                            <span className="min-w-0 flex-1 truncate">{e.name || e.entityId}</span>
                                            {type === 'all' && (
                                                <span className="ms-2 shrink-0 text-xs text-neutral-400">
                                                    {t(`pageTypes.${e.pageType}`, { defaultValue: e.pageType })}
                                                </span>
                                            )}
                                        </CommandItem>
                                    );
                                })}
                            </CommandGroup>
                        </CommandList>
                    </Command>
                </PopoverContent>
            </Popover>
        </div>
    );
}
