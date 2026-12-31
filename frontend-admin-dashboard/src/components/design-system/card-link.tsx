import type { ReactNode } from 'react';
import { cn } from '@/lib/utils';
import { HrefLink } from './href-link';

const LOOK =
    'whitespace-nowrap rounded-sm text-body font-medium text-primary-600 underline-offset-4 hover:underline focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring';

/** The quiet link at the end of a card's title row: "View all", "Manage". */
export const CardLink = ({
    href,
    onClick,
    className,
    children,
}: {
    href?: string;
    /** When it opens something on this page instead. */
    onClick?: () => void;
    className?: string;
    children: ReactNode;
}) =>
    href ? (
        <HrefLink href={href} className={cn(LOOK, className)}>
            {children}
        </HrefLink>
    ) : (
        <button type="button" onClick={onClick} className={cn(LOOK, className)}>
            {children}
        </button>
    );
