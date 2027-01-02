/**
 * Show / hide one left-menu group or tab in a role's display settings. Used by
 * the quick "Who sees this?" dialog (right-click in the menu); Display Settings
 * stays the place for locks, order and sub-tabs.
 */
import type { DisplaySettingsData } from '@/types/display-settings';
import { RAIL_GROUPS } from '@/lib/capabilities/rail-groups';
import type { SidebarCategory } from '@/types/layout-container/layout-container-types';

export type MenuTarget = { kind: 'group'; id: SidebarCategory } | { kind: 'tab'; id: string };

/** Whether the role currently shows the group or tab. Missing = shown (defaults). */
export function isShownForRole(settings: DisplaySettingsData, target: MenuTarget): boolean {
    if (target.kind === 'group') {
        return settings.sidebarCategories?.find((c) => c.id === target.id)?.visible !== false;
    }
    return settings.sidebar?.find((t) => t.id === target.id)?.visible !== false;
}

/** A copy of `settings` with the group or tab shown or hidden. */
export function withShown(
    settings: DisplaySettingsData,
    target: MenuTarget,
    shown: boolean
): DisplaySettingsData {
    if (target.kind === 'tab') {
        const sidebar = settings.sidebar ?? [];
        const exists = sidebar.some((t) => t.id === target.id);
        return {
            ...settings,
            sidebar: exists
                ? sidebar.map((t) => (t.id === target.id ? { ...t, visible: shown } : t))
                : sidebar,
        };
    }

    const cats = [...(settings.sidebarCategories ?? [])];
    const idx = cats.findIndex((c) => c.id === target.id);
    if (idx === -1) {
        cats.push({
            id: target.id,
            visible: shown,
            default: false,
            order: RAIL_GROUPS.indexOf(target.id),
        });
    } else {
        cats[idx] = { ...cats[idx]!, visible: shown };
    }
    // Hiding the landing group: land on the first group still shown instead.
    const landing = cats.find((c) => c.default);
    if (!shown && landing?.id === target.id) {
        const next = [...cats]
            .filter((c) => c.visible !== false && c.id !== target.id)
            .sort((a, b) => (a.order ?? 0) - (b.order ?? 0))[0];
        if (next) {
            for (let i = 0; i < cats.length; i++) {
                cats[i] = { ...cats[i]!, default: cats[i]!.id === next.id };
            }
        }
    }
    return { ...settings, sidebarCategories: cats };
}
