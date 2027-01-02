import { useState } from 'react';
import { Lock } from '@phosphor-icons/react';
import { FilterTrigger } from '@/components/design-system/filter-trigger';
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover';
import {
    Command,
    CommandEmpty,
    CommandGroup,
    CommandInput,
    CommandItem,
    CommandList,
} from '@/components/ui/command';
import { cn } from '@/lib/utils';
import { searchGroupedOptions } from './multi-select-search';
import { OptionTick } from '@/components/design-system/option-tick';
import { useTranslation } from 'react-i18next';

export interface MultiSelectOption {
    value: string;
    label: string;
    /**
     * Secondary line under the label — an email, a role. Also folded into the
     * text the search box matches, so two people with the same name stay
     * tellable apart.
     */
    sublabel?: string;
    /** When true, selecting this clears all other selections (acts like "All"). */
    clearAll?: boolean;
    /**
     * Value of the option this one sits under (a lead sub-status under its stage). While the
     * parent is ticked this option shows as included and can't be toggled on its own, and
     * ticking the parent drops any of its children already picked — the parent value alone
     * covers them.
     */
    parent?: string;
}

interface MultiSelectFilterProps {
    /** Display label shown on the trigger when nothing is selected. */
    label: string;
    options: MultiSelectOption[];
    /** Currently selected values. An empty array means "all" (no filter). */
    selected: string[];
    onChange: (values: string[]) => void;
    placeholder?: string;
    /** Width of the button. As wide as its words when left out. */
    widthClass?: string;
    /**
     * Summarize the selection ON the trigger instead of counting it after
     * {@link label}: the chosen option's own label when exactly one is picked,
     * "<n> selected" beyond that.
     *
     * Opt-in, for filter bars that already caption the control with a field
     * `<Label>` above it (e.g. the Call Log's). There "All 1" reads as noise where
     * "Callback" reads as the value; the default label with its count stays right for
     * a toolbar such as Recent Leads.
     */
    showSelectedLabel?: boolean;
    /**
     * Turns the selection inside out: "show only these" becomes "show everything except
     * these". Omit to leave the control exactly as it was. Saves a view from having to
     * list nine statuses to mean "not New" — and from breaking when a tenth is added.
     */
    exclude?: { value: boolean; onChange: (next: boolean) => void; label: string };
    /** Pinned by the route (see pinned-filters.ts): show the value, refuse to change it.
     *  Without this the lock only survived "Clear all" — the dropdown stayed open for
     *  business, so a sub-tab called "Untouched Leads" could be turned into all leads. */
    locked?: boolean;
    /** Shown inside a locked popover so the dead controls explain themselves. */
    lockedHint?: string;
}

/**
 * Generic multi-select combobox for static option lists (tier, SLA, etc.).
 * Stays open while the user checks items, shows a count badge on the trigger.
 * Selecting a clearAll option resets all others.
 */
