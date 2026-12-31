import { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { MultiSelectFilter } from '@/components/shared/leads/multi-select-filter';
import { useDoubtFilters } from '../../-stores/filter-store';
import { useDoubtStatuses } from '../../-services/use-doubt-statuses';

/**
 * Status filter over the institute's configurable workflow statuses (Pending / In progress /
 * … / Resolved). Several can be picked; none means all. The coarse `status` filter stays pinned to
 * ACTIVE+RESOLVED so soft-deleted rows never surface, and the chosen keys go out as
 * `workflow_statuses` (legacy rows match through their coarse status on the backend).
 */
export const StatusFilter = () => {
    const { t } = useTranslation('studyLibraryStatusFilter');
    const { updateFilters } = useDoubtFilters();
    const { enabledStatuses } = useDoubtStatuses();
    const [picked, setPicked] = useState<string[]>([]);

    useEffect(() => {
        // Narrow the coarse status from the picked kinds too: exact on the new backend, and the
        // old "Resolved / Unresolved" behaviour on a backend that predates workflow statuses.
        const coarse = new Set<string>();
        picked.forEach((key) =>
            coarse.add(
                enabledStatuses.find((s) => s.key === key)?.kind === 'RESOLVED'
                    ? 'RESOLVED'
                    : 'ACTIVE'
            )
        );
        updateFilters({
            status: coarse.size > 0 ? [...coarse] : ['ACTIVE', 'RESOLVED'],
            workflow_statuses: picked,
        });
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [picked, enabledStatuses]);

    return (
        <MultiSelectFilter
            label={t('label.status')}
            options={enabledStatuses.map((s) => ({ label: s.label, value: s.key }))}
            selected={picked}
            onChange={setPicked}
        />
    );
};
