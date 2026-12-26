/**
 * Pages that left one tab for a new tab of their own (2026-12-08, Marketing):
 *  - from Automations: Website (builder, blog, site assistant), Product Pages,
 *    WhatsApp Chatbot (chatbot flows);
 *  - from Leads: Ads & Campaigns (ad performance, UTM campaigns, social posts);
 *  - from Leads: Onboarding, to Enrolments (2026-12-11).
 *
 * A role's saved settings only know them as sub-tabs of the old tab. On read,
 * each new tab is created from them so the role sees exactly what it saw before:
 *  - shown only if the old tab was shown AND at least one of its pages was shown;
 *  - locked if the old tab was locked (or, for a one-page tab, that page was);
 *  - a tab with pages keeps each page's saved shown/locked state.
 * Nothing is written back until an admin saves the role. Settings that already
 * list a new tab, or never listed the old one, are left alone (defaults apply).
 */
import type { DisplaySettingsData } from '@/types/display-settings';

type Tab = DisplaySettingsData['sidebar'][number];
type Sub = NonNullable<Tab['subTabs']>[number];

export const MOVED_TABS: { from: string; tabId: string; subIds: string[]; keepSubs: boolean }[] = [
    {
        from: 'automations',
        tabId: 'website',
        subIds: ['website-builder', 'blog', 'site-assistant'],
        keepSubs: true,
    },
    { from: 'automations', tabId: 'product-pages', subIds: ['product-pages'], keepSubs: false },
    { from: 'automations', tabId: 'chatbot-flows', subIds: ['chatbot-flows'], keepSubs: false },
    {
        from: 'leads',
        tabId: 'ads-campaigns',
        subIds: ['ad-performance', 'utm-campaigns', 'social-posts'],
        keepSubs: true,
    },
    { from: 'leads', tabId: 'onboarding-flows', subIds: ['onboarding'], keepSubs: false },
];

export function splitMovedAutomationTabs<T extends Partial<DisplaySettingsData>>(
    incoming: T | null | undefined,
    defaults: DisplaySettingsData
): T | null | undefined {
    const tabs = incoming?.sidebar as Array<Partial<Tab>> | undefined;
    if (!incoming || !Array.isArray(tabs)) return incoming;

    const present = new Set(tabs.map((t) => t?.id));
    const allowList = incoming.ui?.sidebarAllowList === true;
    const added: Array<Partial<Tab>> = [];

    MOVED_TABS.forEach((move, i) => {
        if (present.has(move.tabId)) return;
        const source = tabs.find((t) => t?.id === move.from);
        if (!source) return;
        const savedSubs = (source.subTabs ?? []) as Array<Partial<Sub>>;

        // A page's shown state as the role had it under the old tab. Not saved
        // there → the page's default (in allow-list mode, unlisted means hidden).
        const pageShown = (subId: string): boolean => {
            const saved = savedSubs.find((s) => s?.id === subId);
            if (saved) return saved.visible !== false;
            if (allowList) return false;
            const def = defaults.sidebar.find((d) => d.id === move.tabId);
            const defSub = def?.subTabs?.find((d) => d.id === subId);
            return defSub ? defSub.visible !== false : def?.visible !== false;
        };

        const shownPages = move.subIds.filter(pageShown);
        const pageLocked = move.subIds.every(
            (id) => savedSubs.find((s) => s?.id === id)?.locked === true
        );
        added.push({
            id: move.tabId,
            visible: source.visible !== false && shownPages.length > 0,
            locked: source.locked === true || (!move.keepSubs && pageLocked),
            order: (source.order ?? 0) + (i + 1) / 10,
            ...(move.keepSubs
                ? {
                      subTabs: savedSubs
                          .filter((s) => s?.id && move.subIds.includes(s.id))
                          .map((s) => ({ ...s }) as Sub),
                  }
                : {}),
        });
    });
    if (added.length === 0) return incoming;
    return { ...incoming, sidebar: [...tabs, ...added] as Tab[] };
}
