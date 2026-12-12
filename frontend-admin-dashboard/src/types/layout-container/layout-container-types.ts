import { IconProps } from '@phosphor-icons/react';

/**
 * The sidebar's top-level groups, one per team, shown as the icon rail.
 *
 * Single source of truth: the rail, the panel, search, colors, recents and the
 * per-role display settings all key off this union. Rail order, labels and the
 * legacy aliases live in lib/capabilities/rail-groups.ts.
 *
 * Ids are stored in saved role settings, so existing ids keep their meaning and
 * only their labels changed: CRM = Sales, LMS = Academics, ERP = People (HR),
 * COMMERCE = Store. ADMISSIONS, MARKETING, FINANCE and ADMIN were added on
 * 2026-12-07. AI is retired from the rail (its tabs moved to Academics); the id
 * stays so saved custom tabs and recents that name it still resolve.
 */
export type SidebarCategory =
    | 'CRM'
    | 'ADMISSIONS'
    | 'MARKETING'
    | 'LMS'
    | 'FINANCE'
    | 'ERP'
    | 'COMMERCE'
    | 'ADMIN'
    | 'AI';

export interface subItemsType {
    subItem: string | undefined;
    subItemLink: string | undefined;
    subItemId: string;
    adminOnly?: boolean;
    locked?: boolean;
    /**
     * Other rail groups that also list this sub-tab (under its parent tab). The
     * parent's own groups always list it. See rail-groups.ts.
     */
    alsoIn?: SidebarCategory[];
}

export interface SidebarItemsType {
    icon: React.FC<IconProps>;
    title: string;
    to?: string;
    subItems?: subItemsType[];
    id: string;
    locked?: boolean;
    showForInstitute?: string;
    /** The tab's home group. */
    category?: SidebarCategory;
    /** Other groups that list the whole tab too (a tab two teams use). */
    alsoIn?: SidebarCategory[];
}
export interface SidebarItemProps {
    icon?: React.FC<IconProps>;
    title: string;
    to?: string;
    subItems?: subItemsType[];
    selectedItem?: string;
    locked?: boolean;
    category?: SidebarCategory;
}

export interface SidebarStateType {
    state: string;
}
