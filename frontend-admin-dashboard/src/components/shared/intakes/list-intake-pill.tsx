/** Lead list heading: the intake this list collects for. Admins click it to change that. */
import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { CalendarPlus } from '@phosphor-icons/react';
import { isAdminForInstitute } from '@/lib/auth/roleUtils';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { fetchLeadListIntake, leadListIntakeKey, useIntakes } from './intakes';
import { LeadListIntakeDialog } from './lead-list-intake-dialog';

export function ListIntakePill({ audienceId }: { audienceId: string }) {
    const { t } = useTranslation('intakes');
    const instituteId = useInstituteDetailsStore((s) => s.instituteDetails?.id) ?? '';
    const { intakes } = useIntakes(instituteId);
    const { data } = useQuery({
        queryKey: leadListIntakeKey(audienceId),
        queryFn: () => fetchLeadListIntake(audienceId),
        enabled: intakes.length > 0 && !!audienceId,
    });
    const [open, setOpen] = useState(false);
    if (intakes.length === 0 || !data) return null;

    const name = intakes.find((i) => i.id === data.intake_id)?.name;
    const isAdmin = isAdminForInstitute(instituteId);
    if (!name && !isAdmin) return null;

    return (
        <>
            <button
                type="button"
                disabled={!isAdmin}
                onClick={() => setOpen(true)}
                className="mr-2 mt-2 inline-flex items-center gap-1.5 rounded-full border border-neutral-200 bg-white px-2.5 py-1 text-caption font-medium text-neutral-600 enabled:hover:border-primary-300 enabled:hover:text-primary-500"
            >
                <CalendarPlus className="size-3.5" />
                {name ? t('list.collectsFor', { name }) : t('list.choose')}
            </button>
            <LeadListIntakeDialog
                instituteId={instituteId}
                audienceId={audienceId}
                open={open}
                onOpenChange={setOpen}
            />
        </>
    );
}
