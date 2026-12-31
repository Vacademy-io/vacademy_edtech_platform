import { useState, useEffect } from 'react';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { getTerminology } from '@/components/common/layout-container/sidebar/utils';
import { ContentTerms, SystemTerms } from '../NamingSettings';
import { Switch } from '@/components/ui/switch';
import { Label } from '@/components/ui/label';

import { Alert, AlertDescription } from '@/components/ui/alert';
import { Warning, GearSix } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import useLocalStorage from '@/hooks/use-local-storage';
import { StorageKey } from '@/constants/storage/storage';
import { SectionCard } from '@/components/design-system/section-card';
import { PageHeader } from '@/components/design-system/page-header';
import { cn } from '@/lib/utils';

interface TabItem {
    name: string;
    tabId: string;
    module: string;
    isVisible: boolean;
    subItems?: TabItem[];
}

const buildOptionalTab = (t: TFunction): TabItem[] => [
    {
        name: t('tabs.institutePulse'),
        tabId: 'institute-pulse',
        module: 'ENGAGE',
        isVisible: true,
    },
    {
        name: getTerminology(ContentTerms.LiveSession, SystemTerms.LiveSession),
        tabId: 'live-session',
        module: 'ENGAGE',
        isVisible: true,
    },
    {
        name: t('tabs.reports'),
        tabId: 'reports',
        module: 'ENGAGE',
        isVisible: true,
    },
    {
        name: t('tabs.doubtManagement'),
        tabId: 'doubt-management',
        module: 'ENGAGE',
        isVisible: true,
    },
    {
        name: t('tabs.evaluationCentre'),
        tabId: 'evaluation-centre',
        module: 'ASSESS',
        isVisible: true,
        subItems: [
            {
                name: t('tabs.evaluations'),
                tabId: 'evaluations',
                module: 'ASSESS',
                isVisible: true,
            },
            {
                name: t('tabs.evaluationTool'),
                tabId: 'evaluation-tool',
                module: 'ASSESS',
                isVisible: true,
            },
        ],
    },
    {
        name: t('tabs.communityCentre'),
        tabId: 'community-centre',
        module: 'ALL',
        isVisible: true,
    },
];

