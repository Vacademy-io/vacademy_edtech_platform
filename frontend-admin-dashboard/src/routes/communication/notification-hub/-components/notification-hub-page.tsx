import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { OverviewTab } from './overview/overview-tab';
import { InboxPage } from '../../inbox/-components/inbox-page';
import { EmailInboxPanel } from './email-inbox/email-inbox-panel';
import { PageHeader } from '@/components/design-system/page-header';
import { PAGE_MARGIN_X } from '@/components/common/layout-container/page-margin';
import { cn } from '@/lib/utils';

type HubTab = 'overview' | 'whatsapp' | 'email';

export function NotificationHubPage() {
    const { t } = useTranslation('communicationNotificationHubPage');
    const [activeTab, setActiveTab] = useState<HubTab>('overview');

    // Built every render (not memoised) so the labels follow a language switch.
    const tabs: { value: HubTab; label: string }[] = [
        { value: 'overview', label: t('tabs.overview') },
        { value: 'whatsapp', label: t('tabs.whatsapp') },
        { value: 'email', label: t('tabs.email') },
    ];

    return (
        <div className="flex h-full flex-col">
            <PageHeader
                className={cn('shrink-0 pb-2 pt-3 md:pt-4 lg:pt-5', PAGE_MARGIN_X)}
                title={t('title')}
                description={t('subtitle')}
            />
            <Tabs
                value={activeTab}
                onValueChange={(v) => setActiveTab(v as HubTab)}
                className="flex min-h-0 flex-1 flex-col"
            >
                <div className={cn('shrink-0 overflow-x-auto', PAGE_MARGIN_X)}>
                    <TabsList variant="line">
                        {tabs.map((tab) => (
                            <TabsTrigger key={tab.value} value={tab.value}>
                                {tab.label}
                            </TabsTrigger>
                        ))}
                    </TabsList>
                </div>

                <TabsContent value="overview" className="m-0 min-h-0 flex-1 overflow-y-auto">
                    <OverviewTab />
                </TabsContent>

                <TabsContent
                    value="whatsapp"
                    className="m-0 min-h-0 flex-1 overflow-hidden border-t border-neutral-200"
                >
                    <InboxPage />
                </TabsContent>

                <TabsContent
                    value="email"
                    className="m-0 min-h-0 flex-1 overflow-hidden border-t border-neutral-200"
                >
                    <EmailInboxPanel />
                </TabsContent>
            </Tabs>
        </div>
    );
}
