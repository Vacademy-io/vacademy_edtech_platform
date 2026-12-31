import { FilterLevelDropdown } from '../-components/FilterDropdown';
import { useFilterStore } from '../-store/useFilterOptions';
import { useSelectedFilterStore } from '../-store/useSlectedFilterOption';
import { SearchInput } from '@/routes/manage-students/students-list/-components/students-list/student-list-section/search-input';
import { useState } from 'react';
import { debounce } from 'lodash';
import { useCallback } from 'react';
import { useTranslation } from 'react-i18next';
import { PageHeader } from '@/components/design-system/page-header';

export const CommunityPageHeader = () => {
    const { t } = useTranslation('communityPageHeader');
    const { t: tPage } = useTranslation('communityIndex');
    const { options } = useFilterStore();
    const { setName } = useSelectedFilterStore();
    const [search, setSearch] = useState<string>('');
    const debouncedSetName = useCallback(
        debounce((value: string) => {
            setName(value);
        }, 1000), // 300ms delay
        []
    );
    const onSearchChange = (e: React.ChangeEvent<HTMLInputElement>) => {
        debouncedSetName(e.target.value);
        setSearch(e.target.value);
    };
    return (
        <div className="flex flex-col gap-4">
            <PageHeader title={tPage('community')} description={t('description')} />
            <div className="flex flex-wrap items-center gap-2">
                <SearchInput
                    searchInput={search}
                    onSearchChange={onSearchChange}
                    placeholder={t('searchPlaceholder')}
                />
                <FilterLevelDropdown
                    placeholder={t('selectLevelPlaceholder')}
                    FilterList={options.levels}
                />
            </div>
        </div>
    );
};
