import { cn } from '@/lib/utils';
import type { PlotStatus, SitePlan, SitePlanPlot } from '../../-services/site-plan-service';

export const STATUS_FILL: Record<PlotStatus, string> = {
    AVAILABLE: 'fill-success-100 stroke-success-600',
    HOLD: 'fill-info-100 stroke-info-500',
    ON_REQUEST: 'fill-warning-100 stroke-warning-500',
    BOOKED: 'fill-neutral-300 stroke-neutral-500',
};

const SHAPE_FILL: Record<string, string> = {
    ground: 'fill-neutral-50 stroke-neutral-300',
    park: 'fill-success-200',
    road: 'fill-neutral-200',
};

interface SitePlanMapProps {
    plan: SitePlan;
    selected: Set<string>;
    /** A plot this returns false for is faded. */
    highlighted: (plot: SitePlanPlot) => boolean;
    onToggle: (code: string) => void;
    describe: (plot: SitePlanPlot) => string;
}

/** The layout, every plot a toggle. */
export const SitePlanMap = ({ plan, selected, highlighted, onToggle, describe }: SitePlanMapProps) => {
    const plots = new Map(plan.units.map((u) => [u.code, u]));
    return (
        <svg
            viewBox={`0 0 ${plan.drawing.width} ${plan.drawing.height}`}
            className="block h-auto w-full min-w-96 select-none"
            role="group"
            aria-label={plan.name}
        >
            {(plan.drawing.shapes ?? []).map((s, i) => (
                <path key={i} d={s.d} className={SHAPE_FILL[s.kind] ?? SHAPE_FILL.ground} />
            ))}
            {(plan.drawing.labels ?? []).map((l, i) => (
                <text
                    key={i}
                    transform={`translate(${l.x} ${l.y}) rotate(${l.angle ?? 0})`}
                    textAnchor="middle"
                    dominantBaseline="central"
                    fontSize={14}
                    className="fill-neutral-500"
                >
                    {l.text}
                </text>
            ))}
            {plan.drawing.units.map((u) => {
                const plot = plots.get(u.code);
                if (!plot) return null;
                const isSelected = selected.has(u.code);
                return (
                    <g
                        key={u.code}
                        role="checkbox"
                        tabIndex={0}
                        aria-checked={isSelected}
                        aria-label={describe(plot)}
                        onClick={() => onToggle(u.code)}
                        onKeyDown={(e) => {
                            if (e.key !== 'Enter' && e.key !== ' ') return;
                            e.preventDefault();
                            onToggle(u.code);
                        }}
                        className={cn(
                            'cursor-pointer outline-none focus-visible:[&>path]:stroke-primary-500',
                            !highlighted(plot) && !isSelected && 'opacity-20'
                        )}
                    >
                        <title>{describe(plot)}</title>
                        <path
                            d={u.d}
                            strokeWidth={isSelected ? 4 : 1.2}
                            className={cn(STATUS_FILL[plot.status], isSelected && 'stroke-primary-500')}
                        />
                        <text
                            x={u.x}
                            y={u.y}
                            textAnchor="middle"
                            dominantBaseline="central"
                            fontSize={12}
                            className={cn('fill-neutral-900', isSelected && 'font-bold')}
                        >
                            {u.code}
                            {plot.note ? ' •' : ''}
                        </text>
                    </g>
                );
            })}
        </svg>
    );
};
