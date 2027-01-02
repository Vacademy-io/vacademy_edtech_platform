import { useEffect, useState } from 'react';
import { createLazyFileRoute } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { PageHeader } from '@/components/design-system/page-header';
import { Tabs, TabsList, TabsTrigger, TabsContent } from '@/components/ui/tabs';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { AICenterProvider } from './-contexts/useAICenterContext';
import { AiToolCards } from './-components/AiToolCards';
import MyResources from './-components/My-Resources-List/MyResources';
import UploadFileMyResourcesComponent from './-components/UploadFileMyResourcesComponent';

export const Route = createLazyFileRoute('/ai-center/')({
    component: () => (
        <LayoutContainer>
            <AICenterProvider>
                <RouteComponent />
            </AICenterProvider>
        </LayoutContainer>
    ),
});

function RouteComponent() {
    const { t } = useTranslation('aiCenterIndex');
    const [selectedTab, setSelectedTab] = useState('myResources');
    const { setNavHeading } = useNavHeadingStore();

    useEffect(() => {
        setNavHeading(t('navHeading'));
    }, [setNavHeading, t]);

    return (
        <>
            <PageHeader title={t('navHeading')} actions={<UploadFileMyResourcesComponent />} />
            <Tabs value={selectedTab} onValueChange={setSelectedTab}>
                <TabsList variant="line" className="mt-4">
                    <TabsTrigger value="myResources">{t('tabMyResources')}</TabsTrigger>
                    <TabsTrigger value="aiTaskList">{t('tabAiTools')}</TabsTrigger>
                </TabsList>
                <TabsContent value="myResources">
                    <MyResources />
                </TabsContent>
                <TabsContent value="aiTaskList" className="flex flex-col gap-8 pt-4">
                    <AiToolCards />
                </TabsContent>
            </Tabs>
        </>
    );
}
