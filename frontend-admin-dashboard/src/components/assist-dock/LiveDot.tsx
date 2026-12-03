import { cn } from '@/lib/utils';

/** Same pulsing dot as the live-class dashboard's "Live now" panel. `onRed` = white, for a red button. */
export function LiveDot({ className, onRed = false }: { className?: string; onRed?: boolean }) {
    return (
        <span className={cn('relative flex size-2.5', className)}>
            <span
                className={cn(
                    'absolute inline-flex size-full animate-ping rounded-full opacity-75 motion-reduce:animate-none',
                    onRed ? 'bg-white' : 'bg-danger-400'
                )}
            />
            <span
                className={cn(
                    'relative inline-flex size-2.5 rounded-full',
                    onRed ? 'bg-white' : 'bg-danger-500'
                )}
            />
        </span>
    );
}
