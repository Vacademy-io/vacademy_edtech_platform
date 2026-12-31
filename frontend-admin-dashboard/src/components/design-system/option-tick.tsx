import { Check } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';

/** The tick box in front of an option in a menu where several can be picked. */
export const OptionTick = ({ checked, className }: { checked: boolean; className?: string }) => (
    <span
        aria-hidden
        className={cn(
            'flex size-4 shrink-0 items-center justify-center rounded-xs border',
            checked
                ? 'border-primary-solid bg-primary-solid text-primary-foreground'
                : 'border-neutral-400 bg-background',
            className
        )}
    >
        {checked && <Check className="!size-3" weight="bold" />}
    </span>
);
