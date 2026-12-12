import type { SidebarCategory } from '@/types/layout-container/layout-container-types';
import { resolveGroup } from '@/lib/capabilities/rail-groups';
/**
 * Sidebar Category Color Definitions
 *
 * Each category gets a vibrant, maximally-distinct color:
 * - CRM  → Teal   (business/professional)
 * - LMS  → Indigo (educational/knowledge)
 * - AI   → Rose   (retired group; kept for saved data)
 * - ERP  → Institute theme (primary-*)
 * - ADMISSIONS sky · MARKETING fuchsia · FINANCE emerald · ADMIN slate
 */

export interface CategoryColors {
    /** Text color class for active/hovered state */
    text: string;
    /** Light background class for active/hovered state */
    bg: string;
    /** Ring/border class */
    ring: string;
    /** Hover text class */
    hoverText: string;
    /** Hover bg class */
    hoverBg: string;
    /** Darker bg for the rail active indicator */
    railActiveBg: string;
    /** Pill active background */
    pillBg: string;
    /** Pill active text */
    pillText: string;
    /** Divider color */
    divider: string;
    /** Rail icon active color (filled) */
    railIconActive: string;
    /** Rail icon inactive color */
    railIconInactive: string;
}

export const CATEGORY_COLORS: Record<SidebarCategory, CategoryColors> = {
    CRM: {
        text: 'text-teal-700',
        bg: 'bg-teal-500',
        ring: 'ring-teal-200',
        hoverText: 'hover:text-teal-700',
        hoverBg: 'hover:bg-teal-50',
        // Rail active-pill stays neutral (bg-white / neutral-900 icon) rather
        // than category-tinted — it sits directly on the institute's brand
        // color (see --nav-surface in category-rail.tsx), so a third color in
        // that small area would clash more than help. The category color
        // shows up where it actually distinguishes something: the panel.
        railActiveBg: 'bg-white',
        pillBg: 'bg-teal-500',
        pillText: 'text-white',
        divider: 'border-teal-100',
        railIconActive: 'text-neutral-900',
        railIconInactive: 'text-white/70',
    },
    LMS: {
        text: 'text-indigo-700',
        bg: 'bg-indigo-500',
        ring: 'ring-indigo-200',
        hoverText: 'hover:text-indigo-700',
        hoverBg: 'hover:bg-indigo-50',
        railActiveBg: 'bg-white',
        pillBg: 'bg-indigo-500',
        pillText: 'text-white',
        divider: 'border-indigo-100',
        railIconActive: 'text-neutral-900',
        railIconInactive: 'text-white/70',
    },
    AI: {
        text: 'text-rose-700',
        bg: 'bg-rose-500',
        ring: 'ring-rose-200',
        hoverText: 'hover:text-rose-700',
        hoverBg: 'hover:bg-rose-50',
        railActiveBg: 'bg-white',
        pillBg: 'bg-rose-500',
        pillText: 'text-white',
        divider: 'border-rose-100',
        railIconActive: 'text-neutral-900',
        railIconInactive: 'text-white/70',
    },
    // ERP follows the institute's theme (primary-* is the brand ramp set by
    // ThemeProvider) instead of a fixed hue — a fixed amber clashed with every
    // non-orange brand.
    ERP: {
        text: 'text-primary-600',
        bg: 'bg-primary-500',
        ring: 'ring-primary-200',
        hoverText: 'hover:text-primary-600',
        hoverBg: 'hover:bg-primary-50',
        railActiveBg: 'bg-white',
        pillBg: 'bg-primary-500',
        pillText: 'text-white',
        divider: 'border-primary-100',
        railIconActive: 'text-neutral-900',
        railIconInactive: 'text-white/70',
    },
    // Commerce follows the institute's theme too, for the same reason as ERP.
    COMMERCE: {
        text: 'text-primary-600',
        bg: 'bg-primary-500',
        ring: 'ring-primary-200',
        hoverText: 'hover:text-primary-600',
        hoverBg: 'hover:bg-primary-50',
        railActiveBg: 'bg-white',
        pillBg: 'bg-primary-500',
        pillText: 'text-white',
        divider: 'border-primary-100',
        railIconActive: 'text-neutral-900',
        railIconInactive: 'text-white/70',
    },
    // Groups added with the team regroup (rail-groups.ts).
    ADMISSIONS: {
        text: 'text-sky-700',
        bg: 'bg-sky-500',
        ring: 'ring-sky-200',
        hoverText: 'hover:text-sky-700',
        hoverBg: 'hover:bg-sky-50',
        railActiveBg: 'bg-white',
        pillBg: 'bg-sky-500',
        pillText: 'text-white',
        divider: 'border-sky-100',
        railIconActive: 'text-neutral-900',
        railIconInactive: 'text-white/70',
    },
    MARKETING: {
        text: 'text-fuchsia-700',
        bg: 'bg-fuchsia-500',
        ring: 'ring-fuchsia-200',
        hoverText: 'hover:text-fuchsia-700',
        hoverBg: 'hover:bg-fuchsia-50',
        railActiveBg: 'bg-white',
        pillBg: 'bg-fuchsia-500',
        pillText: 'text-white',
        divider: 'border-fuchsia-100',
        railIconActive: 'text-neutral-900',
        railIconInactive: 'text-white/70',
    },
    FINANCE: {
        text: 'text-emerald-700',
        bg: 'bg-emerald-500',
        ring: 'ring-emerald-200',
        hoverText: 'hover:text-emerald-700',
        hoverBg: 'hover:bg-emerald-50',
        railActiveBg: 'bg-white',
        pillBg: 'bg-emerald-500',
        pillText: 'text-white',
        divider: 'border-emerald-100',
        railIconActive: 'text-neutral-900',
        railIconInactive: 'text-white/70',
    },
    ADMIN: {
        text: 'text-slate-700',
        bg: 'bg-slate-500',
        ring: 'ring-slate-200',
        hoverText: 'hover:text-slate-700',
        hoverBg: 'hover:bg-slate-50',
        railActiveBg: 'bg-white',
        pillBg: 'bg-slate-500',
        pillText: 'text-white',
        divider: 'border-slate-100',
        railIconActive: 'text-neutral-900',
        railIconInactive: 'text-white/70',
    },
};

/** Get colors for a category, defaulting to CRM */
export function getCategoryColors(category?: SidebarCategory): CategoryColors {
    return CATEGORY_COLORS[resolveGroup(category)] ?? CATEGORY_COLORS.CRM;
}
