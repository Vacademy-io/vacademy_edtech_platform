import { TabsList, TabsTrigger, TabCount } from '@/components/ui/tabs';
import { ScheduleTestTab } from '@/types/assessments/assessment-list';
import { useTranslation } from 'react-i18next';

const ScheduleTestTabList = ({
    selectedTab,
    scheduleTestTabsData,
}: {
    selectedTab: string;
    scheduleTestTabsData: ScheduleTestTab[];
}) => {
    const { t } = useTranslation('homeworkCreationScheduleTestTabList');
    return (
        <TabsList variant="line">
            <TabsTrigger value="liveTests">
                <span>{t('tabs.live')}</span>
                <TabCount>
                    {scheduleTestTabsData[0]?.data?.content &&
                    scheduleTestTabsData[0]?.data?.content.length > 0
                        ? scheduleTestTabsData[0]?.data?.total_elements
                        : 0}
                </TabCount>
            </TabsTrigger>
            <TabsTrigger value="upcomingTests">
                <span>{t('tabs.upcoming')}</span>
                <TabCount>
                    {scheduleTestTabsData[1]?.data?.content?.length
                        ? scheduleTestTabsData[1]?.data?.total_elements ?? 0
                        : 0}
                </TabCount>
            </TabsTrigger>
            <TabsTrigger value="previousTests">
                <span>{t('tabs.previous')}</span>
                <TabCount>
                    {scheduleTestTabsData[2]?.data?.content?.length
                        ? scheduleTestTabsData[2]?.data?.total_elements ?? 0
                        : 0}
                </TabCount>
            </TabsTrigger>
            <TabsTrigger value="draftTests">
                <span>{t('tabs.drafts')}</span>
                <TabCount>
                    {scheduleTestTabsData[3]?.data?.content?.length
                        ? scheduleTestTabsData[3]?.data?.total_elements ?? 0
                        : 0}
                </TabCount>
            </TabsTrigger>
        </TabsList>
    );
};

export default ScheduleTestTabList;
