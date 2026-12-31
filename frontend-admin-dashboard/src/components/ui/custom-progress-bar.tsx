import * as React from 'react';
import * as ProgressPrimitive from '@radix-ui/react-progress';

import { cn } from '@/lib/utils';

const ProgressBar = React.forwardRef<
    React.ElementRef<typeof ProgressPrimitive.Root>,
    React.ComponentPropsWithoutRef<typeof ProgressPrimitive.Root>
>(({ className, value, ...props }, ref) => (
    <ProgressPrimitive.Root
        ref={ref}
        className={cn('relative h-2 w-full overflow-hidden rounded-full bg-neutral-100', className)}
        {...props}
    >
        <ProgressPrimitive.Indicator
            className="size-full flex-1 bg-primary-solid transition-all"
            style={{ transform: `translateX(-${100 - (value || 0)}%)` }}
        />
    </ProgressPrimitive.Root>
));
ProgressBar.displayName = ProgressPrimitive.Root.displayName;

const ReverseProgressBar = React.forwardRef<
    React.ElementRef<typeof ProgressPrimitive.Root>,
    React.ComponentPropsWithoutRef<typeof ProgressPrimitive.Root>
>(({ className, value, ...props }, ref) => (
    <ProgressPrimitive.Root
        ref={ref}
        className={cn(
            'relative h-2 w-full overflow-hidden rounded-full bg-primary-solid',
            className
        )}
        {...props}
    >
        <ProgressPrimitive.Indicator
            className="size-full flex-1 bg-neutral-200 transition-all"
            style={{ transform: `translateX(${100 - (value || 0)}%)` }}
        />
    </ProgressPrimitive.Root>
));
ReverseProgressBar.displayName = ProgressPrimitive.Root.displayName;

export { ProgressBar, ReverseProgressBar };
