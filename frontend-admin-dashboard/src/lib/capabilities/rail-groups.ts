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

/**
 * The recommended rail order (also the order for a role that never saved its
 * own): Admin on top, then the path a learner takes — bring them in, talk to
 * them, enrol them, teach them, collect fees — then the back office.
 * AI is not drawn (retired).
 */
export const RAIL_GROUPS: readonly SidebarCategory[] = [
    'ADMIN',
    'MARKETING',
    'CRM',
    'ADMISSIONS',
    'LMS',
    'FINANCE',
    'COMMERCE',
    'ERP',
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
    'ads-campaigns': 'CRM', // left Leads (Sales) on 2026-12-08
    'onboarding-flows': 'CRM', // left Leads (Sales) on 2026-12-11
    // Moved out of Automations on 2026-12-08: before the regroup they lived where it did.
    website: 'CRM',
    'product-pages': 'CRM',
    'chatbot-flows': 'CRM',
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
export const ADDED_GROUPS: readonly SidebarCategory[] = [
    'ADMISSIONS',
    'MARKETING',
    'FINANCE',
    'ADMIN',
];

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

    type Row = {
        id: string;
        oldGroup: string;
        home: SidebarCategory;
        groups: SidebarCategory[];
        seen: boolean;
    };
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

    // Order: the recommended order. The saved one only ranked the old modules,
    // none of which kept its tabs, so it says nothing about the new groups.
    const ordered = [...RAIL_GROUPS];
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

/** `groups` with their order reset to the recommended rail order (RAIL_GROUPS). */
export function withRecommendedOrder<T extends { id: string; order?: number }>(groups: T[]): T[] {
    const rank = (id: string) => {
        const i = RAIL_GROUPS.indexOf(resolveGroup(id));
        return i === -1 ? RAIL_GROUPS.length : i;
    };
    return [...groups].sort((a, b) => rank(a.id) - rank(b.id)).map((g, order) => ({ ...g, order }));
}

/** Whether `groups` already follow the recommended order. */
export function hasRecommendedOrder(groups: { id: string; order?: number }[]): boolean {
    const current = [...groups].sort((a, b) => (a.order ?? 0) - (b.order ?? 0)).map((g) => g.id);
    return (
        current.join() ===
        withRecommendedOrder(groups)
            .map((g) => g.id)
            .join()
    );
}

// ─── Sections inside a long group ───────────────────────────────────────────

/**
 * Short labelled sections for the groups with many tabs. A tab listed in two
 * groups can sit in a different section in each. Tabs no section names
 * (custom tabs, new tabs) follow under "More". Groups not listed here have no
 * sections.
 */
export const RAIL_SECTIONS: Partial<Record<SidebarCategory, { id: string; tabIds: string[] }[]>> = {
    LMS: [
        { id: 'overview', tabIds: ['lms-dashboard', 'learning-reports', 'institute-pulse'] },
        {
            id: 'coursesContent',
            tabIds: [
                'courses',
                'course-creation',
                'course-planning-logging',
                'question-library',
                'question-banks',
                'knowledge-base-tab',
            ],
        },
        {
            id: 'teaching',
            tabIds: ['live-sessions', 'assessments-tests', 'surveys', 'doubt-management', 'mentorship'],
        },
        {
            id: 'engagement',
            tabIds: [
                'communications',
                'learning-engagement',
                'gamification-points',
                'learner-home',
                'access-passes',
            ],
        },
        {
            id: 'ai',
            tabIds: [
                'ai-tools-tab',
                'instructor-copilot-tab',
                'ai-copilot-tab',
                'content-ai-studio',
                'content-ai-api',
                'student-ai',
            ],
        },
    ],
    CRM: [
        { id: 'overview', tabIds: ['dashboard'] },
        {
            id: 'pipeline',
            tabIds: ['leads', 'manage-contacts', 'engagement-engines'],
        },
        {
            id: 'conversations',
            tabIds: [
                'calling',
                'meetings',
                'communications',
                'mentorship',
                'membership-management',
            ],
        },
    ],
    MARKETING: [
        {
            id: 'website',
            tabIds: ['website', 'product-pages', 'website-forms-performance'],
        },
        { id: 'messaging', tabIds: ['communications', 'chatbot-flows'] },
        { id: 'campaigns', tabIds: ['ads-campaigns', 'engagement-engines', 'automations'] },
    ],
    COMMERCE: [
        {
            id: 'selling',
            tabIds: [
                'commerce-home',
                'commerce-orders',
                'commerce-pos',
                'commerce-customers',
                'commerce-discounts',
            ],
        },
        {
            id: 'catalogue',
            tabIds: ['commerce-products', 'commerce-collections', 'commerce-inventory'],
        },
        {
            id: 'reportsSetup',
            tabIds: ['commerce-reports', 'commerce-parallel-run', 'commerce-settings'],
        },
    ],
};

/**
 * Id of the "Settings" entry at the end of a team's menu (settings/-utils/team-settings.ts).
 * Not a catalogue tab, so it has no role toggles.
 */
export const TEAM_SETTINGS_ITEM_ID = 'team-settings';

export interface RailSection<T> {
    /** null when the group has no sections (draw the items without a heading). */
    id: string | null;
    items: T[];
}

/**
 * `items` (already the group's list, in the role's saved order) split into the
 * group's sections, in section order. Within a section the saved order stays.
 * Empty sections are dropped.
 */
export function sectionsForGroup<T extends { id: string }>(
    items: T[],
    group: string
): RailSection<T>[] {
    // The team's "Settings" entry (team-settings.ts) closes the menu on its own.
    const settings = items.filter((i) => i.id === TEAM_SETTINGS_ITEM_ID);
    if (settings.length > 0) {
        const rest = items.filter((i) => i.id !== TEAM_SETTINGS_ITEM_ID);
        return [
            ...(rest.length > 0 ? sectionsForGroup(rest, group) : []),
            { id: null, items: settings },
        ];
    }
    const sections = RAIL_SECTIONS[resolveGroup(group)];
    if (!sections) return [{ id: null, items }];
    const out: RailSection<T>[] = sections.map((sec) => ({
        id: sec.id,
        items: items.filter((i) => sec.tabIds.includes(i.id)),
    }));
    const named = new Set(sections.flatMap((sec) => sec.tabIds));
    out.push({ id: 'more', items: items.filter((i) => !named.has(i.id)) });
    const kept = out.filter((sec) => sec.items.length > 0);
    // One section left (a role that sees few tabs): a heading would only add noise.
    return kept.length === 1 ? [{ id: null, items: kept[0]!.items }] : kept;
}

/**
 * The product a group is, shown as a small bubble beside the group name in the
 * menu panel (Learning → LMS, Sales → CRM). Product names, not translated.
 */
export const RAIL_GROUP_PRODUCT: Partial<Record<SidebarCategory, string>> = {
    LMS: 'LMS',
    CRM: 'CRM',
};

/** i18n key (categoryRail namespace) of a section heading. */
export function railSectionLabelKey(sectionId: string): string {
    return `sections.${sectionId}`;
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
export function otherGroupsOf(
    baseItem: SidebarItemsType | undefined,
    group: string
): SidebarCategory[] {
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
