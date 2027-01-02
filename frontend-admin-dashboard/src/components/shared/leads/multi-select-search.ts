import type { MultiSelectOption } from './multi-select-filter';

export interface GroupedSearchRow {
    option: MultiSelectOption;
    /** Shown only to name the group of a matching child; it does not match the search itself. */
    contextOnly: boolean;
}

/**
 * Search over options that sit under a parent (lead sub-statuses under their stage).
 *
 * The combobox's built-in search can't be used for these: it is fuzzy ("sale" matches
 * "Switched Off" through its stage "Not Available", s-a-l-e in order) and it re-sorts rows by
 * score, so a sub-status ends up indented under a stage it does not belong to.
 *
 * Plain "contains" match, original order kept. A matching child always comes with its parent, and
 * a matching parent brings all its children.
 */
export function searchGroupedOptions(
    options: MultiSelectOption[],
    query: string
): GroupedSearchRow[] {
    const needle = query.trim().toLowerCase();
    if (!needle) return options.map((option) => ({ option, contextOnly: false }));

    const matches = (o: MultiSelectOption) =>
        `${o.label} ${o.sublabel ?? ''}`.toLowerCase().includes(needle);
    const matched = new Set(options.filter(matches).map((o) => o.value));
    const parentsOfMatches = new Set(
        options.filter((o) => o.parent && matched.has(o.value)).map((o) => o.parent)
    );

    return options
        .filter(
            (o) =>
                matched.has(o.value) ||
                parentsOfMatches.has(o.value) ||
                (!!o.parent && matched.has(o.parent))
        )
        .map((option) => ({
            option,
            contextOnly: !matched.has(option.value) && parentsOfMatches.has(option.value),
        }));
}
