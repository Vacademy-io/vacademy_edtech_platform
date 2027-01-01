/**
 * Settings inside the team menus (2026-12-11).
 *
 * Every Settings screen is also listed under a "Settings" entry at the bottom of
 * the menu of the team that uses it, and opening it there keeps that menu in
 * place. The address stays /settings?selectedTab=…: sign-ins with Google, Meta
 * and YouTube, emails and links across the app return to it. `menu` says which
 * side menu to show; without it (a link, an email, a sign-in coming back) the
 * screen's first team below is used. The rail's gear keeps the full list
 * (`menu=ALL`).
 */
import type { DisplaySettingsData } from '@/types/display-settings';
import type {
    SidebarCategory,
    SidebarItemsType,
} from '@/types/layout-container/layout-container-types';
import { GearSix } from '@phosphor-icons/react';
import { TEAM_SETTINGS_ITEM_ID } from '@/lib/capabilities/rail-groups';
import { SettingsTabs } from '../-constants/terms';
import { SETTINGS_MENU_ALL, type SettingsMenu } from './settings-tab-aliases';

/**
 * A screen two teams use is listed in both; the group that comes first here is
 * the one a plain link opens it in.
 */
export const TEAM_SETTINGS: readonly { group: SidebarCategory; tabs: readonly SettingsTabs[] }[] = [
    {
        group: 'MARKETING',
        tabs: [
            SettingsTabs.Integrations,
            SettingsTabs.UtmSettings,
            SettingsTabs.GtmSettings,
            SettingsTabs.Youtube,
            SettingsTabs.WhatsApp,
            SettingsTabs.Templates,
            SettingsTabs.Notification,
            SettingsTabs.Automations,
        ],
    },
    {
        group: 'CRM',
        tabs: [
            SettingsTabs.LeadSettings,
            SettingsTabs.Integrations,
            SettingsTabs.Telephony,
            SettingsTabs.AiCalling,
            SettingsTabs.CrmIntelligence,
            SettingsTabs.Mentorship,
        ],
    },
    {
        group: 'ADMISSIONS',
        tabs: [
            SettingsTabs.SchoolSettings,
            SettingsTabs.OnboardingSettings,
            SettingsTabs.GuardianSettings,
            SettingsTabs.Referral,
            SettingsTabs.Tnc,
        ],
    },
    {
        group: 'LMS',
        tabs: [
            SettingsTabs.Course,
            SettingsTabs.Lms,
            SettingsTabs.LiveSession,
            SettingsTabs.Assessment,
            SettingsTabs.Certificates,
            SettingsTabs.BadgesRewards,
            SettingsTabs.Engagement,
            SettingsTabs.DoubtManagement,
            SettingsTabs.Mentorship,
            SettingsTabs.SyllabusProgress,
            SettingsTabs.SyllabusTracking,
            SettingsTabs.StudentDisplay,
            SettingsTabs.LearnerActivity,
            SettingsTabs.LearnerCredentials,
            SettingsTabs.ContentProtection,
            SettingsTabs.ClassroomPanels,
        ],
    },
    {
        group: 'FINANCE',
        tabs: [
            SettingsTabs.Payment,
            SettingsTabs.PaymentGateways,
            SettingsTabs.PaymentReminders,
            SettingsTabs.Invoice,
            SettingsTabs.BillingIdentities,
            SettingsTabs.FeeControls,
            SettingsTabs.Coupons,
            SettingsTabs.OneOffDues,
            SettingsTabs.EnrolmentBreaks,
            SettingsTabs.JourneyStatus,
            SettingsTabs.AbsenceFollowup,
        ],
    },
    {
        group: 'ADMIN',
        tabs: [
            SettingsTabs.RoleDisplay,
            SettingsTabs.TeacherScope,
            SettingsTabs.Appearance,
            SettingsTabs.Naming,
            SettingsTabs.WhiteLabel,
            SettingsTabs.AppStatus,
            SettingsTabs.Notification,
            SettingsTabs.PushNotifications,
            SettingsTabs.CustomFields,
            SettingsTabs.Language,
            SettingsTabs.Security,
            SettingsTabs.AiSettings,
            SettingsTabs.AiAccess,
            SettingsTabs.ScheduledReports,
            SettingsTabs.BatchReports,
            SettingsTabs.StorageUsage,
            SettingsTabs.EmailUsage,
            SettingsTabs.LiveClassUsage,
        ],
    },
];

