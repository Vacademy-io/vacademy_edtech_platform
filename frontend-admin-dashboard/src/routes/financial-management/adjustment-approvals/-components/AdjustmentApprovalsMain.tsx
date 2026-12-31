import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { PendingApprovalsTable } from './PendingApprovalsTable';
import { AdjustmentHistoryList } from './AdjustmentHistoryList';
import { Tabs, TabsList, TabsTrigger } from '@/components/ui/tabs';

type Tab = 'PENDING' | 'APPROVED' | 'REJECTED' | 'ALL';

function buildTabs(t: TFunction): { key: Tab; label: string }[] {
    return [
        { key: 'PENDING', label: t('tabs.pending') },
        { key: 'APPROVED', label: t('tabs.approved') },
        { key: 'REJECTED', label: t('tabs.rejected') },
        { key: 'ALL', label: t('tabs.allHistory') },
    ];
}

export function AdjustmentApprovalsMain() {
    const { t } = useTranslation('financialManagementAdjustmentApprovalsMain');
    const TABS = buildTabs(t);
    const [activeTab, setActiveTab] = useState<Tab>('PENDING');

    return (
        <div className="space-y-4">
            <Tabs value={activeTab} onValueChange={(value) => setActiveTab(value as Tab)}>
                <TabsList variant="line">
                    {TABS.map((tab) => (
                        <TabsTrigger key={tab.key} value={tab.key}>
                            {tab.label}
                        </TabsTrigger>
                    ))}
                </TabsList>
            </Tabs>

            {/* Content */}
            {activeTab === 'PENDING' && <PendingApprovalsTable />}
            {activeTab === 'APPROVED' && <AdjustmentHistoryList eventTypes={['APPROVED']} />}
            {activeTab === 'REJECTED' && <AdjustmentHistoryList eventTypes={['REJECTED']} />}
            {activeTab === 'ALL' && <AdjustmentHistoryList />}
        </div>
    );
}
