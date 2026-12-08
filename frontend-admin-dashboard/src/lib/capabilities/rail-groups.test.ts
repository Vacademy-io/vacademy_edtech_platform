import { describe, expect, it } from 'vitest';
import type { SidebarItemsType } from '@/types/layout-container/layout-container-types';
import {
    isPreRegroup,
    itemsForGroup,
    regroupSavedSettings,
    resolveGroup,
    hasRecommendedOrder,
    RAIL_GROUPS,
    sectionsForGroup,
    withRecommendedOrder,
    type SavedGroup,
    type SavedTab,
} from './rail-groups';
import { collectNavEntries, filterSearchableItems } from './nav-access';

const Icon = (() => null) as unknown as SidebarItemsType['icon'];
const item = (p: Partial<SidebarItemsType> & { id: string }): SidebarItemsType => ({
    icon: Icon,
    title: p.id,
    ...p,
});

// A small catalogue shaped like the real one (utils.ts) after the regroup.
const catalog: SidebarItemsType[] = [
    item({ id: 'dashboard', to: '/dashboard', category: 'CRM' }),
    item({ id: 'leads', category: 'CRM', subItems: [
        { subItem: 'Lists', subItemLink: '/audience-manager/list', subItemId: 'lead-list-leads' },
        { subItem: 'Follow-ups', subItemLink: '/audience-manager/follow-ups', subItemId: 'follow-ups', alsoIn: ['ADMISSIONS'] },
    ] }),
    item({ id: 'calling', to: '/calling', category: 'CRM', alsoIn: ['ADMISSIONS'] }),
    item({ id: 'mentorship', to: '/mentorship', category: 'CRM', alsoIn: ['LMS'] }),
    item({ id: 'admissions', to: '/admissions/dashboard', category: 'ADMISSIONS' }),
    item({ id: 'fee-management', to: '/financial-management/fee-plans', category: 'FINANCE' }),
    item({ id: 'communications', to: '/communication/dashboard', category: 'MARKETING' }),
    item({ id: 'manage-institute', to: '/manage-institute/overview', category: 'ADMIN' }),
    item({ id: 'courses', to: '/study-library/courses', category: 'LMS' }),
    item({ id: 'ai-tools-tab', to: '/ai-center/ai-tools', category: 'LMS' }),
    item({ id: 'erp-people', to: '/erp/people', category: 'ERP' }),
    item({ id: 'erp-finance', to: '/erp/finance/journal', category: 'FINANCE' }),
];

const ids = (list: SidebarItemsType[]) => list.map((i) => i.id);

describe('resolveGroup', () => {
    it('reads the retired AI group as Academics and anything unknown as Sales', () => {
        expect(resolveGroup('AI')).toBe('LMS');
        expect(resolveGroup(undefined)).toBe('CRM');
        expect(resolveGroup('NOPE')).toBe('CRM');
        expect(resolveGroup('FINANCE')).toBe('FINANCE');
    });
});

describe('a tab or sub-tab two teams use shows in both groups', () => {
    it('lists a shared tab under its home group and every alsoIn group', () => {
        expect(ids(itemsForGroup(catalog, 'CRM', undefined))).toContain('calling');
        expect(ids(itemsForGroup(catalog, 'ADMISSIONS', undefined))).toContain('calling');
        expect(ids(itemsForGroup(catalog, 'LMS', undefined))).toContain('mentorship');
    });
    it('shows a shared sub-tab under its parent, alone, in the other group', () => {
        const leadsInAdmissions = itemsForGroup(catalog, 'ADMISSIONS', undefined).find(
            (i) => i.id === 'leads'
        );
        expect(leadsInAdmissions?.subItems?.map((s) => s.subItemId)).toEqual(['follow-ups']);
        const leadsInSales = itemsForGroup(catalog, 'CRM', undefined).find((i) => i.id === 'leads');
        expect(leadsInSales?.subItems).toHaveLength(2);
    });
    it('gives each listed copy the group it is shown in (colour, Recent)', () => {
        const calling = itemsForGroup(catalog, 'ADMISSIONS', undefined).find((i) => i.id === 'calling');
        expect(calling?.category).toBe('ADMISSIONS');
    });
    it('keeps a shared tab reachable while any of its groups is visible', () => {
        const ctx = { sidebarCategories: [{ id: 'CRM', visible: false }] };
        const routes = collectNavEntries(catalog, ctx).map((e) => e.route);
        expect(routes).toContain('/calling'); // still in Admissions
        expect(routes).toContain('/audience-manager/follow-ups'); // sub-tab still in Admissions
        expect(routes).not.toContain('/audience-manager/list'); // only in Sales
        expect(routes).not.toContain('/dashboard');
    });
    it('locks a shared tab only when every visible group that lists it is locked', () => {
        const oneLocked = { sidebarCategories: [{ id: 'CRM', visible: true, locked: true }] };
        const entry = collectNavEntries(catalog, oneLocked).find((e) => e.tabId === 'calling');
        expect(entry?.locked).toBe(false);
        const bothLocked = {
            sidebarCategories: [
                { id: 'CRM', visible: true, locked: true },
                { id: 'ADMISSIONS', visible: true, locked: true },
            ],
        };
        expect(ids(filterSearchableItems(catalog, bothLocked))).not.toContain('calling');
    });
});