export default function TabSettings({ isTab = false }: { isTab: boolean }) {
    const { t } = useTranslation('settingsTab');
    const optionalTab = buildOptionalTab(t);
    const [tabSettings, setTabSettings] = useState<TabItem[]>([]);
    const [error, setError] = useState<string | null>(null);
    const [success, setSuccess] = useState<string | null>(null);
    const { setValue, getValue } = useLocalStorage<TabItem[]>(StorageKey.TAB_SETTINGS, []);

    useEffect(() => {
        initializeTabSettings();
    }, []);

    const initializeTabSettings = () => {
        const savedSettings = getValue();

        // If no saved settings exist, use the default optionalTab
        if (!savedSettings || savedSettings.length === 0) {
            setTabSettings(optionalTab);
            setValue(optionalTab); // Save default settings to localStorage
        } else {
            setTabSettings(savedSettings);
        }
    };

    const handleTabToggle = (tabId: string, isVisible: boolean) => {
        setTabSettings((prev) => {
            const updated = prev.map((tab) => {
                if (tab.tabId === tabId) {
                    // If hiding a tab with sub-items, hide all sub-items
                    if (!isVisible && tab.subItems && tab.subItems.length > 0) {
                        return {
                            ...tab,
                            isVisible,
                            subItems: tab.subItems.map((sub) => ({
                                ...sub,
                                isVisible: false, // Hide all sub-items when parent is hidden
                            })),
                        };
                    }
                    // If showing a tab with sub-items, show all sub-items
                    if (isVisible && tab.subItems && tab.subItems.length > 0) {
                        return {
                            ...tab,
                            isVisible,
                            subItems: tab.subItems.map((sub) => ({
                                ...sub,
                                isVisible: true, // Show all sub-items when parent is visible
                            })),
                        };
                    }
                    return { ...tab, isVisible };
                }
                return tab;
            });
            setValue(updated); // Save to localStorage immediately
            return updated;
        });
    };

    const handleSubItemToggle = (parentTabId: string, subItemTabId: string, isVisible: boolean) => {
        // Check if parent tab is visible
        const parentTab = tabSettings.find((tab) => tab.tabId === parentTabId);
        if (!parentTab?.isVisible) {
            setError(t('errors.parentMustBeVisible'));
            setTimeout(() => setError(null), 3000);
            return;
        }

        setTabSettings((prev) => {
            const updated = prev.map((tab) => {
                if (tab.tabId === parentTabId && tab.subItems) {
                    const updatedSubItems = tab.subItems.map((sub) => {
                        if (sub.tabId === subItemTabId) {
                            return { ...sub, isVisible };
                        }
                        return sub;
                    });

                    // If hiding the last visible sub-item, prevent it
                    const visibleSubItems = updatedSubItems.filter((sub) => sub.isVisible);
                    if (visibleSubItems.length === 0) {
                        setError(t('errors.atLeastOneSubItemVisible'));
                        setTimeout(() => setError(null), 3000);
                        return tab; // Return unchanged
                    }

                    return { ...tab, subItems: updatedSubItems };
                }
                return tab;
            });
            setValue(updated); // Save to localStorage immediately
            return updated;
        });
    };

    const handleSaveSettings = () => {
        try {
            setValue(tabSettings);
            setSuccess(t('toasts.saveSuccess'));
            window.location.reload();
            setTimeout(() => setSuccess(null), 2000);
        } catch (error) {
            setError(t('errors.saveFailed'));
            setTimeout(() => setError(null), 2000);
        }
    };

    const getTabSetting = (tabId: string) => {
        return tabSettings.find((tab) => tab.tabId === tabId);
    };

    const getSubItemSetting = (parentTabId: string, subItemTabId: string) => {
        const parentTab = tabSettings.find((tab) => tab.tabId === parentTabId);
        return parentTab?.subItems?.find((sub) => sub.tabId === subItemTabId);
    };

    const handleResetToDefaults = () => {
        setValue(optionalTab);
        setTabSettings(optionalTab); // Update the state immediately
        setSuccess(t('toasts.resetSuccess'));
        setTimeout(() => setSuccess(null), 3000);
    };

    return (
        <div className="space-y-6">
            {isTab && (
                <PageHeader
                    title={t('header.title')}
                    description={t('header.subtitle')}
                    actions={
                        <>
                            <MyButton buttonType="secondary" onClick={handleResetToDefaults}>
                                {t('header.reset')}
                            </MyButton>
                            <MyButton buttonType="primary" onClick={handleSaveSettings}>
                                {t('header.save')}
                            </MyButton>
                        </>
                    }
                />
            )}

            {/* Error Alert */}
            {error && (
                <Alert variant="destructive">
                    <Warning className="size-4" />
                    <AlertDescription>{error}</AlertDescription>
                </Alert>
            )}

            {/* Success Alert */}
            {success && (
                <Alert
                    variant="default"
                    className="border-success-200 bg-success-50 text-success-700"
                >
                    <GearSix className="size-4" />
                    <AlertDescription>{success}</AlertDescription>
                </Alert>
            )}

            <div className="flex flex-col gap-4">
                {optionalTab.map((tab) => {
                    // Show all tabs regardless of module - removed sub_modules dependency
                    const isVisible = getTabSetting(tab.tabId)?.isVisible ?? true;
                    return (
                        <SectionCard
                            key={tab.tabId}
                            title={tab.name}
                            actions={
                                <Switch
                                    aria-label={tab.name}
                                    checked={isVisible}
                                    onCheckedChange={(checked) =>
                                        handleTabToggle(tab.tabId, checked)
                                    }
                                />
                            }
                        >
                            {tab.subItems && tab.subItems.length > 0 && (
                                <div className="flex flex-col">
                                    <p className="text-caption text-neutral-600">
                                        {isVisible
                                            ? t('subItems.hintVisible')
                                            : t('subItems.hintHidden')}
                                    </p>
                                    <div className="mt-1 divide-y divide-neutral-100">
                                        {tab.subItems.map((subItem) => {
                                            const id = `tab-${tab.tabId}-${subItem.tabId}`;
                                            return (
                                                <div
                                                    key={subItem.tabId}
                                                    className="flex items-center justify-between gap-4 py-2.5"
                                                >
                                                    <Label
                                                        htmlFor={id}
                                                        className={cn(
                                                            'text-body',
                                                            !isVisible && 'text-neutral-500'
                                                        )}
                                                    >
                                                        {subItem.name}
                                                    </Label>
                                                    <Switch
                                                        id={id}
                                                        checked={
                                                            getSubItemSetting(
                                                                tab.tabId,
                                                                subItem.tabId
                                                            )?.isVisible ?? true
                                                        }
                                                        disabled={!isVisible}
                                                        onCheckedChange={(checked) =>
                                                            handleSubItemToggle(
                                                                tab.tabId,
                                                                subItem.tabId,
                                                                checked
                                                            )
                                                        }
                                                    />
                                                </div>
                                            );
                                        })}
                                    </div>
                                </div>
                            )}
                        </SectionCard>
                    );
                })}
            </div>
            {!isTab && (
                <div className="flex items-center justify-end gap-2">
                    <MyButton buttonType="secondary" scale="small" onClick={handleResetToDefaults}>
                        {t('footer.reset')}
                    </MyButton>
                    <MyButton buttonType="primary" scale="small" onClick={handleSaveSettings}>
                        {t('footer.save')}
                    </MyButton>
                </div>
            )}
        </div>
    );
}
