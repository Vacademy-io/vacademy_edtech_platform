/**
 * Rail groups — the team-based groups of the admin sidebar (2026-12-07).
 *
 * Sales · Admissions · Marketing · Academics · Finance · People · Store · Admin
 *
 * A tab has one home group (`item.category`) and may also be listed in other
 * groups (`item.alsoIn`) when two teams use it. A single sub-tab can be listed
 * in another group too (`subItem.alsoIn`): that group then shows the parent tab
 * with just those sub-tabs. Visibility and lock settings stay per tab — a tab
 * hidden for a role is hidden in every group it appears in.
 *
 * Pure helpers only (no React), shared by the rail, panel, flyout, ⌘K search,
 * route sync, nav access and Display Settings.
 */
import type {
    SidebarCategory,
    SidebarItemsType,
} from '@/types/layout-container/layout-container-types';

/** Rail order for a role that never saved its own. AI is not drawn (retired). */
export const RAIL_GROUPS: readonly SidebarCategory[] = [
    'CRM',
    'ADMISSIONS',
    'MARKETING',
    'LMS',
    'FINANCE',
    'ERP',
    'COMMERCE',
    'ADMIN',
];

/** Groups no longer on the rail, read as the group their tabs moved to. */
const RETIRED_GROUPS: Partial<Record<SidebarCategory, SidebarCategory>> = { AI: 'LMS' };

const KNOWN = new Set<string>([...RAIL_GROUPS, 'AI']);

/**
 * The rail group a stored category means today. Unknown or missing → Sales
 * (CRM), which is what every `category || 'CRM'` fallback did before.
 */
export function resolveGroup(category?: string | null): SidebarCategory {
    const g = (category && KNOWN.has(category) ? category : 'CRM') as SidebarCategory;
    return RETIRED_GROUPS[g] ?? g;
}

/** Groups that list the whole tab: home group first, then `alsoIn`. */
export function tabGroups(item: Pick<SidebarItemsType, 'category' | 'alsoIn'>): SidebarCategory[] {
    const out: SidebarCategory[] = [resolveGroup(item.category)];
    for (const g of item.alsoIn ?? []) {
        const r = resolveGroup(g);
        if (!out.includes(r)) out.push(r);
    }
    return out;
}

/** Every group the tab shows up in, including groups reached only through a sub-tab. */
export function itemGroups(item: SidebarItemsType): SidebarCategory[] {
    const out = tabGroups(item);
    for (const sub of item.subItems ?? []) {
        for (const g of sub.alsoIn ?? []) {
            const r = resolveGroup(g);
            if (!out.includes(r)) out.push(r);
        }
    }
    return out;
}

/** Groups a sub-tab shows up in: its parent's groups plus its own `alsoIn`. */
export function subItemGroups(
    item: SidebarItemsType,
    sub: NonNullable<SidebarItemsType['subItems']>[number]
): SidebarCategory[] {
    const out = tabGroups(item);
    for (const g of sub.alsoIn ?? []) {
        const r = resolveGroup(g);
        if (!out.includes(r)) out.push(r);
    }
    return out;
}

/**
 * The tab as group `group` shows it, or null when the group does not list it.
 * In a group reached only through sub-tabs, the tab keeps just those sub-tabs.
 */
export function itemForGroup(
    item: SidebarItemsType,
    group: SidebarCategory
): SidebarItemsType | null {
    if (tabGroups(item).includes(group)) return item;
    const subs = (item.subItems ?? []).filter((s) =>
        (s.alsoIn ?? []).some((g) => resolveGroup(g) === group)
    );
    if (subs.length === 0) return null;
    return { ...item, subItems: subs };
}

/**
 * The panel's list for one group (Settings is drawn on its own, never here).
 * Each entry carries `category: group`, so a shared tab takes the colour of the
 * group it is shown in and is recorded in Recent under that group.
 */
export function itemsForGroup(
    items: SidebarItemsType[],
    group: SidebarCategory,
    instituteId: string | undefined
): SidebarItemsType[] {
    const out: SidebarItemsType[] = [];
    for (const item of items) {
        if (item.id === 'settings') continue;
        if (item.showForInstitute && item.showForInstitute !== instituteId) continue;
        const shown = itemForGroup(item, group);
        if (shown) out.push(shown.category === group ? shown : { ...shown, category: group });
    }
    return out;
}

// ─── Saved settings from before the regroup ────────────────────────────────

/**
 * Home group of each tab BEFORE 2026-12-07, for tabs whose home changed. Tabs
 * not listed kept their group. Used only to read settings saved before then.
 */
