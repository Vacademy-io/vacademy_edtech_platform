import { Collapsible, CollapsibleTrigger, CollapsibleContent } from '@/components/ui/collapsible';
import { useEffect, useState } from 'react';
import React from 'react';
import { SidebarItemProps } from '../../../../types/layout-container/layout-container-types';
import { Link, useLocation, useNavigate } from '@tanstack/react-router';
import { cn } from '@/lib/utils';
import { CaretDown, LockKey } from '@phosphor-icons/react';
import { recordRecentTab } from './recent-tabs-store';
import { parseSidebarLink } from './helper';
import { NavMark, navRowClass } from './nav-row';
import { useOpenAmong } from './open-link';

export const CollapsibleItem = ({
    icon,
    title,
    to,
    subItems,
    locked,
    category,
}: SidebarItemProps) => {
    const navigate = useNavigate();

    // useLocation, not router.state: a filter change only rewrites the query, and
    // the highlight has to follow it.
    const { pathname: currentRoute } = useLocation();

    // Most-specific match wins; see pickActiveSidebarLink for pinned (`lock=`) sub-tabs.
    const activeSubLink = useOpenAmong(subItems?.map((item) => item.subItemLink) ?? []);

    const routeMatches = !!activeSubLink || currentRoute === to;
    // Open from the first frame on its own pages: the menu is drawn again with every page.
    const [isOpen, setIsOpen] = useState(routeMatches);

    const handleLockedClick = (e: React.MouseEvent, featureName: string) => {
        if (locked) {
            e.preventDefault();
            e.stopPropagation();
            navigate({ to: '/locked-feature', search: { feature: featureName } });
        }
    };

    const handleLockedSubItemClick = (
        e: React.MouseEvent,
        featureName: string,
        isSubLocked?: boolean
    ) => {
        if (isSubLocked) {
            e.preventDefault();
            e.stopPropagation();
            navigate({ to: '/locked-feature', search: { feature: featureName } });
        }
    };

    const handleSubItemClick = (subItem: { subItem?: string; subItemLink?: string }) => {
        if (subItem.subItemLink && subItem.subItem) {
            recordRecentTab({
                id: `${title}-${subItem.subItem}`,
                label: subItem.subItem,
                route: subItem.subItemLink,
                category: category || 'CRM',
                parentId: title,
                parentLabel: title,
            });
        }
    };

    useEffect(() => {
        if (routeMatches) {
            setIsOpen(true);
        }
    }, [routeMatches]);

    // Locked state
    if (locked) {
        return (
            <div
                className={cn(navRowClass(), 'text-neutral-500')}
                onClick={(e) => handleLockedClick(e, title)}
            >
                <LockKey size={18} className="shrink-0" />
                <span className="truncate">{title}</span>
            </div>
        );
    }

    // Normal expanded panel rendering
    return (
        <Collapsible className="group/collapsible" open={isOpen} onOpenChange={setIsOpen}>
            <CollapsibleTrigger className={navRowClass({ within: routeMatches })}>
                {icon &&
                    React.createElement(icon, {
                        size: 18,
                        weight: routeMatches ? 'fill' : 'regular',
                        className: cn(
                            'shrink-0',
                            routeMatches ? 'text-primary-600' : 'text-neutral-500'
                        ),
                    })}
                <span className="flex-1 truncate">{title}</span>
                <CaretDown
                    className={cn(
                        'size-3 shrink-0 text-neutral-500 transition-transform duration-200',
                        isOpen && 'rotate-180'
                    )}
                    weight="bold"
                />
            </CollapsibleTrigger>

            <CollapsibleContent className="data-[state=closed]:animate-collapsible-up data-[state=open]:animate-collapsible-down overflow-hidden transition-all">
                {/* The side padding keeps the open line's shadow from being cut off. */}
                <div className="ms-5 flex flex-col gap-0.5 border-s border-neutral-200 px-1.5 py-1">
                    {subItems?.map((obj, key) => {
                        const isSubActive = !!obj.subItemLink && obj.subItemLink === activeSubLink;
                        // Links can carry a query ("/settings?selectedTab=…"); the
                        // router needs that half in `search`, not in `to`.
                        const { to: subTo, search: subSearch } = parseSidebarLink(obj.subItemLink);
                        return (
                            <Link
                                to={subTo}
                                search={subSearch}
                                key={key}
                                className={navRowClass({ active: isSubActive, nested: true })}
                                aria-current={isSubActive ? 'page' : undefined}
                                onClick={(e) => {
                                    handleLockedSubItemClick(e, obj.subItem || '', obj.locked);
                                    handleSubItemClick(obj);
                                }}
                            >
                                {isSubActive && <NavMark />}
                                <span className="truncate">{obj.subItem}</span>
                                {obj.locked && (
                                    <LockKey className="ms-auto size-3 shrink-0 text-neutral-500" />
                                )}
                            </Link>
                        );
                    })}
                </div>
            </CollapsibleContent>
        </Collapsible>
    );
};
