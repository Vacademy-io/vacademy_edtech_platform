/**
 * CategoryRail — The narrow left vertical bar (Gmail-style)
 *
 * Shows one icon per team group (Sales, Admissions, Marketing, Academics, Finance,
 * People, Store, Admin — lib/capabilities/rail-groups.ts) + Settings.
 * Each category has icon + small label below.
 * The open category is a lighter tile with the slanted stroke in the institute's colour.
 * Every colour comes from the --nav-* tokens, so a rail the institute saved in Settings >
 * Appearance reads correctly, light or dark.
 *
 * When the panel is collapsed, hovering a category shows a flyout popover
 * with all tabs for that category.
 */

import React from 'react';
import { useTranslation } from 'react-i18next';
import {
    Briefcase,
    GraduationCap,
    IdentificationBadge,
    Megaphone,
    Wallet,
    UsersThree,
    Wrench,
    GearSix,
    LockKey,
    Heartbeat,
    Bank,
    Storefront,
} from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import { NavMark } from './nav-row';
import { ConnectionStatusPill } from '@/components/common/perf/ConnectionStatusPill';
import { motion } from 'framer-motion';
import type { DisplaySettingsData } from '@/types/display-settings';
import { useNavigate, useRouter } from '@tanstack/react-router';
import { useSidebar } from '@/components/ui/sidebar';
import { SidebarItemsType, SidebarCategory } from '@/types/layout-container/layout-container-types';
import { CategoryFlyoutMenu } from './collapsed-category-flyout';
import { useIsMobile } from '@/hooks/use-mobile';
import { categoriesWithItems } from '@/lib/capabilities/nav-access';
import { itemsForGroup, RAIL_GROUP_PRODUCT, RAIL_GROUPS } from '@/lib/capabilities/rail-groups';
import { useRailGroupLabel } from '@/hooks/useRailGroupLabel';
import { NavItemMenu } from './nav-item-menu';
import { useTeamSettings } from './use-team-settings';
import { canOpenSettings } from '@/routes/settings/-utils/team-settings';
import { SETTINGS_MENU_ALL } from '@/routes/settings/-utils/settings-tab-aliases';

export type CategoryId = SidebarCategory | 'RECENT' | 'SETTINGS';

interface CategoryRailProps {
    activeCategory: CategoryId;
    onCategoryChange: (category: CategoryId) => void;
    roleDisplay: DisplaySettingsData | null;
    /** All sidebar items (used for flyout when collapsed) */
    sidebarItems?: SidebarItemsType[];
    /** Institute ID for filtering */
    instituteId?: string;
    /**
     * Drop categories with no tab to show. On only for MANAGED institutes (a
     * module switched off can empty a whole category); LEGACY keeps every
     * category as before.
     */
    hideEmptyCategories?: boolean;
    /** Groups the person hid for themselves (nav-preference.ts). */
    hiddenGroups?: Set<string>;
}

/** The look shared by every button on the rail: teams, Status and Settings. */
const railButtonClass = (active = false) =>
    cn(
        'relative flex w-full flex-col items-center gap-1 rounded-lg px-1 py-2 transition-colors',
        'focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-nav-text',
        active ? 'text-nav-active-text' : 'text-nav-text hover:bg-nav-surface-hover'
    );

const railLabelClass =
    'relative z-10 max-w-full truncate text-2xs font-medium leading-tight tracking-tight';

/** The tile behind the open team; it slides when the team changes. */
const RailActiveTile = () => (
    <motion.span
        layoutId="category-rail-active"
        className="absolute inset-0 rounded-lg bg-nav-active"
        transition={{ type: 'spring', bounce: 0, duration: 0.3 }}
    >
        <NavMark className="start-1 h-5 bg-nav-mark" />
    </motion.span>
);

interface CategoryConfig {
    id: CategoryId;
    label: string;
    icon: React.FC<any>;
}

const GROUP_ICONS: Partial<Record<SidebarCategory, CategoryConfig['icon']>> = {
    CRM: Briefcase,
    ADMISSIONS: IdentificationBadge,
    MARKETING: Megaphone,
    LMS: GraduationCap,
    FINANCE: Wallet,
    ERP: UsersThree,
    COMMERCE: Storefront,
    ADMIN: Wrench,
};

