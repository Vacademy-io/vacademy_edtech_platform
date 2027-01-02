import { cn } from '@/lib/utils';

const WIDTH = 96;
const HEIGHT = 28;
const EDGE = 3;

/**
 * How a number moved, drawn small beside it: a grey line with only the latest point in the
 * institute's colour. No axes and no fill, because the number next to it is the message.
 */
export function Sparkline({
    values,
    className,
}: {
    /** Oldest first. A day with nothing to measure is null; the line runs straight across it. */
    values: ReadonlyArray<number | null>;
    className?: string;
}) {
    const known = values.filter((v): v is number => v !== null);
    if (known.length < 2) return null;
    const low = Math.min(...known);
    const high = Math.max(...known);
    // Nothing happened on any day: the number beside it already says so.
    if (low === 0 && high === 0) return null;
    const points = values.flatMap((value, i) =>
        value === null
            ? []
            : [
                  {
                      x: EDGE + (i * (WIDTH - 2 * EDGE)) / (values.length - 1),
                      y:
                          high === low
                              ? HEIGHT / 2
                              : EDGE + (1 - (value - low) / (high - low)) * (HEIGHT - 2 * EDGE),
                  },
              ]
    );
    const last = points[points.length - 1]!;
    return (
        <svg
            aria-hidden
            viewBox={`0 0 ${WIDTH} ${HEIGHT}`}
            className={cn('h-7 w-24 shrink-0', className)}
        >
            <polyline
                points={points.map((p) => `${p.x.toFixed(1)},${p.y.toFixed(1)}`).join(' ')}
                fill="none"
                className="stroke-neutral-400"
                strokeWidth={1.5}
                strokeLinejoin="round"
                strokeLinecap="round"
            />
            <circle cx={last.x} cy={last.y} r={2.5} className="fill-primary-500" />
        </svg>
    );
}
