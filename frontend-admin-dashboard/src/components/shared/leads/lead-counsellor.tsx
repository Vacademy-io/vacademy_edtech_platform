import { useTranslation } from 'react-i18next';
import { UserPlus } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import { LeadAvatar } from './lead-avatar';
import { counsellorDisplayName } from './counsellor-display';

interface LeadCounsellorProps {
    counsellorName?: string | null;
    /** Authoritative: a lead with an id is owned even when the name is missing. */
    counsellorId?: string | null;
    onAssign?: () => void;
    className?: string;
}

/**
 * Who looks after a lead, on the list and on the board card. The name itself is the button that
 * changes the counsellor, so it never loses its room to a second word beside it.
 */
export function LeadCounsellor({
    counsellorName,
    counsellorId,
    onAssign,
    className,
}: LeadCounsellorProps) {
    const { t } = useTranslation('crmPages');
    const owner = counsellorDisplayName({
        assigned_counselor_id: counsellorId,
        assigned_counselor_name: counsellorName,
    });
    const press = (e: React.MouseEvent) => {
        e.stopPropagation();
        onAssign?.();
    };
    if (owner) {
        const face = (
            <>
                <LeadAvatar name={owner} size="sm" />
                <span className="truncate text-body text-neutral-900">{owner}</span>
            </>
        );
        if (!onAssign)
            return <div className={cn('flex min-w-0 items-center gap-2', className)}>{face}</div>;
        return (
            <button
                type="button"
                onClick={press}
                title={`${owner} · ${t('leadCard.reassign')}`}
                className={cn(
                    'flex min-w-0 items-center gap-2 rounded-md text-start underline-offset-2 hover:underline focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring',
                    className
                )}
            >
                {face}
            </button>
        );
    }
    return (
        <button
            type="button"
            onClick={press}
            className={cn(
                'inline-flex h-7 items-center gap-1.5 rounded-md text-body font-medium text-neutral-600 hover:text-neutral-900 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring',
                className
            )}
        >
            <UserPlus className="size-4" />
            {t('leadCard.assign')}
        </button>
    );
}
