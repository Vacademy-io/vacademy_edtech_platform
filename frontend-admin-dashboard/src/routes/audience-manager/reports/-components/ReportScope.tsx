import { useTranslation } from 'react-i18next';

type ScopeFilter = 'dates' | 'team' | 'counsellor' | 'list' | 'centre';

/**
 * Which shared filters each report actually reads (checked against each tab's query).
 * Follow-up aging is a live snapshot and the forecast always uses its own trailing
 * window, so dates do not apply to them; UTM reads dates only.
 */
const NO_DATES = new Set(['followups', 'forecast']);
const NO_PEOPLE = new Set(['utm']);
const NOTE: Record<string, string> = {
    calling: 'calling',
    'lead-calls': 'leadCalls',
    followups: 'followups',
    forecast: 'forecast',
};

/**
 * Under the filter bar: which of the filters above this report does not read, so nobody takes a
 * number as filtered when it is not. Nothing when it reads them all.
 */
export function ReportScope({
    tab,
    listApplies,
    centre,
}: {
    tab: string;
    listApplies: boolean;
    /** Left out for an institute without centres. */
    centre?: { label: string; applies: boolean };
}) {
    const { t } = useTranslation('crmPages');
    const uses: Partial<Record<ScopeFilter, boolean>> = {
        dates: !NO_DATES.has(tab),
        team: !NO_PEOPLE.has(tab),
        counsellor: !NO_PEOPLE.has(tab),
        list: listApplies,
        ...(centre && { centre: centre.applies }),
    };
    const unused = (Object.keys(uses) as ScopeFilter[])
        .filter((k) => !uses[k])
        .map((k) => (k === 'centre' ? centre?.label ?? '' : t(`reports.scope.${k}`)));
    const note = NOTE[tab];
    if (unused.length === 0 && !note) return null;
    return (
        <p className="text-caption text-neutral-600">
            {[
                unused.length > 0 && t('reports.scope.unused', { list: unused.join(', ') }),
                note && t(`reports.scope.note.${note}`),
            ]
                .filter(Boolean)
                .join(' · ')}
        </p>
    );
}
