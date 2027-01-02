import { useCallback, useMemo } from 'react';
import { useTranslation } from 'react-i18next';
import type { DisplaySettingsData } from '@/types/display-settings';
import type { SidebarItemsType } from '@/types/layout-container/layout-container-types';
import { useEntitlement } from '@/lib/capabilities/use-entitlement';
import { getAvailableSettingsTabs } from '@/routes/settings/-utils/utils';
import { filterSettingsTabs } from '@/routes/settings/-utils/settings-entitlements';
import { canOpenSettings, withTeamSettings } from '@/routes/settings/-utils/team-settings';

/**
 * Adds a group's "Settings" entry to its menu items, for people who may open
 * Settings. Same screens as the full list: only what the plan includes.
 */
export function useTeamSettings(
    sidebarItems: SidebarItemsType[],
    roleDisplay: DisplaySettingsData | null | undefined
): (items: SidebarItemsType[], group: string) => SidebarItemsType[] {
    const { t } = useTranslation('categoryRail');
    const entitlement = useEntitlement();
    const canOpen = canOpenSettings(sidebarItems, roleDisplay);
    const screens = useMemo(
        () => (canOpen ? filterSettingsTabs(getAvailableSettingsTabs(), entitlement) : []),
        [canOpen, entitlement]
    );
    return useCallback(
        (items, group) =>
            items.length === 0 ? items : withTeamSettings(items, group, screens, t('settings')),
        [screens, t]
    );
}
