import { describe, expect, it } from 'vitest';
import type { DisplaySettingsData } from '@/types/display-settings';
import { isShownForRole, withShown } from './menu-visibility';

const base = {
    sidebar: [
        { id: 'erp-payroll', visible: true },
        { id: 'courses', visible: false },
    ],
    sidebarCategories: [
        { id: 'CRM', visible: true, default: true, order: 2 },
        { id: 'LMS', visible: true, default: false, order: 4 },
        { id: 'ERP', visible: false, default: false, order: 7 },
    ],
} as unknown as DisplaySettingsData;

describe('quick "who sees this" changes', () => {
    it('reads whether a role shows a group or tab', () => {
        expect(isShownForRole(base, { kind: 'group', id: 'CRM' })).toBe(true);
        expect(isShownForRole(base, { kind: 'group', id: 'ERP' })).toBe(false);
        expect(isShownForRole(base, { kind: 'group', id: 'FINANCE' })).toBe(true); // missing = default shown
        expect(isShownForRole(base, { kind: 'tab', id: 'courses' })).toBe(false);
    });

    it('shows or hides a tab without touching anything else', () => {
        const next = withShown(base, { kind: 'tab', id: 'erp-payroll' }, false);
        expect(isShownForRole(next, { kind: 'tab', id: 'erp-payroll' })).toBe(false);
        expect(next.sidebarCategories).toBe(base.sidebarCategories);
        expect(base.sidebar[0]!.visible).toBe(true); // input not mutated
    });

    it('turns a group on, adding it when the role never saved it', () => {
        const on = withShown(base, { kind: 'group', id: 'ERP' }, true);
        expect(isShownForRole(on, { kind: 'group', id: 'ERP' })).toBe(true);
        const added = withShown(base, { kind: 'group', id: 'FINANCE' }, false);
        expect(added.sidebarCategories?.find((c) => c.id === 'FINANCE')?.visible).toBe(false);
    });

    it('moves the landing group when the admin hides it', () => {
        const next = withShown(base, { kind: 'group', id: 'CRM' }, false);
        expect(next.sidebarCategories?.filter((c) => c.default).map((c) => c.id)).toEqual(['LMS']);
    });
});
