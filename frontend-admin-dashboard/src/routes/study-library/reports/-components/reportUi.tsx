import { ReactNode } from 'react';
import { SectionCard as HouseSectionCard } from '@/components/design-system/section-card';

/** The blocks every Learning Report is built from. */

export function SectionCard({
    title,
    subtitle,
    info,
    action,
    children,
    bodyClassName,
}: {
    title: string;
    subtitle?: string;
    /** Kept so callers need no change; titles are type only. */
    icon?: ReactNode;
    info?: string;
    action?: ReactNode;
    children: ReactNode;
    bodyClassName?: string;
}) {
    return (
        <HouseSectionCard
            title={title}
            description={subtitle}
            info={info}
            actions={action}
            bodyClassName={bodyClassName}
        >
            {children}
        </HouseSectionCard>
    );
}

/** Compact, branded report header strip with course/duration + actions. */
export function ReportHeader({
    title,
    chips,
    actions,
}: {
    title: string;
    chips?: ReactNode;
    actions?: ReactNode;
}) {
    return (
        <div className="rounded-lg border border-neutral-200 bg-white px-5 py-4">
            <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
                <div className="space-y-1.5">
                    <h3 className="text-title text-neutral-900">{title}</h3>
                    {chips && <div className="flex flex-wrap items-center gap-2">{chips}</div>}
                </div>
                {actions && <div className="flex flex-wrap items-center gap-2">{actions}</div>}
            </div>
        </div>
    );
}
