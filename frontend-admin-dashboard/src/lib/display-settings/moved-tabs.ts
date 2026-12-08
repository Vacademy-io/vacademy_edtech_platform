/**
 * 2026-12-08: Website (builder, blog, site assistant), Product Pages and the
 * WhatsApp chatbot (chatbot flows) left the Automations tab for tabs of their
 * own in Marketing.
 *
 * A role's saved settings only know them as Automations sub-tabs. On read, each
 * new tab is created from them so the role sees exactly what it saw before:
 *  - shown only if Automations was shown AND at least one of its pages was shown;
 *  - locked if Automations was locked (or, for a one-page tab, that page was);
 *  - the Website tab keeps each page's saved shown/locked state.
 * Nothing is written back until an admin saves the role. Settings that already
 * list a new tab, or never listed Automations, are left alone (defaults apply).
 */
import type { DisplaySettingsData } from '@/types/display-settings';

type Tab = DisplaySettingsData['sidebar'][number];
type Sub = NonNullable<Tab['subTabs']>[number];

export const MOVED_FROM_AUTOMATIONS: { tabId: string; subIds: string[]; keepSubs: boolean }[] = [
    { tabId: 'website', subIds: ['website-builder', 'blog', 'site-assistant'], keepSubs: true },
    { tabId: 'product-pages', subIds: ['product-pages'], keepSubs: false },
    { tabId: 'chatbot-flows', subIds: ['chatbot-flows'], keepSubs: false },
];

export function splitMovedAutomationTabs<T extends Partial<DisplaySettingsData>>(
    incoming: T | null | undefined,
    defaults: DisplaySettingsData
): T | null | undefined {
    const tabs = incoming?.sidebar as Array<Partial<Tab>> | undefined;
    if (!incoming || !Array.isArray(tabs)) return incoming;
    const automations = tabs.find((t) => t?.id === 'automations');
    if (!automations) return incoming;

    const present = new Set(tabs.map((t) => t?.id));
    const allowList = incoming.ui?.sidebarAllowList === true;
    const savedSubs = (automations.subTabs ?? []) as Array<Partial<Sub>>;
    const autoShown = automations.visible !== false;
    const autoLocked = automations.locked === true;
    const order = automations.order ?? 0;

    // A page's shown state as the role had it under Automations. Not saved there
    // → the page's default (in allow-list mode, unlisted means hidden).
    const pageShown = (tabId: string, subId: string): boolean => {
        const saved = savedSubs.find((s) => s?.id === subId);
        if (saved) return saved.visible !== false;
        if (allowList) return false;
        const def = defaults.sidebar.find((d) => d.id === tabId);
        const defSub = def?.subTabs?.find((d) => d.id === subId);
        return defSub ? defSub.visible !== false : def?.visible !== false;
    };

    const added: Array<Partial<Tab>> = [];
    MOVED_FROM_AUTOMATIONS.forEach((move, i) => {
        if (present.has(move.tabId)) return;
        const shownPages = move.subIds.filter((id) => pageShown(move.tabId, id));
        const pageLocked = move.subIds.every(
            (id) => savedSubs.find((s) => s?.id === id)?.locked === true
        );
        added.push({
            id: move.tabId,
            visible: autoShown && shownPages.length > 0,
            locked: autoLocked || (!move.keepSubs && pageLocked),
            order: order + (i + 1) / 10,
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
