import { useTranslation } from 'react-i18next';
import { Segmented } from '@/components/design-system/segmented';
import { Tabs, TabsList, TabsTrigger } from '@/components/ui/tabs';

/** Report tabs grouped (Pipeline, Campaigns, Calling, Team, Revenue, Custom). */
const GROUPS: Array<[string, string[]]> = [
    ['pipeline', ['overview', 'centres', 'funnel', 'dispositions', 'followups']],
    ['campaigns', ['sources', 'utm']],
    ['calling', ['calling', 'lead-calls', 'call-intelligence']],
    ['team', ['activity', 'counsellors', 'conversions', 'manager']],
    ['revenue', ['revenue', 'admissions', 'cohort', 'forecast']],
    ['custom', ['custom']],
];

/** tab value → key in the page's own `tabs.*` labels (and `descriptions.*`). */
export const LABEL_KEY: Record<string, string> = {
    overview: 'overview',
    centres: 'centres',
    sources: 'sources',
    utm: 'utm',
    funnel: 'funnel',
    dispositions: 'dispositions',
    calling: 'calling',
    'lead-calls': 'leadCalls',
    'call-intelligence': 'callIntelligence',
    activity: 'activity',
    followups: 'followups',
    counsellors: 'counsellors',
    conversions: 'conversions',
    manager: 'manager',
    revenue: 'revenue',
    admissions: 'admissions',
    cohort: 'cohort',
    forecast: 'forecast',
    custom: 'custom',
};

/**
 * Reports navigation, above the report so the report itself gets the full width.
 * Row 1 picks the group; row 2 picks the report inside it, when there is more than one.
 * Picking a group opens its first report.
 */
export function ReportsRail({
    active,
    onSelect,
    showIntelligence,
    centreTerm,
}: {
    active: string;
    onSelect: (tab: string) => void;
    showIntelligence: boolean;
    /** The institute's word for a centre; undefined hides the by-centre report. */
    centreTerm?: string;
}) {
    const { t } = useTranslation('audienceManagerLeadReportsPage');
    const { t: tp } = useTranslation('crmPages');
    const groups = GROUPS.map(
        ([group, tabs]) =>
            [
                group,
                tabs.filter(
                    (tab) =>
                        (tab !== 'call-intelligence' || showIntelligence) &&
                        (tab !== 'centres' || !!centreTerm)
                ),
            ] as const
    );
    const [activeGroup, activeTabs] =
        groups.find(([, tabs]) => tabs.includes(active)) ?? groups[0]!;

    return (
        <nav className="flex flex-col gap-3">
            <Tabs
                value={activeGroup}
                onValueChange={(next) => {
                    const first = groups.find(([group]) => group === next)?.[1][0];
                    if (first) onSelect(first);
                }}
            >
                <TabsList variant="line">
                    {groups.map(([group]) => (
                        <TabsTrigger key={group} value={group}>
                            {tp(`reports.groups.${group}`)}
                        </TabsTrigger>
                    ))}
                </TabsList>
            </Tabs>
            {activeTabs.length > 1 && (
                <Segmented
                    asTabs
                    value={active}
                    onChange={onSelect}
                    options={activeTabs.map((tab) => ({
                        value: tab,
                        label: t(`tabs.${LABEL_KEY[tab]}`, { centre: centreTerm?.toLowerCase() }),
                    }))}
                />
            )}
        </nav>
    );
}