const PRE_REGROUP_HOME: Record<string, SidebarCategory> = {
    admissions: 'CRM',
    'fee-management': 'CRM',
    'membership-management': 'CRM',
    communications: 'CRM',
    'engagement-engines': 'CRM',
    'website-forms-performance': 'CRM',
    'manage-institute': 'CRM',
    automations: 'CRM',
    'admin-activity-logs': 'CRM',
    'live-activity': 'CRM',
    'erp-finance': 'ERP',
    'ai-tools-tab': 'AI',
    'knowledge-base-tab': 'AI',
    'instructor-copilot-tab': 'AI',
    'ai-copilot-tab': 'AI',
    'content-ai-studio': 'AI',
    'content-ai-api': 'AI',
};

/** What a role saw for a group with no saved entry, before the regroup. */
const PRE_REGROUP_DEFAULT_VISIBLE: Partial<Record<SidebarCategory, boolean>> = { ERP: false };

/** Groups added by the regroup; a saved list without any of them pre-dates it. */
export const ADDED_GROUPS: readonly SidebarCategory[] = ['ADMISSIONS', 'MARKETING', 'FINANCE', 'ADMIN'];

export interface SavedGroup {
    id: string;
    visible?: boolean;
    locked?: boolean;
    default?: boolean;
    order?: number;
}

export interface SavedTab {
    id: string;
    visible?: boolean;
    isCustom?: boolean;
    category?: string;
}

/**
 * True when a role's saved settings were written before the regroup: something
 * was saved, but no group added by it. A role with nothing saved simply gets
 * today's defaults.
 */
export function isPreRegroup(
    saved: { sidebar?: unknown; sidebarCategories?: SavedGroup[] | null } | null | undefined
): boolean {
    if (!saved || (!saved.sidebar && !saved.sidebarCategories)) return false;
    return !(saved.sidebarCategories ?? []).some((c) =>
        (ADDED_GROUPS as readonly string[]).includes(c.id)
    );
}

/**
 * Converts a role's pre-regroup group settings so the role sees exactly the
 * tabs it saw before — none appear, none disappear:
 *  - a new group starts visible (the rail hides it while it has nothing to
 *    show), locked when every tab it received came from a locked group;
 *  - a saved group keeps its state, except a hidden one that receives tabs the
 *    role saw (AI tools into a hidden Academics) opens;
 *  - a tab that would now show although the role did not see it before is
 *    hidden on the tab itself (`hiddenTabIds`), and a tab the role saw locked
 *    that is now also listed in an unlocked group is locked on the tab
 *    (`lockedTabIds`);
 *  - new groups slot in after the group their tabs came from; the landing
 *    group stays unless it no longer shows anything.
 *
 * `tabs` is the role's merged tab list (defaults filled in, allow-list
 * applied), `catalog` the built-in sidebar items (for home groups / alsoIn).
 */
