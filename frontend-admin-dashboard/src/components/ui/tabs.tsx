import * as React from 'react';
import * as TabsPrimitive from '@radix-ui/react-tabs';

import { cn } from '@/lib/utils';

/**
 * Two looks, each for one job:
 * - `line`: the parts of a page, in a row under its title;
 * - `track` (default): a choice inside a block, a dialog or a toolbar. Same look as `Segmented`.
 */
type TabsVariant = 'track' | 'line';
const TabsVariantContext = React.createContext<TabsVariant>('track');

const LIST: Record<TabsVariant, string> = {
    track: 'inline-flex h-9 items-center justify-center gap-0.5 rounded-lg bg-neutral-100 p-1 text-neutral-600',
    line: 'no-scrollbar flex w-full items-stretch justify-start gap-6 overflow-x-auto text-neutral-600 shadow-baseline',
};

const TRIGGER: Record<TabsVariant, string> = {
    track: 'justify-center rounded-md px-3 py-1 data-[state=active]:bg-card data-[state=active]:text-neutral-900 data-[state=active]:shadow-button',
    line: 'shrink-0 border-b-2 border-transparent pb-2.5 pt-1.5 data-[state=active]:border-primary-500 data-[state=active]:text-neutral-900',
};

const TRIGGER_BASE =
    'inline-flex items-center gap-1.5 whitespace-nowrap text-body font-medium transition-colors hover:text-neutral-900 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-ring disabled:pointer-events-none disabled:opacity-50';

/**
 * The `line` look for buttons that filter a list and are not tabs to a screen reader.
 * Set `data-state="active"` on the one in use.
 */
export const LINE_TABS = {
    list: LIST.line,
    trigger: cn(TRIGGER_BASE, TRIGGER.line),
} as const;

const Tabs = TabsPrimitive.Root;

const TabsList = React.forwardRef<
    React.ElementRef<typeof TabsPrimitive.List>,
    React.ComponentPropsWithoutRef<typeof TabsPrimitive.List> & { variant?: TabsVariant }
>(({ className, variant = 'track', ...props }, ref) => (
    <TabsVariantContext.Provider value={variant}>
        <TabsPrimitive.List ref={ref} className={cn(LIST[variant], className)} {...props} />
    </TabsVariantContext.Provider>
));
TabsList.displayName = TabsPrimitive.List.displayName;

const TabsTrigger = React.forwardRef<
    React.ElementRef<typeof TabsPrimitive.Trigger>,
    React.ComponentPropsWithoutRef<typeof TabsPrimitive.Trigger>
>(({ className, ...props }, ref) => {
    const variant = React.useContext(TabsVariantContext);
    return (
        <TabsPrimitive.Trigger
            ref={ref}
            className={cn(TRIGGER_BASE, TRIGGER[variant], className)}
            {...props}
        />
    );
});
TabsTrigger.displayName = TabsPrimitive.Trigger.displayName;

/** How many things are behind a tab: a plain number, never a coloured badge. */
const TabCount = ({ className, ...props }: React.HTMLAttributes<HTMLSpanElement>) => (
    <span
        className={cn('text-caption font-medium tabular-nums text-neutral-500', className)}
        {...props}
    />
);

const TabsContent = React.forwardRef<
    React.ElementRef<typeof TabsPrimitive.Content>,
    React.ComponentPropsWithoutRef<typeof TabsPrimitive.Content>
>(({ className, ...props }, ref) => (
    <TabsPrimitive.Content
        ref={ref}
        className={cn(
            'mt-2 rounded-md focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2',
            className
        )}
        {...props}
    />
));
TabsContent.displayName = TabsPrimitive.Content.displayName;

export { Tabs, TabsList, TabsTrigger, TabsContent, TabCount };
