/**
 * Pages that ride on another page's switch. Fee dues (2026-12-21) shows exactly
 * where Student Fees shows: the server lets in the same roles, so a role without
 * Student Fees must never get the menu entry either.
 *
 * On read, after the role's saved settings are merged with the defaults:
 *  - the follower is shown only while its leader is shown (an admin can still
 *    hide the follower on its own);
 *  - settings saved before the follower existed copy the leader's shown and
 *    locked state, and place the follower right after the leader.
 */
import type { DisplaySettingsData } from '@/types/display-settings';

type Sub = NonNullable<DisplaySettingsData['sidebar'][number]['subTabs']>[number];

export const FOLLOWER_SUB_TABS: {
    tabId: string;
    subId: string;
    leaderId: string;
    route: string;
}[] = [
    {
        tabId: 'membership-management',
        subId: 'fee-dues-sub',
        leaderId: 'student-fees-sub',
        route: '/financial-management/fee-dues',
    },
    {
        tabId: 'membership-management',
        subId: 'course-pricing-sub',
        leaderId: 'payment-dashboard-sub',
        route: '/financial-management/course-pricing',
    },
];

export function applyFollowerSubTabs(
    merged: DisplaySettingsData,
    incoming: Partial<DisplaySettingsData> | null | undefined
): DisplaySettingsData {
    FOLLOWER_SUB_TABS.forEach(({ tabId, subId, leaderId, route }) => {
        const tab = merged.sidebar.find((t) => t.id === tabId);
        const leader = tab?.subTabs?.find((s) => s.id === leaderId);
        if (!tab?.subTabs) return;
        const savedTab = (incoming?.sidebar ?? []).find((t) => t?.id === tabId);
        const saved = (savedTab?.subTabs ?? []).some((s) => s?.id === subId);
        // The sidebar shows a page the settings do not list, so a missing follower is added.
        if (!tab.subTabs.some((s) => s.id === subId)) {
            tab.subTabs = [...tab.subTabs, { id: subId, route, order: 0, visible: false }];
        }
        tab.subTabs = tab.subTabs.map((sub): Sub => {
            if (sub.id !== subId) return sub;
            if (!leader) return { ...sub, visible: false };
            if (!saved) {
                return {
                    ...sub,
                    visible: leader.visible !== false,
                    locked: leader.locked ?? false,
                    order: (leader.order ?? 0) + 0.5,
                };
            }
            return { ...sub, visible: sub.visible !== false && leader.visible !== false };
        });
    });
    return merged;
}
