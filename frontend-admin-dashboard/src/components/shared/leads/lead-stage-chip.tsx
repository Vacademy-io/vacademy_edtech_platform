import { cn } from '@/lib/utils';
import { tierChipStyle, useLeadTiers, type LeadTierCatalog } from '@/hooks/use-lead-tiers';

/**
 * LeadStageChip — the Orbitra-style "Lead Stage" soft pill.
 *
 * Stage is derived from the lead's tier (HOT / WARM / COLD) unless the lead has
 * already converted, in which case it shows a "Converted" success chip (matching
 * the table rule that suppresses the tier badge for converted leads). When no
 * tier is known yet, it falls back to a neutral "New" pill.
 */

export type StageAccent = 'red' | 'amber' | 'blue' | 'emerald' | 'neutral';

const ACCENT_STYLES: Record<StageAccent, string> = {
    red: 'bg-danger-50 text-danger-700',
    amber: 'bg-warning-50 text-warning-700',
    blue: 'bg-info-50 text-info-700',
    emerald: 'bg-success-50 text-success-700',
    neutral: 'bg-neutral-100 text-neutral-700',
};

const TIER_TO_STAGE: Record<string, { label: string; accent: StageAccent }> = {
    HOT: { label: 'Hot', accent: 'red' },
    WARM: { label: 'Warm', accent: 'amber' },
    COLD: { label: 'Cold', accent: 'blue' },
};

interface LeadStageChipProps {
    tier?: string | null;
    conversionStatus?: string | null;
    className?: string;
}

/**
 * Resolve the stage pill for a lead. With a catalog, any known tier key maps to
 * its configured label + hex colour (returned as `color`, accent 'neutral');
 * without one the legacy HOT/WARM/COLD accents apply.
 */
export function resolveStage(
    tier?: string | null,
    conversionStatus?: string | null,
    catalog?: Pick<LeadTierCatalog, 'byKey'>
): { label: string; accent: StageAccent; color?: string } {
    if ((conversionStatus ?? '').toUpperCase() === 'CONVERTED') {
        return { label: 'Converted', accent: 'emerald' };
    }
    const key = (tier ?? '').toUpperCase();
    const row = catalog?.byKey(key);
    if (row) return { label: row.label, accent: 'neutral', color: row.color || undefined };
    return TIER_TO_STAGE[key] ?? { label: 'New', accent: 'neutral' };
}

export function LeadStageChip({ tier, conversionStatus, className }: LeadStageChipProps) {
    const catalog = useLeadTiers();
    const { label, accent, color } = resolveStage(tier, conversionStatus, catalog);
    return (
        <span
            className={cn(
                'inline-flex items-center rounded-full px-2 py-0.5 text-caption font-medium',
                !color && ACCENT_STYLES[accent],
                className
            )}
            // Inline style: tier colour is admin-picked hex with no design-token equivalent.
            style={color ? tierChipStyle(color) : undefined}
        >
            {label}
        </span>
    );
}