export function regroupSavedSettings(
    saved: SavedGroup[] | null | undefined,
    tabs: SavedTab[],
    catalog: SidebarItemsType[]
): { groups: Required<SavedGroup>[]; hiddenTabIds: string[]; lockedTabIds: string[] } {
    const savedById = new Map((saved ?? []).map((c) => [c.id, c]));
    const oldVisible = (g: string) => {
        const c = savedById.get(g);
        if (c) return c.visible !== false;
        return PRE_REGROUP_DEFAULT_VISIBLE[g as SidebarCategory] ?? true;
    };
    const oldLocked = (g: string) => !!savedById.get(g)?.locked;
    const byId = new Map(catalog.map((i) => [i.id, i]));

    type Row = { id: string; oldGroup: string; home: SidebarCategory; groups: SidebarCategory[]; seen: boolean };
    const rows: Row[] = [];
    for (const t of tabs) {
        if (t.id === 'settings') continue;
        const item = byId.get(t.id);
        let home: SidebarCategory;
        let groups: SidebarCategory[];
        let oldGroup: string;
        if (t.isCustom || !item) {
            if (!t.isCustom) continue; // stale id the app ignores
            oldGroup = t.category || 'CRM';
            home = resolveGroup(t.category);
            groups = [home];
        } else {
            home = resolveGroup(item.category);
            groups = itemGroups(item);
            oldGroup = PRE_REGROUP_HOME[t.id] ?? home;
        }
        const seen = t.visible !== false && oldVisible(oldGroup);
        rows.push({ id: t.id, oldGroup, home, groups, seen });
    }

    const groups = new Map<SidebarCategory, Required<SavedGroup>>();
    for (const g of RAIL_GROUPS) {
        const homeRows = rows.filter((r) => r.home === g);
        const seenRows = homeRows.filter((r) => r.seen);
        const savedCfg = savedById.get(g);
        const added = !savedCfg && (ADDED_GROUPS as readonly string[]).includes(g);
        const visible = added || oldVisible(g) || seenRows.length > 0;
        const locked = savedCfg
            ? !!savedCfg.locked
            : seenRows.length > 0 && seenRows.every((r) => oldLocked(r.oldGroup));
        groups.set(g, { id: g, visible, locked, default: false, order: 0 });
    }

    const hiddenTabIds: string[] = [];
    const lockedTabIds: string[] = [];
    for (const r of rows) {
        const tab = tabs.find((t) => t.id === r.id);
        const shownIn = r.groups.filter((g) => groups.get(g)?.visible);
        const nowShown = tab?.visible !== false && shownIn.length > 0;
        if (nowShown && !r.seen) hiddenTabIds.push(r.id);
        // A tab the role saw locked (its old group was locked) stays locked even
        // where it is now also listed in an unlocked group.
        else if (r.seen && oldLocked(r.oldGroup) && shownIn.some((g) => !groups.get(g)!.locked)) {
            lockedTabIds.push(r.id);
        }
    }

    // Order: saved groups keep their relative order; a new group follows the
    // earliest saved group its tabs came from (else goes after everything).
    const savedOrder = (g: string) => savedById.get(g)?.order ?? RAIL_GROUPS.indexOf(g as SidebarCategory);
    const rank = (g: SidebarCategory): number => {
        if (savedById.has(g) || !(ADDED_GROUPS as readonly string[]).includes(g)) return savedOrder(g);
        const sources = rows.filter((r) => r.home === g).map((r) => savedOrder(r.oldGroup));
        return (sources.length ? Math.min(...sources) : 100) + 0.5;
    };
    const ordered = [...RAIL_GROUPS].sort(
        (a, b) => rank(a) - rank(b) || RAIL_GROUPS.indexOf(a) - RAIL_GROUPS.indexOf(b)
    );
    ordered.forEach((g, i) => (groups.get(g)!.order = i));

    // Landing group: keep the saved one while it still shows something the role saw.
    const savedDefault = resolveGroup((saved ?? []).find((c) => c.default)?.id ?? 'CRM');
    const usable = (g: SidebarCategory) =>
        !!groups.get(g)?.visible && rows.some((r) => r.seen && r.groups.includes(g));
    const landing = usable(savedDefault) ? savedDefault : ordered.find(usable) ?? savedDefault;
    groups.get(landing)!.default = true;

    return { groups: ordered.map((g) => groups.get(g)!), hiddenTabIds, lockedTabIds };
}

// ─── Display Settings ───────────────────────────────────────────────────────

/**
 * Group settings for a role that saved none. People (ERP) ships hidden: its
 * modules are opt-in per institute. Store (COMMERCE) ships visible: the commerce
 * module and roles leave it empty elsewhere, and the rail never draws an empty
 * group.
 */
export interface RailGroupSetting {
    id: SidebarCategory;
    visible: boolean;
    locked?: boolean;
    default: boolean;
    order: number;
}

export function defaultRailGroupSettings(): RailGroupSetting[] {
    return RAIL_GROUPS.map((id, order) => ({
        id,
        visible: id !== 'ERP',
        locked: false,
        default: id === 'CRM',
        order,
    }));
}

/** i18n key (categoryRail namespace) of a group's rail label. */
export function railGroupLabelKey(group: string): string {
    return `categories.${resolveGroup(group).toLowerCase()}`;
}

/**
 * Whether a Display Settings tab row belongs under `group`: a built-in tab by
 * every group it shows up in, a custom tab by the group the admin picked.
 */
export function settingsTabInGroup(
    tab: { id: string; category?: string },
    baseItem: SidebarItemsType | undefined,
    group: string
): boolean {
    if (baseItem) return itemGroups(baseItem).includes(group as SidebarCategory);
    return resolveGroup(tab.category) === group;
}

/** The groups other than `group` that also list this built-in tab (for an "Also in" hint). */
export function otherGroupsOf(baseItem: SidebarItemsType | undefined, group: string): SidebarCategory[] {
    if (!baseItem) return [];
    return itemGroups(baseItem).filter((g) => g !== group);
}

/**
 * Extra ⌘K search words for a tab: the names of every group that lists it plus
 * the id of the group it lived in before the regroup ("crm fees" still finds Fees).
 */
export function groupSearchWords(item: SidebarItemsType, labels: Record<string, string>): string {
    const words = itemGroups(item).map((g) => labels[g] ?? g);
    const before = PRE_REGROUP_HOME[item.id];
    if (before) words.push(before);
    return words.join(' ');
}

/**
 * The group a tab lived in before the regroup (CRM / LMS / AI / ERP / COMMERCE).
 * Training videos are still filed under those module names, so Training keeps
 * opening on the right module from a page that moved group.
 */
export function preRegroupHome(item: Pick<SidebarItemsType, 'id' | 'category'>): string {
    return PRE_REGROUP_HOME[item.id] ?? item.category ?? 'CRM';
}
