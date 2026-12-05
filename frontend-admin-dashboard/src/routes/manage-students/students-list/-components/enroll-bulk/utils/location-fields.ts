/**
 * Country → State → City handling for the manual "Enroll learner" form.
 *
 * Institutes create these as ordinary custom fields, and the field settings
 * keep them in whatever order they were added (VetEd's list has State, then
 * City, then Country). The learner invite form shows them as one block —
 * Country, then a State picker filled from the chosen country, then City — so
 * the admin form follows the same rules here. State names come from the same
 * `country-region-data` set the invite form uses, so a learner enrolled by an
 * admin gets the same state value as one who enrolled through an invite.
 */

export type LocationKind = 'country' | 'state' | 'city';

/** [countryName, isoCode, [regionName, regionCode][]] — the country-region-data shape. */
export type CountryRegionTuple = readonly [string, string, ReadonlyArray<readonly [string, string?]>];

interface NamedField {
    id: string;
    name: string;
}

const KIND_PATTERNS: Array<[LocationKind, RegExp]> = [
    ['country', /\bcountry\b/],
    ['state', /\b(state|province)\b/],
    ['city', /\b(city|town|suburb)\b/],
];

/** Which location part a field holds, judged by its name ("City/Village" is a city). */
export const locationKindOf = (name: string | null | undefined): LocationKind | null => {
    const n = (name ?? '').toLowerCase();
    if (!n || n.includes('code')) return null;
    for (const [kind, pattern] of KIND_PATTERNS) {
        if (pattern.test(n)) return kind;
    }
    return null;
};

/** The first field of each location kind, by id. */
export const findLocationFieldIds = (
    fields: NamedField[]
): Partial<Record<LocationKind, string>> => {
    const ids: Partial<Record<LocationKind, string>> = {};
    for (const f of fields) {
        const kind = locationKindOf(f.name);
        if (kind && !ids[kind]) ids[kind] = f.id;
    }
    return ids;
};

/**
 * Pull Country, State and City together, in that order, at the slot of
 * whichever of them came first. Every other field keeps its place. A form
 * with fewer than two of them is returned as it was.
 */
export const orderLocationFields = <T extends NamedField>(fields: T[]): T[] => {
    const ids = findLocationFieldIds(fields);
    const groupIds = (['country', 'state', 'city'] as const)
        .map((k) => ids[k])
        .filter((id): id is string => !!id);
    if (groupIds.length < 2) return fields;

    const inGroup = new Set(groupIds);
    const firstSlot = fields.findIndex((f) => inGroup.has(f.id));
    const rest = fields.filter((f) => !inGroup.has(f.id));
    const group = groupIds.map((id) => fields.find((f) => f.id === id)!);
    // Slot among the remaining fields = how many non-group fields came before it.
    const insertAt = fields.slice(0, firstSlot).filter((f) => !inGroup.has(f.id)).length;
    return [...rest.slice(0, insertAt), ...group, ...rest.slice(insertAt)];
};

const normalise = (s: string) =>
    s
        .normalize('NFD')
        .replace(/[̀-ͯ]/g, '')
        .toLowerCase()
        .replace(/[^a-z0-9]+/g, ' ')
        .trim();

let englishRegionNames: Intl.DisplayNames | null | undefined;
const displayNameOf = (code: string): string | undefined => {
    if (englishRegionNames === undefined) {
        try {
            englishRegionNames = new Intl.DisplayNames(['en'], { type: 'region' });
        } catch {
            englishRegionNames = null;
        }
    }
    try {
        return englishRegionNames?.of(code) ?? undefined;
    } catch {
        return undefined;
    }
};

/**
 * Find a country in the data set from whatever an institute's Country field
 * stores: the data set's own name ("Åland Islands"), a plain spelling
 * ("Aland Islands"), the common English name ("Iran" for "Iran, Islamic
 * Republic of") or an ISO code ("AU").
 */
export const findCountry = (
    value: string | null | undefined,
    data: ReadonlyArray<CountryRegionTuple>
): CountryRegionTuple | undefined => {
    const raw = (value ?? '').trim();
    if (!raw) return undefined;
    if (/^[a-z]{2}$/i.test(raw)) {
        const byCode = data.find((c) => c[1] === raw.toUpperCase());
        if (byCode) return byCode;
    }
    const target = normalise(raw);
    return (
        data.find((c) => normalise(c[0]) === target) ??
        data.find((c) => {
            const shown = displayNameOf(c[1]);
            return !!shown && normalise(shown) === target;
        }) ??
        data.find((c) => normalise(c[0].split(',')[0] ?? '') === target)
    );
};

/** State names for the chosen country, or [] when the country is unknown. */
export const statesForCountry = (
    countryValue: string | null | undefined,
    data: ReadonlyArray<CountryRegionTuple>
): string[] => findCountry(countryValue, data)?.[2].map((r) => r[0]) ?? [];

let regionDataPromise: Promise<ReadonlyArray<CountryRegionTuple>> | null = null;

/** Loads the country/state list on first use so it stays out of the main bundle. */
export const loadCountryRegionData = (): Promise<ReadonlyArray<CountryRegionTuple>> => {
    if (!regionDataPromise) {
        regionDataPromise = import('country-region-data')
            .then((m) => m.allCountries as unknown as ReadonlyArray<CountryRegionTuple>)
            .catch((err) => {
                regionDataPromise = null;
                throw err;
            });
    }
    return regionDataPromise;
};
