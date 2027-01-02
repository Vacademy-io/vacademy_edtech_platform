import type { ReactNode } from 'react';
import type { Icon } from '@phosphor-icons/react';
import { WarningCircle } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { EmptyState as HouseEmptyState, ErrorState } from '@/components/design-system/empty-state';
import { Highlights } from '@/components/design-system/highlights';
import { SectionCard as HouseSectionCard } from '@/components/design-system/section-card';

interface SectionCardProps {
    title: string;
    description?: string;
    /** Kept so callers need no change; titles are type only. */
    Icon?: Icon;
    /** Before the title — e.g. a step number. */
    badge?: ReactNode;
    action?: ReactNode;
    children: ReactNode;
    className?: string;
    /** Adds a danger outline when the section holds a blocking error. */
    invalid?: boolean;
    /** DOM id, so a progress step or "Edit" link can scroll to this card. */
    id?: string;
}

export function SectionCard({
    title,
    description,
    badge,
    action,
    children,
    className,
    invalid,
    id,
}: SectionCardProps) {
    return (
        <HouseSectionCard
            id={id}
            title={title}
            description={description}
            leading={badge}
            actions={action}
            invalid={invalid}
            className={className}
            bodyClassName="space-y-4"
        >
            {children}
        </HouseSectionCard>
    );
}

export function FieldError({ message }: { message?: string }) {
    if (!message) return null;
    return (
        <p className="flex items-start gap-1 text-caption text-danger-600">
            <WarningCircle className="mt-0.5 size-3.5 shrink-0" weight="fill" />
            <span>{message}</span>
        </p>
    );
}

export function FieldHint({ children }: { children: ReactNode }) {
    return <p className="text-caption text-muted-foreground">{children}</p>;
}

interface IssueSummaryProps {
    blockers: string[];
    warnings: string[];
    /** Only render blockers once the user has tried to move on. */
    showBlockers: boolean;
}

export function IssueSummary({ blockers, warnings, showBlockers }: IssueSummaryProps) {
    const { t } = useTranslation('announcementCreatePrimitives');
    const visibleBlockers = showBlockers ? blockers : [];
    if (visibleBlockers.length === 0 && warnings.length === 0) return null;

    return (
        <Highlights
            className="grid-cols-1 sm:grid-cols-1 md:grid-cols-1"
            items={[
                ...(visibleBlockers.length > 0
                    ? [
                          {
                              key: 'blockers',
                              tone: 'danger' as const,
                              title: t('issueSummary.title', { count: visibleBlockers.length }),
                              text: <IssueList issues={visibleBlockers} />,
                          },
                      ]
                    : []),
                ...(warnings.length > 0
                    ? [
                          {
                              key: 'warnings',
                              tone: 'warning' as const,
                              title: t('issueSummary.worthChecking'),
                              text: <IssueList issues={warnings} />,
                          },
                      ]
                    : []),
            ]}
        />
    );
}

const IssueList = ({ issues }: { issues: string[] }) => (
    <span className="flex flex-col gap-0.5">
        {issues.map((issue) => (
            <span key={issue}>{issue}</span>
        ))}
    </span>
);

/** Shown instead of an empty list when a lookup fails, so the user can recover without a reload. */
export function LoadFailure({
    message,
    onRetry,
    className,
}: {
    message: string;
    onRetry?: () => void;
    className?: string;
}) {
    return <ErrorState title={message} onRetry={onRetry} className={className} />;
}

interface EmptyStateProps {
    /** Kept so callers need no change; the house empty state draws its own mark. */
    Icon?: Icon;
    title: string;
    description?: string;
    action?: ReactNode;
    className?: string;
}

export function EmptyState({ title, description, action, className }: EmptyStateProps) {
    return (
        <HouseEmptyState
            compact
            title={title}
            description={description}
            action={action}
            className={className}
        />
    );
}

/** Small labelled key/value used across the review step and preview rail. */
export function SummaryRow({ label, children }: { label: string; children: ReactNode }) {
    return (
        <div className="grid gap-1 py-2 sm:grid-cols-[10rem_1fr] sm:gap-4">
            <dt className="text-caption font-semibold text-muted-foreground">{label}</dt>
            <dd className="min-w-0 text-body text-foreground">{children}</dd>
        </div>
    );
}
