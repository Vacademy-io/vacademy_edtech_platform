import { Coins, Warning } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import { coverageLabel, type PlanCoverage } from './aiPlan';

interface ToolCostBadgeProps {
    /** Estimated parametric cost in credits. */
    credits: number | null;
    /** false → not enough balance (badge turns amber + warning). */
    sufficient?: boolean | null;
    loading?: boolean;
    className?: string;
    /** The institute's AI plan pays (see useToolCostPreview().coverage). */
    coverage?: PlanCoverage | null;
}

/**
 * Inline "≈ N credits" chip shown next to a tool's Generate button. Matches the
 * AiCreditsPanel badge styling. Read-only — purely informational.
 */
export function ToolCostBadge({
    credits,
    sufficient,
    loading,
    className,
    coverage,
}: ToolCostBadgeProps) {
    const notEnough = sufficient === false;
    if (coverage && !loading) {
        return (
            <div
                className={cn(
                    'inline-flex items-center gap-1.5 rounded-full bg-success-50 px-2 py-0.5 text-caption font-medium text-success-700',
                    className
                )}
                title={`About ${credits ?? '…'} credits at list price. ${coverageLabel(coverage)} (${coverage.planName}).`}
            >
                <Coins className="size-3.5" />
                <span>{coverageLabel(coverage)}</span>
            </div>
        );
    }
    return (
        <div
            className={cn(
                'inline-flex items-center gap-1.5 rounded-full px-2 py-0.5 text-caption font-medium tabular-nums',
                notEnough ? 'bg-warning-50 text-warning-700' : 'bg-neutral-100 text-neutral-700',
                className
            )}
            title={
                notEnough
                    ? 'Estimated cost exceeds your current credit balance'
                    : 'Estimated credit cost for this action'
            }
        >
            <Coins className="size-3.5" />
            <span>≈ {loading || credits == null ? '…' : credits} credits</span>
            {notEnough && <Warning className="size-3" weight="fill" />}
        </div>
    );
}
