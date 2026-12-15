import { describe, expect, it } from 'vitest';
import type { SidebarItemsType } from '@/types/layout-container/layout-container-types';
import { isSidebarLinkActive } from '@/components/common/layout-container/sidebar/helper';
import { sectionsForGroup } from '@/lib/capabilities/rail-groups';
import { SETTINGS_TAB_FEATURES } from './settings-entitlements';
import { validateSettingsSearch } from './settings-tab-aliases';
import {
    canOpenSettings,
    settingsMenuFor,
    TEAM_SETTINGS,
    teamsOfSettingsTab,
    withTeamSettings,
} from './team-settings';

const all = () => true;
const screens = Object.keys(SETTINGS_TAB_FEATURES).map((tab) => ({ tab, value: tab }));

describe('team settings', () => {
    it('lists every settings screen in at least one team', () => {
        const missing = screens.filter((s) => s.tab !== 'tab' && !teamsOfSettingsTab(s.tab).length);
        expect(missing).toEqual([]);
    });
    it('lists no screen twice in one team', () => {
        TEAM_SETTINGS.forEach((t) => expect(new Set(t.tabs).size).toBe(t.tabs.length));
    });
    it('shows the shared screens in both teams', () => {
        expect(teamsOfSettingsTab('notification')).toEqual(['MARKETING', 'ADMIN']);
        expect(teamsOfSettingsTab('integrations')).toEqual(['MARKETING', 'CRM']);
        expect(teamsOfSettingsTab('mentorship')).toEqual(['CRM', 'LMS']);
    });
});

describe('which side menu a settings page keeps', () => {
    const menuFor = (tab: string, menu?: never | string, over = {}) =>
        settingsMenuFor({ tab, menu: menu as never, canOpen: true, isGroupOpen: all, ...over });

    it('keeps the team it was opened from', () => {
        expect(menuFor('notification', 'ADMIN')).toBe('ADMIN');
        expect(menuFor('telephony', 'ADMISSIONS')).toBe('ADMISSIONS');
    });
    it('uses the screen’s own team for a plain link or a sign-in coming back', () => {
        expect(menuFor('integrations')).toBe('MARKETING');
        expect(menuFor('youtube')).toBe('MARKETING');
        expect(menuFor('leadSettings')).toBe('CRM');
    });
    it('gives the gear the full list', () => {
        expect(menuFor('integrations', 'ALL')).toBe('SETTINGS');
        expect(menuFor('tab')).toBe('SETTINGS');
    });
    it('never opens a team the person cannot see', () => {
        const noMarketing = { isGroupOpen: (g: string) => g !== 'MARKETING' };
        expect(menuFor('integrations', 'MARKETING', noMarketing)).toBe('CRM');
        expect(menuFor('gtmSettings', undefined, noMarketing)).toBe('SETTINGS');
    });
    it('keeps a custom tab’s own menu for someone without Settings access', () => {
        // Marketing Head: a custom tab opens /settings?selectedTab=integrations&menu=CRM.
        expect(menuFor('integrations', 'CRM', { canOpen: false })).toBe('CRM');
        // Never the full list: the caller falls back to the route's own group.
        expect(menuFor('integrations', undefined, { canOpen: false })).toBeNull();
        expect(menuFor('integrations', 'ALL', { canOpen: false })).toBeNull();
        expect(
            menuFor('integrations', 'CRM', { canOpen: false, isGroupOpen: () => false })
        ).toBeNull();
    });
});

describe('who gets it', () => {
    const admin = [{ id: 'settings' }];
    const ui = (showSettings?: boolean) => ({ ui: { showSettings } }) as never;
    it('follows the gear’s rule', () => {
        expect(canOpenSettings(admin, null)).toBe(true);
        expect(canOpenSettings(admin, ui(false))).toBe(false);
        expect(canOpenSettings([], null)).toBe(false);
        expect(canOpenSettings([], ui(true))).toBe(true);
    });
});

describe('the Settings entry', () => {
    const item = (id: string, link?: string) =>
        ({
            id,
            title: id,
            ...(link ? { subItems: [{ subItem: id, subItemLink: link, subItemId: id }] } : {}),
        }) as SidebarItemsType;

    it('closes the menu, on its own, and lists only offered screens', () => {
        const items = withTeamSettings(
            [item('communications'), item('website')],
            'MARKETING',
            [{ tab: 'integrations', value: 'Ad Integrations' }],
            'Settings'
        );
        expect(items.at(-1)?.subItems).toEqual([
            {
                subItem: 'Ad Integrations',
                subItemLink: '/settings?selectedTab=integrations&menu=MARKETING',
                subItemId: 'team-settings-integrations',
            },
        ]);
        const sections = sectionsForGroup(items, 'MARKETING');
        expect(sections.at(-1)).toMatchObject({ id: null, items: [{ id: 'team-settings' }] });
        expect(sections.some((s) => s.id === 'more')).toBe(false);
    });
    it('is absent without screens or for a group with none', () => {
        expect(withTeamSettings([item('a')], 'MARKETING', [], 'Settings')).toHaveLength(1);
        expect(withTeamSettings([item('a')], 'ERP', screens, 'Settings')).toHaveLength(1);
    });
    it('keeps the menu for settings links a tab already had', () => {
        const [calling] = withTeamSettings(
            [item('calling', '/settings?selectedTab=telephony')],
            'ADMISSIONS',
            [],
            'Settings'
        );
        expect(calling?.subItems?.[0]?.subItemLink).toBe(
            '/settings?selectedTab=telephony&menu=ADMISSIONS'
        );
    });
    it('is highlighted however the screen was reached', () => {
        const link = '/settings?selectedTab=integrations&menu=MARKETING';
        expect(isSidebarLinkActive(link, '/settings', { selectedTab: 'integrations' })).toBe(true);
        expect(isSidebarLinkActive(link, '/settings', { selectedTab: 'youtube' })).toBe(false);
    });
});

describe('the address', () => {
    it('keeps a real menu and drops anything else', () => {
        expect(validateSettingsSearch({ selectedTab: 'youtube', menu: 'CRM' })).toEqual({
            selectedTab: 'youtube',
            menu: 'CRM',
        });
        expect(validateSettingsSearch({ selectedTab: 'youtube', menu: 'x' })).toEqual({
            selectedTab: 'youtube',
        });
    });
});