const buildBaseCategories = (label: (group: string) => string): CategoryConfig[] =>
    RAIL_GROUPS.map((id) => ({
        id,
        label: label(id),
        icon: GROUP_ICONS[id] ?? Bank,
    }));

export const CategoryRail: React.FC<CategoryRailProps> = ({
    activeCategory,
    onCategoryChange,
    roleDisplay,
    sidebarItems = [],
    instituteId,
    // Every mode now: with one group per team, an empty group would only be clutter.
    hideEmptyCategories = true,
    hiddenGroups,
}) => {
    const navigate = useNavigate();
    const router = useRouter();
    const currentRoute = router.state.location.pathname;
    const { state } = useSidebar();
    const isMobile = useIsMobile();
    const isPanelCollapsed = state === 'collapsed' && !isMobile;
    const { t } = useTranslation('categoryRail');
    const groupLabel = useRailGroupLabel();

    // The pinned Status link defaults visible for every role; an explicit
    // `false` hides it.
    const showStatusLink = roleDisplay?.ui?.showStatus !== false;
    // Settings gear visibility (canOpenSettings). Only admins' items hold the
    // 'settings' item is stripped for every non-admin role by
    // filterSidebarByRole. So:
    //   - Admins: shown unless explicitly hidden (showSettings !== false).
    //   - Non-admin roles (teacher/custom): the gear is NOT available by
    //     default; it appears only when the role is explicitly opted in
    //     (showSettings === true). Opting in also gives that role a doorway
    //     into the full settings page, so it stays deliberate/opt-in.
    const showSettingsButton = canOpenSettings(sidebarItems, roleDisplay);
    const addTeamSettings = useTeamSettings(sidebarItems, roleDisplay);

    // Sort categories by display settings order
    const sortedCategories = [...buildBaseCategories(groupLabel)].sort((a, b) => {
        const cfgA = roleDisplay?.sidebarCategories?.find((c) => c.id === a.id);
        const cfgB = roleDisplay?.sidebarCategories?.find((c) => c.id === b.id);
        return (cfgA?.order ?? 0) - (cfgB?.order ?? 0);
    });

    // Filter by visibility
    const nonEmptyCategories = hideEmptyCategories
        ? categoriesWithItems(sidebarItems, instituteId)
        : null;
    // Commerce is drawn only when the person has a commerce tab (module on and a
    // role that sees one), in every mode: unlike the other categories it must
    // never show up empty for an institute that does not have the module.
    const hasCommerceItems = sidebarItems.some(
        (item) =>
            item.category === 'COMMERCE' &&
            (!item.showForInstitute || item.showForInstitute === instituteId)
    );
    const visibleCategories = sortedCategories.filter((cat) => {
        if (hiddenGroups?.has(cat.id)) return false;
        if (cat.id === 'COMMERCE' && !hasCommerceItems) return false;
        if (nonEmptyCategories && !nonEmptyCategories.has(cat.id as SidebarCategory)) {
            return false;
        }
        const cfg = roleDisplay?.sidebarCategories?.find((c) => c.id === cat.id);
        return cfg ? cfg.visible !== false : true;
    });

    // The group on screen was just hidden ("Hide for me"): move to the first one left.
    const firstVisible = visibleCategories[0]?.id;
    const activeHidden = hiddenGroups?.has(activeCategory) ?? false;
    React.useEffect(() => {
        if (activeHidden && firstVisible) onCategoryChange(firstVisible);
    }, [activeHidden, firstVisible, onCategoryChange]);

    // Get items for a specific category (excluding settings from CRM)
    const getItemsForCategory = (catId: SidebarCategory) =>
        addTeamSettings(itemsForGroup(sidebarItems, catId, instituteId), catId);

    // The gear is lit only for the full settings list; a screen opened from a team's
    // menu keeps that team lit (team-settings.ts).
    const isSettingsActive = currentRoute.startsWith('/settings') && activeCategory === 'SETTINGS';

    const renderCategoryButton = (cat: CategoryConfig) => {
        const isActive = activeCategory === cat.id && !isSettingsActive;
        const isLocked =
            cat.id !== 'RECENT' &&
            roleDisplay?.sidebarCategories?.find((c) => c.id === cat.id)?.locked;

        const buttonContent = (
            <button
                type="button"
                data-tour={`category-${cat.id}`}
                className={cn(
                    railButtonClass(isActive),
                    isLocked && 'cursor-not-allowed opacity-60'
                )}
                onClick={() => {
                    if (isLocked) {
                        navigate({
                            to: '/locked-feature',
                            search: { feature: t('categoryFeatureLabel', { category: cat.label }) },
                        });
                        return;
                    }
                    onCategoryChange(cat.id);
                }}
            >
                {isActive && <RailActiveTile />}

                <span className="relative z-10">
                    {isLocked ? (
                        <LockKey size={22} />
                    ) : (
                        React.createElement(cat.icon, {
                            size: 22,
                            weight: isActive ? 'fill' : 'regular',
                        })
                    )}
                </span>

                <span title={cat.label} className={railLabelClass}>
                    {cat.label}
                </span>

                {/* The product a team works in: Sales is the CRM, Learning the LMS */}
                {RAIL_GROUP_PRODUCT[cat.id as SidebarCategory] && (
                    <span
                        className={cn(
                            'relative z-10 -mt-0.5 text-2xs leading-none tracking-tight',
                            // Faded only where it stands on the rail: on the open team's tile,
                            // which can be the institute's own colour, it keeps its full strength.
                            !isActive && 'opacity-70'
                        )}
                    >
                        {RAIL_GROUP_PRODUCT[cat.id as SidebarCategory]}
                    </span>
                )}
            </button>
        );

        // Right-click / long-press: who sees this group, or hide it for me.
        const withMenu = (node: React.ReactNode) => (
            <NavItemMenu
                key={cat.id}
                target={{ kind: 'group', id: cat.id as SidebarCategory }}
                label={cat.label}
            >
                {node}
            </NavItemMenu>
        );

        // When collapsed, wrap category buttons with flyout menus
        if (isPanelCollapsed && cat.id !== 'RECENT' && !isLocked) {
            const catItems = getItemsForCategory(cat.id as SidebarCategory);
            return withMenu(
                <CategoryFlyoutMenu category={cat.id as SidebarCategory} items={catItems}>
                    {buttonContent}
                </CategoryFlyoutMenu>
            );
        }

        return withMenu(buttonContent);
    };

    return (
        <div className="flex h-full w-20 shrink-0 flex-col items-center bg-nav-surface px-1.5 py-3">
            {/* Category Icons */}
            <div className="flex w-full flex-1 flex-col items-center gap-1">
                {visibleCategories.map((cat) => renderCategoryButton(cat))}
            </div>

            {/* ─── Service health / status page (external, pinned above Settings) ──── */}
            {/* Live speed indicator — always visible, directly above Status. */}
            <ConnectionStatusPill className={railButtonClass()} />

            {showStatusLink && (
                <a
                    href="https://status.vacademy.io"
                    target="_blank"
                    rel="noopener noreferrer"
                    className={railButtonClass()}
                    aria-label={t('serviceStatus')}
                    title={t('serviceStatus')}
                >
                    <Heartbeat size={22} />
                    <span className={railLabelClass}>{t('status')}</span>
                </a>
            )}

            {/* ─── Settings (admin-only, pinned to bottom) ──── */}
            {showSettingsButton && (
                <>
                    <div className="my-1.5 h-px w-8 bg-nav-text/25" />
                    <button
                        type="button"
                        className={railButtonClass(isSettingsActive)}
                        onClick={() => {
                            navigate({
                                to: '/settings',
                                search: { selectedTab: 'tab', menu: SETTINGS_MENU_ALL },
                            });
                            onCategoryChange('SETTINGS');
                        }}
                    >
                        {isSettingsActive && <RailActiveTile />}
                        <span className="relative z-10">
                            <GearSix size={22} weight={isSettingsActive ? 'fill' : 'regular'} />
                        </span>
                        <span className={railLabelClass}>{t('settings')}</span>
                    </button>
                </>
            )}
        </div>
    );
};
