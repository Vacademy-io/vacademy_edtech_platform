import type { ReactNode } from 'react';
import { cn } from '@/lib/utils';

/** The bordered block every part of the OMR tab sits in (same look as the copy-intake panel). */
export const OmrCard = ({
    title,
    subtitle,
    actions,
    className,
    children,
}: {
    title: string;
    subtitle?: string;
    actions?: ReactNode;
    className?: string;
    children: ReactNode;
}) => (
    <section
        className={cn(
            'flex flex-col gap-4 rounded-xl border border-neutral-200 bg-white p-4 sm:p-5',
            className
        )}
    >
        <div className="flex flex-wrap items-start justify-between gap-3">
            <div className="min-w-0">
                <h3 className="text-title text-neutral-900">{title}</h3>
                {subtitle && <p className="text-caption text-neutral-500">{subtitle}</p>}
            </div>
            {actions && <div className="flex flex-wrap items-center gap-2">{actions}</div>}
        </div>
        {children}
    </section>
);
