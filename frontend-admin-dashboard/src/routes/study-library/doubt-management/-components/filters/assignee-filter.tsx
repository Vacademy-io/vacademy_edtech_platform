import { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { MultiSelectFilter } from '@/components/shared/leads/multi-select-filter';
import { useInstituteAssignees } from '@/routes/dashboard/-hooks/useInstituteAssignees';
import { getInstituteId } from '@/constants/helper';
import { useDoubtFilters } from '../../-stores/filter-store';

const UNASSIGNED_VALUE = '__unassigned__';

/**
 * "Assigned to" filter: any institute staff member (multi-select) and/or "Unassigned". Staff and
 * Unassigned combine as OR on the backend. Only EXPLICIT assignments count — the grey "Default"
 * teachers the conversation pane shows are a per-doubt lookup, not a stored assignment.
 */
export const AssigneeFilter = () => {
    const { t } = useTranslation('studyLibraryAssigneeFilter');
    const { updateFilters } = useDoubtFilters();
    const { assignees } = useInstituteAssignees(getInstituteId());
    const [picked, setPicked] = useState<string[]>([]);

    useEffect(() => {
        updateFilters({
            assignee_user_ids: picked.filter((v) => v !== UNASSIGNED_VALUE),
            unassigned_only: picked.includes(UNASSIGNED_VALUE),
        });
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [picked]);

    return (
        <MultiSelectFilter
            label={t('label')}
            options={[
                { label: t('unassigned'), value: UNASSIGNED_VALUE },
                ...assignees.map((a) => ({ label: a.name, sublabel: a.subtitle, value: a.id })),
            ]}
            selected={picked}
            onChange={setPicked}
        />
    );
};