describe('isPreRegroup', () => {
    it('is false when nothing was saved (today’s defaults apply)', () => {
        expect(isPreRegroup(null)).toBe(false);
        expect(isPreRegroup({})).toBe(false);
    });
    it('is true for saved settings without any group the regroup added', () => {
        expect(isPreRegroup({ sidebar: [] })).toBe(true);
        expect(isPreRegroup({ sidebarCategories: [{ id: 'CRM' }, { id: 'AI' }] })).toBe(true);
    });
    it('is false once the role was saved with the new groups', () => {
        expect(isPreRegroup({ sidebarCategories: [{ id: 'CRM' }, { id: 'FINANCE' }] })).toBe(false);
    });
});

describe('regroupSavedSettings — a role sees exactly what it saw before', () => {
    const allTabs = (over: Record<string, boolean> = {}): SavedTab[] =>
        catalog.map((i) => ({ id: i.id, visible: over[i.id] ?? true }));
    const group = (out: ReturnType<typeof regroupSavedSettings>, id: string) =>
        out.groups.find((g) => g.id === id)!;

    it('moves tabs into the new groups without hiding anything the role saw', () => {
        const saved: SavedGroup[] = [
            { id: 'CRM', visible: true, default: true, order: 0 },
            { id: 'LMS', visible: true, order: 1 },
            { id: 'AI', visible: true, order: 2 },
            { id: 'ERP', visible: false, order: 3 },
        ];
        const out = regroupSavedSettings(saved, allTabs(), catalog);
        expect(group(out, 'FINANCE').visible).toBe(true);
        expect(group(out, 'MARKETING').visible).toBe(true);
        // ERP Finance lived in the hidden ERP group: it must not appear in Finance.
        expect(out.hiddenTabIds).toEqual(['erp-finance']);
        expect(group(out, 'CRM').default).toBe(true);
    });

    it('hides moved tabs a role never saw because their old group was hidden', () => {
        const saved: SavedGroup[] = [
            { id: 'CRM', visible: false, order: 0 },
            { id: 'LMS', visible: true, default: true, order: 1 },
            { id: 'AI', visible: false, order: 2 },
        ];
        const out = regroupSavedSettings(saved, allTabs(), catalog);
        expect(out.hiddenTabIds).toEqual(
            expect.arrayContaining([
                'admissions',
                'fee-management',
                'communications',
                'manage-institute',
                'calling', // home Sales (hidden), also in Admissions
                'mentorship', // home Sales (hidden), also in Academics
                'ai-tools-tab', // came from the hidden AI group
                'leads', // its Follow-ups sub-tab would open it in Admissions
            ])
        );
        expect(out.hiddenTabIds).not.toContain('courses');
        expect(group(out, 'CRM').visible).toBe(false);
    });

    it('opens Academics for a role that had it hidden but used the AI tools', () => {
        const saved: SavedGroup[] = [
            { id: 'CRM', visible: true, default: true, order: 0 },
            { id: 'LMS', visible: false, order: 1 },
            { id: 'AI', visible: true, order: 2 },
        ];
        const out = regroupSavedSettings(saved, allTabs(), catalog);
        expect(group(out, 'LMS').visible).toBe(true);
        expect(out.hiddenTabIds).toContain('courses');
        expect(out.hiddenTabIds).not.toContain('ai-tools-tab');
    });

    it('carries a lock over to the group the tabs moved to', () => {
        const saved: SavedGroup[] = [{ id: 'CRM', visible: true, locked: true, default: true }];
        const out = regroupSavedSettings(saved, allTabs(), catalog);
        expect(group(out, 'FINANCE').locked).toBe(true);
    });

    it('keeps a shared tab locked when its old group was locked', () => {
        const saved: SavedGroup[] = [
            { id: 'CRM', visible: true, locked: true, default: true },
            { id: 'LMS', visible: true },
        ];
        const out = regroupSavedSettings(saved, allTabs(), catalog);
        // Calling is also in Admissions (inherits the lock: all its tabs came from
        // locked Sales); Mentorship is also in Academics, which is not locked.
        expect(out.lockedTabIds).toContain('mentorship');
        expect(out.lockedTabIds).not.toContain('courses');
    });

    it('reads a landing group of AI as Academics', () => {
        const saved: SavedGroup[] = [
            { id: 'CRM', visible: true, order: 0 },
            { id: 'AI', visible: true, default: true, order: 2 },
        ];
        expect(group(regroupSavedSettings(saved, allTabs(), catalog), 'LMS').default).toBe(true);
    });

    it('moves the landing group when the saved one no longer shows anything', () => {
        const saved: SavedGroup[] = [
            { id: 'CRM', visible: false, default: true, order: 0 },
            { id: 'LMS', visible: true, order: 1 },
        ];
        const out = regroupSavedSettings(saved, allTabs(), catalog);
        expect(out.groups.filter((g) => g.default).map((g) => g.id)).toEqual(['LMS']);
    });

    it('puts converted roles in the recommended order, Admin first', () => {
        const saved: SavedGroup[] = [
            { id: 'LMS', visible: true, default: true, order: 0 },
            { id: 'CRM', visible: true, order: 1 },
        ];
        const order = regroupSavedSettings(saved, allTabs(), catalog).groups.map((g) => g.id);
        expect(order).toEqual([...RAIL_GROUPS]);
        expect(order[0]).toBe('ADMIN');
    });

    it('keeps custom tabs in the group the admin chose (AI reads as Academics)', () => {
        const saved: SavedGroup[] = [
            { id: 'CRM', visible: true, default: true },
            { id: 'LMS', visible: false },
            { id: 'AI', visible: true },
        ];
        const tabs: SavedTab[] = [
            ...allTabs(),
            { id: 'custom-1', visible: true, isCustom: true, category: 'AI' },
        ];
        const out = regroupSavedSettings(saved, tabs, catalog);
        expect(out.hiddenTabIds).not.toContain('custom-1');
        expect(group(out, 'LMS').visible).toBe(true);
    });
});

