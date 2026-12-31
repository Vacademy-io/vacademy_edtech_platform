import { TabsList, TabsTrigger, TabCount } from '@/components/ui/tabs';
import { ScheduleTestTab } from '@/types/assessments/assessment-list';
import { useTranslation } from 'react-i18next';

const ScheduleTestTabList = ({
    scheduleTestTabsData,
    tabCounts,
}: {
    scheduleTestTabsData: ScheduleTestTab[];
    // Real per-tab counts, populated up front (independent of which tab is open).
    // null = not fetched yet; fall back to the loaded list's total when present.
    tabCounts?: Record<string, number | null>;
}) => {
    const { t } = useTranslation('assessmentScheduleTestTabList');
    // Prefer the independently-fetched count; fall back to the tab's loaded list
    // total, then 0. Keeps badges correct before a tab is ever opened.
    const countFor = (tabValue: string, tabData: ScheduleTestTab | undefined) => {
        const c = tabCounts?.[tabValue];
        if (c !== null && c !== undefined) return c;
        return tabData?.data?.content?.length ? tabData?.data?.total_elements ?? 0 : 0;
    };

    // The dot is red and pulsing only while a test is live.
    const liveDotActive = countFor('liveTests', scheduleTestTabsData[0]) > 0;
    const liveDot = liveDotActive && (
        <span className="relative flex size-2 self-center">
            <span className="absolute inline-flex size-full animate-ping rounded-full bg-danger-400 opacity-75" />
            <span className="relative inline-flex size-2 rounded-full bg-danger-500" />
        </span>
    );

    // The tab strip scrolls instead of overflowing: four tabs at the desktop px-12 are far
    // wider than a phone, which cut "Previous" and "Drafts" off the screen entirely.
    return (
        <TabsList variant="line">
            <TabsTrigger value="liveTests">
                {liveDot}
                <span>{t('tabs.live')}</span>
                <TabCount>{countFor('liveTests', scheduleTestTabsData[0])}</TabCount>
            </TabsTrigger>
            <TabsTrigger value="upcomingTests">
                <span>{t('tabs.upcoming')}</span>
                <TabCount>{countFor('upcomingTests', scheduleTestTabsData[1])}</TabCount>
            </TabsTrigger>
            <TabsTrigger value="previousTests">
                <span>{t('tabs.previous')}</span>
                <TabCount>{countFor('previousTests', scheduleTestTabsData[2])}</TabCount>
            </TabsTrigger>
            <TabsTrigger value="draftTests">
                <span>{t('tabs.drafts')}</span>
                <TabCount>{countFor('draftTests', scheduleTestTabsData[3])}</TabCount>
            </TabsTrigger>
        </TabsList>
    );
};

export default ScheduleTestTabList;
