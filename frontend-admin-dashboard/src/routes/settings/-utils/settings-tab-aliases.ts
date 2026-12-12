import type { SidebarCategory } from '@/types/layout-container/layout-container-types';
import { RAIL_GROUPS } from '@/lib/capabilities/rail-groups';
import { SettingsTabs } from '../-constants/terms';

/** `menu=ALL`: the full settings list (the rail's gear). */
export const SETTINGS_MENU_ALL = 'ALL';
/** Which side menu a settings page shows; see team-settings.ts. */
export type SettingsMenu = SidebarCategory | typeof SETTINGS_MENU_ALL;

const isSettingsMenu = (value: unknown): value is SettingsMenu =>
    value === SETTINGS_MENU_ALL || (RAIL_GROUPS as readonly unknown[]).includes(value);

/**
 * Settings tab ids that were merged into another screen. Links that still name
 * them (bookmarks, older messages, docs) open the screen that replaced them.
 */
export const LEGACY_SETTINGS_TAB_ALIASES: Readonly<Record<string, string>> = {
    // The in-product assistant's and the MCP server's settings became Settings → AI access.
    assistantTools: SettingsTabs.AiAccess,
    mcpServer: SettingsTabs.AiAccess,
};

/** The tab id to open for `tab`: itself, or the screen that replaced it. */
export function canonicalSettingsTab(tab: string): string {
    return Object.prototype.hasOwnProperty.call(LEGACY_SETTINGS_TAB_ALIASES, tab)
        ? (LEGACY_SETTINGS_TAB_ALIASES[tab] as string)
        : tab;
}

/**
 * /settings search params: `selectedTab`, with merged tab ids mapped to their new
 * screen, and `menu` (which side menu stays open) when it names a real one.
 */
export function validateSettingsSearch(search: Record<string, unknown>): {
    selectedTab: string;
    menu?: SettingsMenu;
} {
    const raw =
        typeof search.selectedTab === 'string' && search.selectedTab ? search.selectedTab : '';
    return {
        selectedTab: canonicalSettingsTab(raw || 'tab'),
        ...(isSettingsMenu(search.menu) ? { menu: search.menu } : {}),
    };
}