describe('recommended rail order', () => {
    it('reorders saved groups and reports when they already follow it', () => {
        const saved = [
            { id: 'CRM', order: 0 },
            { id: 'ADMIN', order: 1 },
            { id: 'LMS', order: 2 },
        ];
        expect(hasRecommendedOrder(saved)).toBe(false);
        const fixed = withRecommendedOrder(saved);
        expect(fixed.map((g) => g.id)).toEqual(['ADMIN', 'CRM', 'LMS']);
        expect(fixed.map((g) => g.order)).toEqual([0, 1, 2]);
        expect(hasRecommendedOrder(fixed)).toBe(true);
    });
});

describe('sections inside a long group', () => {
    const t = (id: string) => ({ id });
    it('splits Learning into its sections in section order, keeping saved order inside', () => {
        const items = ['communications', 'student-ai', 'courses', 'lms-dashboard', 'course-creation'].map(t);
        const out = sectionsForGroup(items, 'LMS');
        expect(out.map((s) => s.id)).toEqual(['overview', 'coursesContent', 'engagement', 'ai']);
        expect(out[1]!.items.map((i) => i.id)).toEqual(['courses', 'course-creation']);
    });
    it('puts tabs no section names under More', () => {
        const out = sectionsForGroup([t('courses'), t('lms-dashboard'), t('custom-1')], 'LMS');
        expect(out.at(-1)).toEqual({ id: 'more', items: [{ id: 'custom-1' }] });
    });
    it('draws no heading when only one section has tabs, or the group has none', () => {
        expect(sectionsForGroup([t('courses'), t('course-creation')], 'LMS')).toEqual([
            { id: null, items: [t('courses'), t('course-creation')] },
        ]);
        expect(sectionsForGroup([t('erp-people')], 'ERP')[0]!.id).toBeNull();
    });
    it('files a shared tab by the group it is shown in', () => {
        const inSales = sectionsForGroup([t('dashboard'), t('mentorship')], 'CRM');
        expect(inSales.find((s) => s.items.some((i) => i.id === 'mentorship'))?.id).toBe('conversations');
        const inLearning = sectionsForGroup([t('courses'), t('mentorship')], 'LMS');
        expect(inLearning.find((s) => s.items.some((i) => i.id === 'mentorship'))?.id).toBe('teaching');
    });
});