/** Settings pages with an address of their own, and the screen each belongs to. */
export function settingsTabOfPath(pathname: string): SettingsTabs | null {
    if (pathname.startsWith('/settings/leads')) return SettingsTabs.LeadSettings;
    if (pathname.startsWith('/settings/telephony')) return SettingsTabs.Telephony;
    if (pathname.startsWith('/settings/fee-management')) return SettingsTabs.Payment;
    return null;
}

/** Groups that list `tab`, the one a plain link opens first. */
export function teamsOfSettingsTab(tab: string): SidebarCategory[] {
    return TEAM_SETTINGS.filter((t) => (t.tabs as readonly string[]).includes(tab)).map(
        (t) => t.group
    );
}

/**
 * Who may open Settings — the rail gear's rule: an admin (their menu holds the
 * 'settings' item) unless it was switched off, any other role only if switched on.
 */
export function canOpenSettings(
    sidebarItems: readonly Pick<SidebarItemsType, 'id'>[],
    roleDisplay: DisplaySettingsData | null | undefined
): boolean {
    return sidebarItems.some((item) => item.id === 'settings')
        ? roleDisplay?.ui?.showSettings !== false
        : roleDisplay?.ui?.showSettings === true;
}

/**
 * The side menu to show on a settings page: the one it was opened from, else the
 * screen's own team, else the full settings list. A team the person cannot open
 * (hidden, locked, empty) is never picked.
 */
export function settingsMenuFor({
    tab,
    menu,
    canOpen,
    isGroupOpen,
}: {
    tab: string;
    menu?: SettingsMenu;
    canOpen: boolean;
    isGroupOpen: (group: SidebarCategory) => boolean;
}): SidebarCategory | 'SETTINGS' | null {
    // Someone without Settings access can still land on a settings screen through a
    // custom tab in their own menu. They keep that menu and never get the full
    // settings list (null: no settings menu, the caller falls back to the route's own group).
    if (!canOpen) return menu && menu !== SETTINGS_MENU_ALL && isGroupOpen(menu) ? menu : null;
    if (menu === SETTINGS_MENU_ALL) return 'SETTINGS';
    if (menu && isGroupOpen(menu)) return menu;
    return teamsOfSettingsTab(tab).find(isGroupOpen) ?? 'SETTINGS';
}

const isSettingsLink = (link?: string) => link === '/settings' || !!link?.startsWith('/settings?');

/** The same settings link, opening with `group`'s menu kept in place. */
function keepMenu(link: string, group: SidebarCategory): string {
    return `${link}${link.includes('?') ? '&' : '?'}menu=${group}`;
}

/**
 * A group's menu with its "Settings" entry added at the end. Settings links the
 * group already had (Calling → Telephony) keep the group's menu too.
 */
export function withTeamSettings(
    items: SidebarItemsType[],
    group: string,
    /** Screens this institute and person are offered. */
    screens: readonly { tab: string; value: string }[],
    title: string
): SidebarItemsType[] {
    const team = TEAM_SETTINGS.find((t) => t.group === group);
    const own = items.map((item) =>
        item.subItems?.some((s) => isSettingsLink(s.subItemLink))
            ? {
                  ...item,
                  subItems: item.subItems.map((s) =>
                      s.subItemLink && isSettingsLink(s.subItemLink)
                          ? { ...s, subItemLink: keepMenu(s.subItemLink, group as SidebarCategory) }
                          : s
                  ),
              }
            : item
    );
    const offered = (team?.tabs ?? []).flatMap((tab) => screens.find((s) => s.tab === tab) ?? []);
    if (!team || offered.length === 0) return own;
    return [
        ...own,
        {
            id: TEAM_SETTINGS_ITEM_ID,
            icon: GearSix,
            title,
            category: team.group,
            subItems: offered.map((s) => ({
                subItem: s.value,
                subItemLink: keepMenu(`/settings?selectedTab=${s.tab}`, team.group),
                subItemId: `team-settings-${s.tab}`,
            })),
        },
    ];
}
