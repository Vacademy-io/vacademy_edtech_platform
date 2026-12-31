import { cn } from '@/lib/utils';
import { chartColor } from './charts/chart-kit';

export interface SplitPart {
    key: string;
    label: string;
    value: number;
    /** A colour the institute chose for this thing. Left out: the next chart colour. */
    color?: string | null;
}

/**
 * One bar cut into its parts: what a whole is made of. The list under it names the parts and
 * prints the numbers, so the bar itself carries no text.
 */
export function SplitBar({
    parts,
    label,
    className,
}: {
    parts: ReadonlyArray<SplitPart>;
    label: string;
    className?: string;
}) {
    const shown = parts.map((part, index) => ({ ...part, index })).filter((part) => part.value > 0);
    return (
        <div role="img" aria-label={label} className={cn('flex h-2.5 w-full gap-0.5', className)}>
            {shown.length === 0 && <span className="flex-1 rounded-full bg-neutral-100" />}
            {shown.map((part) => {
                const color = part.color ?? chartColor(part.index);
                return (
                    <span
                        key={part.key}
                        title={part.label}
                        className="min-w-1 basis-0 rounded-sm first:rounded-s-full last:rounded-e-full"
                        style={{ flexGrow: part.value, backgroundColor: color }} // design-lint-ignore: the share and the colour are data
                    />
                );
            })}
        </div>
    );
}
