import { useEffect } from 'react';
import { getRouteApi, useNavigate } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { StudentAiSettingsSection } from '@/routes/settings/-components/StudentAiSettingsSection';
import { ChatbotAnalysis } from './ChatbotAnalysis';
import { PageHeader } from '@/components/design-system/page-header';

type StudentAiTab = 'settings' | 'analysis';

const routeApi = getRouteApi('/study-library/student-ai/');

/**
 * LMS → Student AI. Two sub-tabs: the learner-chatbot configuration (the same
 * form as Settings → AI → Student AI, so there is one source of truth) and a
 * read-only analysis of what students actually do with it.
 */
export const StudentAiPage = () => {
    const { setNavHeading } = useNavHeadingStore();
    const { tab } = routeApi.useSearch();
    const navigate = useNavigate();
    const { t } = useTranslation('studyLibraryStudentAiPage');
    const { t: tSettings } = useTranslation('settingsStudentAi');

    useEffect(() => {
        setNavHeading(t('studentAi'));
    }, [setNavHeading, t]);

    return (
        <Tabs
            value={tab}
            onValueChange={(value) =>
                // Keep the active sub-tab in the URL so it survives refresh/back.
                navigate({
                    to: '/study-library/student-ai',
                    search: { tab: value as StudentAiTab },
                    replace: true,
                })
            }
            className="flex flex-col gap-5"
        >
            <PageHeader title={t('studentAi')} description={tSettings('card.description')} />
            <TabsList variant="line">
                <TabsTrigger value="settings">{t('studentAiSettings')}</TabsTrigger>
                <TabsTrigger value="analysis">{t('chatbotAnalysis')}</TabsTrigger>
            </TabsList>

            <TabsContent value="settings" className="mt-0">
                <StudentAiSettingsSection titled={false} />
            </TabsContent>
            <TabsContent value="analysis" className="mt-0">
                <ChatbotAnalysis />
            </TabsContent>
        </Tabs>
    );
};

export default StudentAiPage;
