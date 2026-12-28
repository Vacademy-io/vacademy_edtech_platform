import { normalizePeriodSearch, type PeriodSearch } from './report-period';

/*
 * The Engagement Dashboard's URL. Everything the page shows lives in it, so a link can be shared:
 *   ?view=action | daily | weekly | overview   absent = the Action Center, unless the link carries an
 *                             engine, a period or numbers=1 (an older report link): then the daily report
 *   ?engine=<engineId>        absent = all engines
 *   ?date= | ?from=&to=       the period (see report-period.ts); on the weekly view `date` is the
 *                             last day of the week; absent = today in the institute time zone
 *   ?numbers=1                the daily report's "All numbers" section is open (absent = closed)
 * Light on purpose (no React): the route file imports it eagerly.
 */

export type DashboardView = 'action' | 'daily' | 'weekly' | 'overview';

export interface DashboardSearch extends PeriodSearch {
    engine?: string;
    view?: 'action' | 'daily' | 'weekly' | 'overview';
    numbers?: 1;
}

/** `?numbers=1` arrives as the number 1 (the router parses it), `true` or `"1"` if typed by hand. */
const isOn = (value: unknown): boolean =>
    value === 1 || value === true || value === '1' || value === 'true';

/** The route's `validateSearch`: unknown values are dropped, so a stale link still opens. */
export const normalizeDashboardSearch = (search: Record<string, unknown>): DashboardSearch => ({
    engine: typeof search.engine === 'string' && search.engine ? search.engine : undefined,
    ...normalizePeriodSearch(search),
    view:
        search.view === 'action' ||
        search.view === 'daily' ||
        search.view === 'weekly' ||
        search.view === 'overview'
            ? search.view
            : undefined,
    numbers: isOn(search.numbers) ? 1 : undefined,
});

/**
 * The view a URL opens. No view is the Action Center (Stage 7), except for a link that names an
 * engine, a period or the open numbers: those were daily-report links before the Action Center
 * existed, and still open the report.
 */
export const viewOfSearch = (search: {
    view?: unknown;
    engine?: unknown;
    date?: unknown;
    from?: unknown;
    numbers?: unknown;
}): DashboardView => {
    if (search.view === 'action') return 'action';
    if (search.view === 'overview') return 'overview';
    if (search.view === 'weekly') return 'weekly';
    if (search.view === 'daily') return 'daily';
    if (search.engine || search.date || search.from || isOn(search.numbers)) return 'daily';
    return 'action';
};

/**
 * The `view` param for a view. Always written, the Action Center included: the engine and period
 * stay in the URL across the views, and without it they would open the daily report.
 */
export const viewPatch = (view: DashboardView): Pick<DashboardSearch, 'view'> => ({ view });

export const isNumbersOpen = (search: { numbers?: unknown }): boolean => isOn(search.numbers);

/** The `numbers` param for the section being open or closed; closed is left out. */
export const numbersPatch = (open: boolean): Pick<DashboardSearch, 'numbers'> => ({
    numbers: open ? 1 : undefined,
});
