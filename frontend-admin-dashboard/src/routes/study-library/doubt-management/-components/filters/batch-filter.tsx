import { useEffect, useState } from 'react';
import { MultiSelectFilter } from '@/components/shared/leads/multi-select-filter';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { useDoubtFilters } from '../../-stores/filter-store';
import { getTerminology } from '@/components/common/layout-container/sidebar/utils';
import { ContentTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';

export const BatchFilter = () => {
    const { instituteDetails } = useInstituteDetailsStore();
    const { updateFilters } = useDoubtFilters();
    const [picked, setPicked] = useState<string[]>([]);

    useEffect(() => {
        // None picked → no batch filter. The inbox is already scoped by institute_id, so an
        // empty batch list returns every doubt in the institute — including general (batchless)
        // queries that wouldn't match an enumerated batch list.
        updateFilters({ batch_ids: picked });
    }, [picked]);

    return (
        <MultiSelectFilter
            label={getTerminology(ContentTerms.Batch, SystemTerms.Batch)}
            options={(instituteDetails?.batches_for_sessions ?? []).map((batch) => ({
                label: `${batch.level.level_name} ${batch.package_dto.package_name}, ${batch.session.session_name}`,
                value: batch.id,
            }))}
            selected={picked}
            onChange={setPicked}
        />
    );
};
