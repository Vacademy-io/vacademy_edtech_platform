import { createLazyFileRoute, useNavigate } from '@tanstack/react-router';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { useEffect, useState } from 'react';
import { SettingsTabs } from './-constants/terms';
import { getAvailableSettingsTabs } from './-utils/utils';
import {
    filterSettingsTabs,
    isSettingsTabEntitled,
    resolveSettingsTab,
} from './-utils/settings-entitlements';
import { useEntitlement } from '@/lib/capabilities/use-entitlement';
import { SETTINGS_MENU_ALL, type SettingsMenu } from './-utils/settings-tab-aliases';
import { teamsOfSettingsTab } from './-utils/team-settings';
import { useRailGroupLabel } from '@/hooks/useRailGroupLabel';
import { Route as SettingsRoute } from '.';
import { SettingsScreenName } from '@/components/settings/shell/settings-screen-header';

export const Route = createLazyFileRoute('/settings/')({
    component: () => (
        <LayoutContainer>
            <RouteComponent />
        </LayoutContainer>
    ),
});

const SafeRouteSearch = (): { selectedTab?: string; menu?: SettingsMenu } => {
    try {
        return SettingsRoute.useSearch() as { selectedTab?: string; menu?: SettingsMenu };
    } catch (error) {
        // Return a default object if the hook fails
        return { selectedTab: SettingsTabs.RoleDisplay };
    }
};

function RouteComponent() {
    const searchParams = SafeRouteSearch();
    const menu = searchParams.menu;
    const [selectedTab, setSelectedTab] = useState<string>(SettingsTabs.RoleDisplay);
    const { setNavHeading } = useNavHeadingStore();
    const entitlement = useEntitlement();
    const navigate = useNavigate();

    // Sync selectedTab with URL search params when they change
    useEffect(() => {
        if (searchParams.selectedTab) {
            setSelectedTab(searchParams.selectedTab);
        }
    }, [searchParams.selectedTab]);

    // Find the active tab component. Falls back to Display Settings (not
    // availableTabs[0]) when selectedTab is the 'tab' sentinel used by the
    // bare Settings rail icon — a deliberate default, not array order. MANAGED:
    // screens outside the plan are not offered, and a deep link to one falls
    // back the same way.
    const availableTabs = filterSettingsTabs(getAvailableSettingsTabs(), entitlement);
    const activeTabConfig = resolveSettingsTab(selectedTab, availableTabs);
    const outsidePlan =
        !!searchParams.selectedTab && !isSettingsTabEntitled(searchParams.selectedTab, entitlement);
    const fallbackTab = activeTabConfig?.tab;

    // Point the URL at the screen actually shown, so the settings nav highlights it.
    useEffect(() => {
        if (outsidePlan && fallbackTab) {
            navigate({
                to: '/settings',
                search: { selectedTab: fallbackTab, menu },
                replace: true,
            });
        }
    }, [outsidePlan, fallbackTab, menu, navigate]);

    // "Marketing · Ad Integrations" when the screen sits in a team's menu.
    const groupLabel = useRailGroupLabel();
    const team =
        menu === SETTINGS_MENU_ALL || selectedTab === SettingsTabs.Tab
            ? undefined
            : menu ?? teamsOfSettingsTab(activeTabConfig?.tab ?? '')[0];
    const heading =
        team && activeTabConfig ? `${groupLabel(team)} · ${activeTabConfig.value}` : 'Settings';
    useEffect(() => {
        setNavHeading(heading);
    }, [heading, setNavHeading]);

    const ActiveComponent = activeTabConfig?.component;

    return (
        <SettingsScreenName.Provider value={activeTabConfig?.value ?? null}>
            {ActiveComponent && <ActiveComponent isTab={true} />}
        </SettingsScreenName.Provider>
    );
}
