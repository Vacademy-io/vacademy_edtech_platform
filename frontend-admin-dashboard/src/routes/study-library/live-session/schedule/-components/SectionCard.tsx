import type { ReactNode } from 'react';
import { SectionCard as HouseSectionCard } from '@/components/design-system/section-card';

interface SectionCardProps {
    /** Kept so callers need no change; titles are type only. */
    icon?: ReactNode;
    title: string;
    description?: string;
    children: ReactNode;
    /** Optional content to render on the right side of the header (e.g. a badge). */
    headerRight?: ReactNode;
    className?: string;
    contentClassName?: string;
}

export const SectionCard = ({
    title,
    description,
    children,
    headerRight,
    className,
    contentClassName,
}: SectionCardProps) => (
    <HouseSectionCard
        title={title}
        description={description}
        actions={headerRight}
        className={className}
        bodyClassName={contentClassName}
    >
        {children}
    </HouseSectionCard>
);
