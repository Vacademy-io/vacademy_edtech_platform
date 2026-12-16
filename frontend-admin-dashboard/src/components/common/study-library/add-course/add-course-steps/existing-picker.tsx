import { useMemo, useState } from 'react';
import { MagnifyingGlass } from '@phosphor-icons/react';
import { Checkbox } from '@/components/ui/checkbox';
import { Input } from '@/components/ui/input';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import { Tabs, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { cn } from '@/lib/utils';

export type PickMode = 'existing' | 'new';

/** Existing / New switch used by both the session step and the level step. */
export const ExistingNewTabs = ({
    mode,
    onModeChange,
    existingCount,
    noun,
}: {
    mode: PickMode;
    onModeChange: (mode: PickMode) => void;
    existingCount: number;
    /** Singular, already translated: "Session" / "Level". */
    noun: string;
}) => (
    <Tabs value={mode} onValueChange={(value) => onModeChange(value as PickMode)}>
        <TabsList>
            <TabsTrigger value="existing">
                Existing {noun}s{existingCount > 0 ? ` (${existingCount})` : ''}
            </TabsTrigger>
            <TabsTrigger value="new">New {noun}</TabsTrigger>
        </TabsList>
    </Tabs>
);

export interface PickerItem {
    id: string;
    label: string;
    /** Muted text next to the label, e.g. a start date. */
    meta?: string;
    /** Small right-aligned hint, e.g. "12 levels". */
    hint?: string;
}

/**
 * A tick-list of existing sessions or levels. One row per session (or per level),
 * never one per session + level pair, so the admin only ever decides one thing at a time.
 */
export const ExistingPicker = ({
    items,
    selectedIds,
    onSelectedIdsChange,
    emptyText,
    searchPlaceholder,
    single = false,
    idPrefix,
}: {
    items: PickerItem[];
    selectedIds: string[];
    onSelectedIdsChange: (ids: string[]) => void;
    emptyText: string;
    searchPlaceholder: string;
    /** Radio list instead of checkboxes (course limited to one level). */
    single?: boolean;
    idPrefix: string;
}) => {
    const [query, setQuery] = useState('');

    const visibleItems = useMemo(() => {
        const needle = query.trim().toLowerCase();
        if (!needle) return items;
        return items.filter((item) => item.label.toLowerCase().includes(needle));
    }, [items, query]);

    if (items.length === 0) {
        return (
            <p className="rounded-md border border-dashed bg-muted/40 p-4 text-center text-body text-muted-foreground">
                {emptyText}
            </p>
        );
    }

    const visibleIds = visibleItems.map((item) => item.id);
    const allVisibleSelected =
        visibleIds.length > 0 && visibleIds.every((id) => selectedIds.includes(id));

    const toggle = (id: string) => {
        onSelectedIdsChange(
            selectedIds.includes(id) ? selectedIds.filter((x) => x !== id) : [...selectedIds, id]
        );
    };

    const toggleAllVisible = () => {
        if (allVisibleSelected) {
            onSelectedIdsChange(selectedIds.filter((id) => !visibleIds.includes(id)));
        } else {
            onSelectedIdsChange(Array.from(new Set([...selectedIds, ...visibleIds])));
        }
    };

    const rowClass = (selected: boolean) =>
        cn(
            'flex cursor-pointer items-center gap-3 rounded-md border px-3 py-2 transition-colors',
            selected
                ? 'border-primary-300 bg-primary-50'
                : 'border-border bg-card hover:border-primary-200 hover:bg-primary-50/50'
        );

    const rowContent = (item: PickerItem) => (
        <>
            <span className="min-w-0 flex-1 truncate text-body text-foreground">{item.label}</span>
            {item.meta && <span className="text-caption text-muted-foreground">{item.meta}</span>}
            {item.hint && (
                <span className="rounded-full bg-muted px-2 py-0.5 text-caption text-muted-foreground">
                    {item.hint}
                </span>
            )}
        </>
    );

    return (
        <div className="space-y-2">
            {items.length > 6 && (
                <div className="relative">
                    <MagnifyingGlass className="pointer-events-none absolute left-3 top-1/2 size-4 -translate-y-1/2 text-muted-foreground" />
                    <Input
                        value={query}
                        onChange={(e) => setQuery(e.target.value)}
                        placeholder={searchPlaceholder}
                        className="pl-9"
                    />
                </div>
            )}

            {!single && visibleItems.length > 1 && (
                <label className="flex cursor-pointer items-center gap-3 px-1 text-body font-semibold text-foreground">
                    <Checkbox
                        checked={allVisibleSelected}
                        onCheckedChange={toggleAllVisible}
                        className="size-4"
                    />
                    {query.trim() ? 'Select all matching' : 'Select all'}
                    <span className="text-caption font-regular text-muted-foreground">
                        {selectedIds.length} of {items.length} selected
                    </span>
                </label>
            )}

            {visibleItems.length === 0 ? (
                <p className="p-3 text-center text-body text-muted-foreground">
                    Nothing matches “{query.trim()}”.
                </p>
            ) : single ? (
                <RadioGroup
                    value={selectedIds[0] ?? ''}
                    onValueChange={(value) => onSelectedIdsChange(value ? [value] : [])}
                    className="max-h-64 gap-1 overflow-y-auto"
                >
                    {visibleItems.map((item) => (
                        <label
                            key={item.id}
                            htmlFor={`${idPrefix}-${item.id}`}
                            className={rowClass(selectedIds.includes(item.id))}
                        >
                            <RadioGroupItem value={item.id} id={`${idPrefix}-${item.id}`} />
                            {rowContent(item)}
                        </label>
                    ))}
                </RadioGroup>
            ) : (
                <div className="max-h-64 space-y-1 overflow-y-auto">
                    {visibleItems.map((item) => (
                        <label
                            key={item.id}
                            htmlFor={`${idPrefix}-${item.id}`}
                            className={rowClass(selectedIds.includes(item.id))}
                        >
                            <Checkbox
                                id={`${idPrefix}-${item.id}`}
                                checked={selectedIds.includes(item.id)}
                                onCheckedChange={() => toggle(item.id)}
                                className="size-4"
                            />
                            {rowContent(item)}
                        </label>
                    ))}
                </div>
            )}
        </div>
    );
};
