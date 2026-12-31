import type { ReactNode } from 'react';
import { Info } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import { Tooltip, TooltipContent, TooltipProvider, TooltipTrigger } from '@/components/ui/tooltip';

/**
 * The small "i" that explains a number or a title. It is a focusable label, not a button, so it
 * can sit inside a link or a clickable cell.
 */
export function InfoTip({ text, className }: { text: ReactNode; className?: string }) {
    return (
        <TooltipProvider delayDuration={200}>
            <Tooltip>
                <TooltipTrigger asChild>
                    <span
                        tabIndex={0}
                        aria-label={typeof text === 'string' ? text : undefined}
                        className={cn(
                            'inline-flex shrink-0 cursor-help rounded-full text-neutral-400 transition-colors hover:text-neutral-600 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring',
                            className
                        )}
                    >
                        <Info size={14} />
                    </span>
                </TooltipTrigger>
                <TooltipContent className="max-w-xs font-normal">{text}</TooltipContent>
            </Tooltip>
        </TooltipProvider>
    );
}
