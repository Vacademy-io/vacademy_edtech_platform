import React from 'react';
import { Link, useNavigate } from '@tanstack/react-router';
import { SidebarItemProps } from '../../../../types/layout-container/layout-container-types';
import { cn } from '@/lib/utils';
import { LockKey } from '@phosphor-icons/react';
import { recordRecentTab } from './recent-tabs-store';
import { NavMark, navRowClass } from './nav-row';
import { useOpenAmong } from './open-link';

export const NonCollapsibleItem = ({ icon, title, to, locked, category }: SidebarItemProps) => {
    const navigate = useNavigate();
    const isActive = !!useOpenAmong([to]);

    const handleLockedClick = (e: React.MouseEvent) => {
        if (locked) {
            e.preventDefault();
            e.stopPropagation();
            navigate({ to: '/locked-feature', search: { feature: title } });
        }
    };

    const handleClick = () => {
        if (!locked && to) {
            recordRecentTab({
                id: title,
                label: title,
                route: to,
                category: category || 'CRM',
            });
        }
    };

    // Locked state
    if (locked) {
        return (
            <div className={cn(navRowClass(), 'text-neutral-500')} onClick={handleLockedClick}>
                <LockKey size={18} className="shrink-0" />
                <span className="truncate">{title}</span>
            </div>
        );
    }

    return (
        <Link
            to={to}
            className={navRowClass({ active: isActive })}
            aria-current={isActive ? 'page' : undefined}
            onClick={handleClick}
        >
            {isActive && <NavMark />}
            {icon &&
                React.createElement(icon, {
                    size: 18,
                    weight: isActive ? 'fill' : 'regular',
                    className: cn('shrink-0', isActive ? 'text-primary-600' : 'text-neutral-500'),
                })}
            <span className="truncate">{title}</span>
        </Link>
    );
};
