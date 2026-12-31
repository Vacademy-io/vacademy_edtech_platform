import { getTerminology } from '@/components/common/layout-container/sidebar/utils';
import { StatusPill } from '@/components/design-system/status-chips';
import { ContentTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';

/**
 * "Converted" against a lead that has been enrolled into a course (conversion_status is
 * CONVERTED). The lists keep those rows in view, so a counsellor can tell them at a glance.
 * Nothing for every other lead.
 */
export function LeadConversionBadge({
    conversionStatus,
    className,
}: {
    conversionStatus?: string | null;
    className?: string;
}) {
    if ((conversionStatus ?? '').toUpperCase() !== 'CONVERTED') return null;
    return (
        <span
            title={`Enrolled into a ${getTerminology(ContentTerms.Course, SystemTerms.Course).toLocaleLowerCase()}`}
            className={className}
        >
            <StatusPill tone="success">Converted</StatusPill>
        </span>
    );
}
