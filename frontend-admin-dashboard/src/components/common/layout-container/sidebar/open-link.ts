import { createContext, useContext } from 'react';
import { useLocation } from '@tanstack/react-router';
import type { SidebarItemsType } from '@/types/layout-container/layout-container-types';
import { pickActiveSidebarLink } from './helper';

/**
 * The one link of a menu that is the page being looked at. A row cannot tell alone:
 * "/manage-pages" also covers "/manage-pages/product-pages", so both lines used to be lit.
 */
const OpenLinkContext = createContext<string | null | undefined>(undefined);
export const OpenLinkProvider = OpenLinkContext.Provider;

/** Which of all these lines is open, for `OpenLinkProvider`. */
export function useOpenLink(items: SidebarItemsType[]): string | null {
    const { pathname, search } = useLocation();
    const links = items.flatMap((item) => [
        item.to,
        ...(item.subItems ?? []).map((sub) => sub.subItemLink),
    ]);
    return pickActiveSidebarLink(links, pathname, search as Record<string, unknown>);
}

/** Of one row's links, the one that is open, or null when the open line is elsewhere. */
export function useOpenAmong(links: Array<string | undefined>): string | null {
    const open = useContext(OpenLinkContext);
    const { pathname, search } = useLocation();
    const own = pickActiveSidebarLink(links, pathname, search as Record<string, unknown>);
    return open === undefined || own === open ? own : null;
}