export function MultiSelectFilter({
    label,
    options,
    selected,
    onChange,
    placeholder,
    widthClass = 'w-auto max-w-52',
    showSelectedLabel = false,
    exclude,
    locked = false,
    lockedHint = 'Fixed by this tab',
}: MultiSelectFilterProps) {
    const { t } = useTranslation('designSystem');
    const [open, setOpen] = useState(false);
    const [search, setSearch] = useState('');

    // Covered by a ticked parent option (only options that declare a parent).
    const isIncluded = (opt: MultiSelectOption) => !!opt.parent && selected.includes(opt.parent);
    const labelByValue = new Map(options.map((o) => [o.value, o.label]));

    // Options with parents are searched here, so each stays under its own parent. Flat lists keep
    // the combobox's own search.
    const isGrouped = options.some((o) => !!o.parent);
    const searching = isGrouped && search.trim() !== '';
    const rows = searchGroupedOptions(options, isGrouped ? search : '');

    const handleOpenChange = (next: boolean) => {
        setOpen(next);
        if (!next) setSearch('');
    };

    const toggle = (opt: MultiSelectOption) => {
        const { value, clearAll } = opt;
        // The route owns this filter; the popover is a read-only view of it.
        if (locked) return;
        if (clearAll) {
            // "All" option — clear every selection
            onChange([]);
            return;
        }
        if (isIncluded(opt)) return;
        if (selected.includes(value)) {
            onChange(selected.filter((v) => v !== value));
        } else {
            const children = new Set(options.filter((o) => o.parent === value).map((o) => o.value));
            onChange([...selected.filter((v) => !children.has(v)), value]);
        }
    };

    const count = selected.length;
    const soleSelectedLabel =
        count === 1 ? options.find((o) => o.value === selected[0])?.label : undefined;
    const triggerLabel =
        showSelectedLabel && count > 0
            ? soleSelectedLabel ?? `${count} ${t('filter.selected')}`
            : label;

    return (
        <Popover open={open} onOpenChange={handleOpenChange}>
            <PopoverTrigger asChild>
                <FilterTrigger
                    role="combobox"
                    aria-expanded={open}
                    aria-label={`Filter by ${label.toLowerCase()}`}
                    label={triggerLabel}
                    count={showSelectedLabel ? 0 : count}
                    active={count > 0}
                    locked={locked}
                    className={widthClass}
                />
            </PopoverTrigger>
            {/* Only the two-line (sublabel) variant needs the extra width; every
                existing call site keeps the width it had. */}
            <PopoverContent
                align="start"
                className={cn('p-0', options.some((opt) => opt.sublabel) ? 'w-64' : 'w-56')}
            >
                <Command shouldFilter={!isGrouped}>
                    {locked ? (
                        <p className="flex items-center gap-1.5 border-b border-neutral-100 px-3 py-2 text-caption text-neutral-500">
                            <Lock className="size-3.5 shrink-0" weight="fill" />
                            {lockedHint}
                        </p>
                    ) : (
                        <CommandInput
                            placeholder={placeholder ?? `${t('filter.search')}…`}
                            className="h-9"
                            value={search}
                            onValueChange={setSearch}
                        />
                    )}
                    <CommandList className="max-h-64 overflow-y-auto">
                        {isGrouped ? (
                            rows.length === 0 && (
                                <p className="py-6 text-center text-sm">{t('filter.none')}</p>
                            )
                        ) : (
                            <CommandEmpty>{t('filter.none')}</CommandEmpty>
                        )}
                        {exclude && !searching && (
                            <CommandItem
                                value="__exclude__"
                                onSelect={() => !locked && exclude.onChange(!exclude.value)}
                                className={cn(
                                    'gap-2 text-neutral-600',
                                    locked ? 'cursor-default opacity-60' : 'cursor-pointer'
                                )}
                            >
                                <OptionTick checked={exclude.value} />
                                {exclude.label}
                            </CommandItem>
                        )}
                        {count > 0 && !locked && !searching && (
                            <CommandItem
                                value="__clear__"
                                onSelect={() => onChange([])}
                                className="cursor-pointer text-neutral-500"
                            >
                                {t('filter.clear')}
                            </CommandItem>
                        )}
                        <CommandGroup>
                            {rows.map(({ option: opt, contextOnly }) => {
                                const included = isIncluded(opt);
                                const checked = opt.clearAll
                                    ? count === 0
                                    : included || selected.includes(opt.value);
                                const parentLabel = opt.parent
                                    ? labelByValue.get(opt.parent)
                                    : undefined;
                                return (
                                    <CommandItem
                                        key={opt.value}
                                        value={[opt.label, opt.sublabel, parentLabel]
                                            .filter(Boolean)
                                            .join(' ')}
                                        // Only here to name the group: skipped by the keyboard, so
                                        // Enter picks the row that actually matches.
                                        disabled={contextOnly}
                                        onSelect={() => toggle(opt)}
                                        className={cn(
                                            opt.parent && 'ps-6',
                                            locked || included
                                                ? 'cursor-default opacity-60'
                                                : 'cursor-pointer'
                                        )}
                                        title={
                                            included && parentLabel
                                                ? `Included in ${parentLabel}`
                                                : undefined
                                        }
                                    >
                                        {/* A real box, not a tick that fades to nothing: with only
                                            the tick, an unticked row showed blank space and the whole
                                            control read as single-select. */}
                                        <OptionTick checked={checked} className="me-2" />
                                        <span className="flex min-w-0 flex-col">
                                            <span className="truncate">{opt.label}</span>
                                            {opt.sublabel && (
                                                <span className="truncate text-xs text-neutral-500">
                                                    {opt.sublabel}
                                                </span>
                                            )}
                                        </span>
                                    </CommandItem>
                                );
                            })}
                        </CommandGroup>
                    </CommandList>
                </Command>
            </PopoverContent>
        </Popover>
    );
}
