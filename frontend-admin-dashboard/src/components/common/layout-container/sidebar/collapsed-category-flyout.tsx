/**
 * CollapsedCategoryFlyout
 *
 * When the sidebar panel is collapsed (only rail visible), this component renders
 * nothing visually but is available to show flyout menus when category rail items
 * are hovered. The flyout menus show the tabs and sub-tabs for the hovered category.
 *
 * Actually — in the Gmail model, when collapsed, the rail icons themselves act as
 * hover triggers. So this component provides a "hover zone" that, when the user
 * hovers over the rail, shows a popover with the menu items.
 *
 * Implementation: We render a thin invisible strip next to the rail. When the user
 * hovers a category icon on the rail, the popover appears showing the menu items.
 *
 * NOTE: The actual flyout interaction is driven by category-rail hover events.
 * This component is the target panel that renders the flyout content.
 */

import React, { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { cn } from '@/lib/utils';
import {
    SidebarItemsType,
    type SidebarCategory,
} from '@/types/layout-container/layout-container-types';
import { Link, useNavigate } from '@tanstack/react-router';
import { NavMark, navRowClass, NavSectionLabel } from './nav-row';
import { OpenLinkProvider, useOpenAmong, useOpenLink } from './open-link';
import { useRailGroupLabel } from '@/hooks/useRailGroupLabel';
import {
    RAIL_GROUP_PRODUCT,
    railSectionLabelKey,
    sectionsForGroup,
} from '@/lib/capabilities/rail-groups';
import type { CategoryId } from './category-rail';
import type { DisplaySettingsData } from '@/types/display-settings';
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover';
import { CaretDown, LockKey } from '@phosphor-icons/react';
import { recordRecentTab } from './recent-tabs-store';
import { parseSidebarLink } from './helper';
import { Collapsible, CollapsibleTrigger, CollapsibleContent } from '@/components/ui/collapsible';

interface CollapsedCategoryFlyoutProps {
    activeCategory: CategoryId;
    sidebarItems: SidebarItemsType[];
    roleDisplay: DisplaySettingsData | null;
    instituteId?: string;
}

export const CollapsedCategoryFlyout: React.FC<CollapsedCategoryFlyoutProps> = ({
    activeCategory,
    sidebarItems,
    roleDisplay,
    instituteId,
}) => {
    // This component doesn't render anything visible.
    // The flyout behavior for collapsed state is handled inside the CategoryRail
    // via Popovers. But since the rail is purely the narrow bar, we need to
    // intercept category hover/click to show a menu.
    //
    // Approach: We don't need a separate visible component here.
    // Instead, the CategoryRail should trigger the popover directly.
    // However, to keep separation of concerns, this component can render
    // hidden popover triggers that align with the category rail positions.

    // For now, return null — the collapsed flyout interaction will be handled
    // by the CategoryRail's own popover/tooltip mechanism.
    // The actual collapsed hover menu is handled directly in the CategoryRail component.

    return null;
};

/**
 * CategoryFlyoutMenu — Used by the category rail in collapsed mode
 * to show a flyout popover with all tabs for a category.
 */
interface CategoryFlyoutMenuProps {
    category: SidebarCategory;
    items: SidebarItemsType[];
    children: React.ReactNode;
}

export const CategoryFlyoutMenu: React.FC<CategoryFlyoutMenuProps> = ({
    category,
    items,
    children,
}) => {
    const [isOpen, setIsOpen] = useState(false);
    const { t } = useTranslation('categoryRail');
    const groupLabel = useRailGroupLabel();
    const openLink = useOpenLink(items);

    return (
        <Popover open={isOpen} onOpenChange={setIsOpen}>
            <PopoverTrigger asChild>
                <div onMouseEnter={() => setIsOpen(true)} onMouseLeave={() => setIsOpen(false)}>
                    {children}
                </div>
            </PopoverTrigger>
            <PopoverContent
                side="right"
                align="start"
                className="ms-0.5 w-auto min-w-[220px] max-w-[280px] overflow-hidden bg-desk p-0" // design-lint-ignore: flyout width bounds, no size token
                onMouseEnter={() => setIsOpen(true)}
                onMouseLeave={() => setIsOpen(false)}
                onOpenAutoFocus={(e) => e.preventDefault()}
            >
                {/* Category header */}
                <div className="flex items-baseline gap-2 border-b px-4 py-2.5">
                    <p className="text-body font-semibold text-neutral-900">
                        {groupLabel(category)}
                    </p>
                    {RAIL_GROUP_PRODUCT[category] && (
                        <span className="text-caption font-medium text-neutral-500">
                            {RAIL_GROUP_PRODUCT[category]}
                        </span>
                    )}
                </div>

                {/* Menu items */}
                <div
                    className="max-h-[60vh] overflow-y-auto p-1.5" // design-lint-ignore: viewport-relative flyout scroll height
                >
                    {/* Same sections as the open panel (rail-groups.ts). */}
                    <OpenLinkProvider value={openLink}>
                        {sectionsForGroup(items, category).map((section) => (
                            <div key={section.id ?? section.items[0]?.id ?? 'all'}>
                                {section.id && (
                                    <NavSectionLabel>
                                        {t(railSectionLabelKey(section.id))}
                                    </NavSectionLabel>
                                )}
                                {section.items.map((item, idx) => (
                                    <FlyoutMenuItem
                                        key={item.id}
                                        item={item}
                                        category={category}
                                        onClose={() => setIsOpen(false)}
                                        showDividerAfter={
                                            !section.id &&
                                            idx < section.items.length - 1 &&
                                            shouldShowDivider(section.items, idx)
                                        }
                                    />
                                ))}
                            </div>
                        ))}
                    </OpenLinkProvider>
                </div>
            </PopoverContent>
        </Popover>
    );
};

// ─── Flyout Menu Item ──────────────────────────────────────────

interface FlyoutMenuItemProps {
    item: SidebarItemsType;
    category: SidebarCategory;
    onClose: () => void;
    showDividerAfter?: boolean;
}

const FlyoutMenuItem: React.FC<FlyoutMenuItemProps> = ({
    item,
    category,
    onClose,
    showDividerAfter,
}) => {
    const [subOpen, setSubOpen] = useState(false);
    const navigate = useNavigate();

    // Same matching as the expanded panel: links carry a query (?bucket=…,
    // ?status=…&lock=status) that a plain pathname check never sees.
    const activeSubLink = useOpenAmong(item.subItems?.map((s) => s.subItemLink) ?? []);
    const openHere = useOpenAmong([item.to]);
    const isActive = !!openHere || !!activeSubLink;

    if (item.locked) {
        return (
            <>
                <div
                    className={cn(navRowClass(), 'text-neutral-500')}
                    onClick={() => {
                        navigate({ to: '/locked-feature', search: { feature: item.title } });
                        onClose();
                    }}
                >
                    <LockKey size={16} className="shrink-0" />
                    <span className="truncate">{item.title}</span>
                </div>
                {showDividerAfter && <div className="mx-2 my-1 h-px bg-neutral-200" />}
            </>
        );
    }

    // Non-collapsible (no sub-items)
    if (!item.subItems || item.subItems.length === 0) {
        return (
            <>
                <Link
                    to={item.to}
                    className={navRowClass({ active: isActive })}
                    onClick={() => {
                        if (item.to) {
                            recordRecentTab({
                                id: item.id,
                                label: item.title,
                                route: item.to,
                                category,
                            });
                        }
                        onClose();
                    }}
                >
                    {isActive && <NavMark />}
                    {item.icon &&
                        React.createElement(item.icon, {
                            size: 16,
                            weight: isActive ? 'fill' : 'regular',
                            className: cn(
                                'shrink-0',
                                isActive ? 'text-primary-600' : 'text-neutral-500'
                            ),
                        })}
                    <span className="truncate">{item.title}</span>
                </Link>
                {showDividerAfter && <div className="mx-2 my-1 h-px bg-neutral-200" />}
            </>
        );
    }

    // Collapsible (has sub-items)
    return (
        <>
            <Collapsible open={subOpen || !!isActive} onOpenChange={setSubOpen}>
                <CollapsibleTrigger className={navRowClass({ within: !!isActive })}>
                    {item.icon &&
                        React.createElement(item.icon, {
                            size: 16,
                            weight: isActive ? 'fill' : 'regular',
                            className: cn(
                                'shrink-0',
                                isActive ? 'text-primary-600' : 'text-neutral-500'
                            ),
                        })}
                    <span className="flex-1 truncate">{item.title}</span>
                    <CaretDown
                        weight="bold"
                        className={cn(
                            'size-3 shrink-0 text-neutral-500 transition-transform',
                            (subOpen || isActive) && 'rotate-180'
                        )}
                    />
                </CollapsibleTrigger>
                <CollapsibleContent>
                    <div className="ms-5 flex flex-col gap-0.5 border-s border-neutral-200 px-1.5 py-1">
                        {item.subItems.map((sub, idx) => {
                            const isSubActive =
                                !!sub.subItemLink && sub.subItemLink === activeSubLink;
                            // A query in the link ("/settings?selectedTab=…") has to
                            // travel in `search` — the router won't parse it out of `to`.
                            const { to: subTo, search: subSearch } = parseSidebarLink(
                                sub.subItemLink
                            );
                            return (
                                <Link
                                    key={idx}
                                    to={subTo}
                                    search={subSearch}
                                    className={navRowClass({ active: isSubActive, nested: true })}
                                    onClick={(e) => {
                                        if (sub.locked) {
                                            e.preventDefault();
                                            navigate({
                                                to: '/locked-feature',
                                                search: { feature: sub.subItem || '' },
                                            });
                                        } else if (sub.subItemLink && sub.subItem) {
                                            recordRecentTab({
                                                id: `${item.id}-${sub.subItemId}`,
                                                label: sub.subItem,
                                                route: sub.subItemLink,
                                                category,
                                                parentId: item.id,
                                                parentLabel: item.title,
                                            });
                                        }
                                        onClose();
                                    }}
                                >
                                    {isSubActive && <NavMark />}
                                    <span className="truncate">{sub.subItem}</span>
                                    {sub.locked && (
                                        <LockKey
                                            size={12}
                                            className="ms-auto shrink-0 text-neutral-500"
                                        />
                                    )}
                                </Link>
                            );
                        })}
                    </div>
                </CollapsibleContent>
            </Collapsible>
            {showDividerAfter && <div className="mx-2 my-1 h-px bg-neutral-200" />}
        </>
    );
};

// ─── Helpers ───────────────────────────────────────────────────

/**
 * Determine if a divider should be shown after item at index.
 * Shows divider after items that have sub-items (acts as a section divider).
 */
function shouldShowDivider(items: SidebarItemsType[], index: number): boolean {
    const current = items[index];
    const next = items[index + 1];
    if (!next) return false;
    // Show divider when transitioning from a collapsible to non-collapsible or vice versa
    const currentHasSubs = current?.subItems && current.subItems.length > 0;
    const nextHasSubs = next?.subItems && next.subItems.length > 0;
    return !!currentHasSubs !== !!nextHasSubs;
}
