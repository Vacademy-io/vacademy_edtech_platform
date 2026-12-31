import { useTranslation } from 'react-i18next';
import { Tabs, TabsList, TabsTrigger, TabCount } from '@/components/ui/tabs';

export type LeadListTab = 'leads' | 'history' | 'share' | 'auto';

const TABS: LeadListTab[] = ['leads', 'history', 'share', 'auto'];

/** Underlined section tabs of one lead list; a count shows only when it is known. */
export function LeadListDetailTabs({
    value,
    onChange,
    counts,
}: {
    value: LeadListTab;
    onChange: (tab: LeadListTab) => void;
    counts: Partial<Record<LeadListTab, number | null | undefined>>;
}) {
    const { t, i18n } = useTranslation('audienceManagerCampaignUsersTable');
    return (
        <Tabs value={value} onValueChange={(v) => onChange(v as LeadListTab)}>
            <TabsList aria-label={t('detail.tabs.ariaLabel')} variant="line">
                {TABS.map((tab) => {
                    const count = counts[tab];
                    return (
                        <TabsTrigger key={tab} value={tab} className="group gap-2">
                            {t(`detail.tabs.${tab}`)}
                            {count != null && (
                                <TabCount>{count.toLocaleString(i18n.language)}</TabCount>
                            )}
                        </TabsTrigger>
                    );
                })}
            </TabsList>
        </Tabs>
    );
}
