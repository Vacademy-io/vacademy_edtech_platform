import { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { MultiSelectFilter } from '@/components/shared/leads/multi-select-filter';
import { useDoubtFilters } from '../../-stores/filter-store';
import { useDoubtQueryTypes } from '../../-services/use-doubt-query-types';

/**
 * Filters the unified inbox by configurable query type (Doubt, Technical Issue, Payment Issue, ...).
 * Options come from the institute's DOUBT_MANAGEMENT_SETTING.query_types. None picked means all.
 */
export const TypeFilter = () => {
    const { t } = useTranslation('studyLibraryTypeFilter');
    const { updateFilters } = useDoubtFilters();
    const { enabledTypes } = useDoubtQueryTypes();
    const [picked, setPicked] = useState<string[]>([]);

    useEffect(() => {
        updateFilters({ types: picked });
    }, [picked]);

    return (
        <MultiSelectFilter
            label={t('typeLabel')}
            options={enabledTypes.map((opt) => ({ label: opt.label, value: opt.key }))}
            selected={picked}
            onChange={setPicked}
        />
    );
};
