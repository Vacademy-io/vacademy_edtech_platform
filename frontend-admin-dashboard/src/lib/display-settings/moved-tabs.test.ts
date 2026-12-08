import { describe, expect, it } from 'vitest';
import type { DisplaySettingsData } from '@/types/display-settings';
import { splitMovedAutomationTabs } from './moved-tabs';

const defaults = {
    sidebar: [
        {
            id: 'website',
            visible: true,
            subTabs: [
                { id: 'website-builder', visible: true },
                { id: 'blog', visible: false },
                { id: 'site-assistant', visible: true },
            ],
        },
        { id: 'product-pages', visible: true },
        { id: 'chatbot-flows', visible: true },
    ],
} as unknown as DisplaySettingsData;

const saved = (automations: Record<string, unknown>, extra: object = {}) =>
    ({ sidebar: [{ id: 'automations', order: 5, ...automations }], ...extra }) as never;

const tab = (out: unknown, id: string) =>
    (out as DisplaySettingsData).sidebar.find((t) => t.id === id)!;

describe('pages that left Automations keep the role’s saved state', () => {
    it('hides every new tab when Automations was hidden', () => {
        const out = splitMovedAutomationTabs(saved({ visible: false }), defaults);
        expect(tab(out, 'website').visible).toBe(false);
        expect(tab(out, 'product-pages').visible).toBe(false);
        expect(tab(out, 'chatbot-flows').visible).toBe(false);
    });

    it('shows a one-page tab only if that page was shown', () => {
        const out = splitMovedAutomationTabs(
            saved({
                visible: true,
                subTabs: [
                    { id: 'product-pages', visible: false },
                    { id: 'chatbot-flows', visible: true },
                ],
            }),
            defaults
        );
        expect(tab(out, 'product-pages').visible).toBe(false);
        expect(tab(out, 'chatbot-flows').visible).toBe(true);
    });

    it('keeps each Website page as saved, defaults for the rest', () => {
        const out = splitMovedAutomationTabs(
            saved({ visible: true, subTabs: [{ id: 'website-builder', visible: false }] }),
            defaults
        );
        // builder off, blog default off, site assistant default on → tab shown
        expect(tab(out, 'website').visible).toBe(true);
        expect(tab(out, 'website').subTabs).toEqual([{ id: 'website-builder', visible: false }]);
    });

    it('hides Website when none of its pages was shown', () => {
        const out = splitMovedAutomationTabs(
            saved({
                visible: true,
                subTabs: [
                    { id: 'website-builder', visible: false },
                    { id: 'site-assistant', visible: false },
                ],
            }),
            defaults
        );
        expect(tab(out, 'website').visible).toBe(false);
    });

    it('carries a lock over', () => {
        const out = splitMovedAutomationTabs(saved({ visible: true, locked: true }), defaults);
        expect(tab(out, 'website').locked).toBe(true);
        const pageLocked = splitMovedAutomationTabs(
            saved({
                visible: true,
                subTabs: [{ id: 'chatbot-flows', visible: true, locked: true }],
            }),
            defaults
        );
        expect(tab(pageLocked, 'chatbot-flows').locked).toBe(true);
        expect(tab(pageLocked, 'product-pages').locked).toBe(false);
    });

    it('treats unlisted pages as hidden in allow-list mode', () => {
        const out = splitMovedAutomationTabs(
            saved({ visible: true, subTabs: [] }, { ui: { sidebarAllowList: true } }),
            defaults
        );
        expect(tab(out, 'website').visible).toBe(false);
        expect(tab(out, 'chatbot-flows').visible).toBe(false);
    });

    it('leaves settings alone that already have the tab, or never saved Automations', () => {
        const already = {
            sidebar: [
                { id: 'automations', visible: false },
                { id: 'website', visible: true },
            ],
        } as never;
        expect(tab(splitMovedAutomationTabs(already, defaults), 'website').visible).toBe(true);
        const none = { sidebar: [{ id: 'dashboard', visible: true }] } as never;
        expect(splitMovedAutomationTabs(none, defaults)).toBe(none);
        expect(splitMovedAutomationTabs(null, defaults)).toBeNull();
    });
});
