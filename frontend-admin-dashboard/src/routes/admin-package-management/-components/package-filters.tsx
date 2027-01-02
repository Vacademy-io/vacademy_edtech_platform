import { MyButton } from '@/components/design-system/button';
import { ArrowDown, ArrowUp } from '@phosphor-icons/react';
import { StudentSearchBox } from '@/components/common/student-search-box';
import { FilterChips } from '@/components/design-system/chips';
import { useMemo, useState, useEffect } from 'react';
import type { TFunction } from 'i18next';
import { useTranslation } from 'react-i18next';
import { BatchesSummaryResponse } from '../-types/package-types';
import { ColumnFilter, FilterOption } from '../-hooks/usePackageFilters';
import { getTerminology, getTerminologyPlural } from '@/components/common/layout-container/sidebar/utils';
import { ContentTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { FilterTrigger } from '@/components/design-system/filter-trigger';
import { DropdownMenu, DropdownMenuContent, DropdownMenuItem, DropdownMenuTrigger } from '@/components/ui/dropdown-menu';

interface PackageFiltersProps {
    summaryData: BatchesSummaryResponse | undefined;
    searchInput: string;
    searchFilter: string;
    columnFilters: ColumnFilter[];
    clearFilters: boolean;
    appliedFilters: {
        sortBy?: string;
        sortDirection?: string;
    };
    totalElements: number;
    getActiveFiltersState: () => boolean;
    onSearchChange: (event: React.ChangeEvent<HTMLInputElement>) => void;
    onSearchEnter: () => void;
    onClearSearch: () => void;
    onFilterChange: (filterId: string, values: FilterOption[]) => void;
    onFilterClick: () => void;
    onClearFilters: () => void;
    onSort: (sortBy: string, sortDirection: 'ASC' | 'DESC') => void;
}

const STATUSES = ['ACTIVE', 'HIDDEN', 'INACTIVE'];

const getSortOptions = (t: TFunction) => {
    const name = (term: ContentTerms, system: SystemTerms) =>
        t('filters.name', { term: getTerminology(term, system) });
    return [
        { id: 'package_name', label: name(ContentTerms.Package, SystemTerms.Package) },
        { id: 'level_name', label: name(ContentTerms.Level, SystemTerms.Level) },
        { id: 'session_name', label: name(ContentTerms.Session, SystemTerms.Session) },
        { id: 'created_at', label: t('filters.created') },
    ];
};

export const PackageFilters = ({
    summaryData,
    searchInput,
    searchFilter,
    columnFilters,
    clearFilters,
    appliedFilters,
    totalElements,
    getActiveFiltersState,
    onSearchChange,
    onSearchEnter,
    onClearSearch,
    onFilterChange,
    onFilterClick,
    onClearFilters,
    onSort,
}: PackageFiltersProps) => {
    const { t } = useTranslation('adminPackageManagement');
    const { t: tStatus } = useTranslation('crmPages');
    const [localFilters, setLocalFilters] = useState<Record<string, FilterOption[]>>({});

    useEffect(() => {
        if (clearFilters) {
            setLocalFilters({});
        }
    }, [clearFilters]);

    useEffect(() => {
        const newLocalFilters: Record<string, FilterOption[]> = {};
        columnFilters.forEach((filter) => {
            newLocalFilters[filter.id] = filter.value;
        });
        setLocalFilters(newLocalFilters);
    }, [columnFilters]);

    const isFilterActive = useMemo(() => {
        return getActiveFiltersState();
    }, [columnFilters, searchFilter, getActiveFiltersState]);

    const handleFilterSelect = (filterId: string, option: FilterOption) => {
        const currentValues = localFilters[filterId] || [];
        const exists = currentValues.some((v) => v.id === option.id);

        let newValues: FilterOption[];
        if (exists) {
            newValues = currentValues.filter((v) => v.id !== option.id);
        } else {
            newValues = [...currentValues, option];
        }

        setLocalFilters((prev) => ({
            ...prev,
            [filterId]: newValues,
        }));
        onFilterChange(filterId, newValues);
    };

    const handleClearFilter = (filterId: string) => {
        setLocalFilters((prev) => ({
            ...prev,
            [filterId]: [],
        }));
        onFilterChange(filterId, []);
    };

    const sessionOptions = useMemo(() => {
        return summaryData?.sessions.map((s) => ({ id: s.id, label: s.name })) || [];
    }, [summaryData]);

    const levelOptions = useMemo(() => {
        return summaryData?.levels.map((l) => ({ id: l.id, label: l.name })) || [];
    }, [summaryData]);

    const packageOptions = useMemo(() => {
        return summaryData?.packages.map((p) => ({ id: p.id, label: p.name })) || [];
    }, [summaryData]);

    return (
        <div className="flex flex-wrap items-center gap-2">
            <div className="w-full sm:w-72">
                <StudentSearchBox
                    searchInput={searchInput}
                    searchFilter={searchFilter}
                    onSearchChange={onSearchChange}
                    onSearchEnter={onSearchEnter}
                    onClearSearch={onClearSearch}
                    placeholder={t('filters.search', {
                        packages: getTerminologyPlural(
                            ContentTerms.Package,
                            SystemTerms.Package
                        ).toLowerCase(),
                    })}
                />
            </div>
            <FilterChips
                label={getTerminology(ContentTerms.Session, SystemTerms.Session)}
                filterList={sessionOptions}
                selectedFilters={localFilters['session'] || []}
                clearFilters={clearFilters}
                handleSelect={(option) => handleFilterSelect('session', option)}
                handleClearFilters={() => handleClearFilter('session')}
            />
            <FilterChips
                label={getTerminology(ContentTerms.Level, SystemTerms.Level)}
                filterList={levelOptions}
                selectedFilters={localFilters['level'] || []}
                clearFilters={clearFilters}
                handleSelect={(option) => handleFilterSelect('level', option)}
                handleClearFilters={() => handleClearFilter('level')}
            />
            <FilterChips
                label={getTerminology(ContentTerms.Package, SystemTerms.Package)}
                filterList={packageOptions}
                selectedFilters={localFilters['package'] || []}
                clearFilters={clearFilters}
                handleSelect={(option) => handleFilterSelect('package', option)}
                handleClearFilters={() => handleClearFilter('package')}
            />
            <FilterChips
                label={t('table.status')}
                filterList={STATUSES.map((id) => ({ id, label: tStatus(`packages.${id}`) }))}
                selectedFilters={localFilters['status'] || []}
                clearFilters={clearFilters}
                handleSelect={(option) => handleFilterSelect('status', option)}
                handleClearFilters={() => handleClearFilter('status')}
            />
            {(columnFilters.length > 0 || isFilterActive) && (
                <>
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="small"
                        onClick={onFilterClick}
                    >
                        {t('filters.apply')}
                    </MyButton>
                    <MyButton type="button" buttonType="text" scale="small" onClick={onClearFilters}>
                        {t('empty.clear')}
                    </MyButton>
                </>
            )}
            <div className="ms-auto flex items-center gap-3">
                <span className="text-body text-neutral-600">
                    {t('filters.count', {
                        count: totalElements,
                        batches: getTerminologyPlural(
                            ContentTerms.Batch,
                            SystemTerms.Batch
                        ).toLowerCase(),
                    })}
                </span>
                <SortDropdown
                    currentSort={appliedFilters.sortBy || 'created_at'}
                    currentDirection={appliedFilters.sortDirection || 'DESC'}
                    onSort={onSort}
                />
            </div>
        </div>
    );
};

/** Pick what to sort by; picking the same thing again turns the order round. */
const SortDropdown = ({
    currentSort,
    currentDirection,
    onSort,
}: {
    currentSort: string;
    currentDirection: string;
    onSort: (sortBy: string, sortDirection: 'ASC' | 'DESC') => void;
}) => {
    const { t } = useTranslation('adminPackageManagement');
    const sortOptions = getSortOptions(t);
    const currentLabel =
        sortOptions.find((o) => o.id === currentSort)?.label || t('filters.created');
    const Arrow = currentDirection === 'ASC' ? ArrowUp : ArrowDown;

    return (
        <DropdownMenu>
            <DropdownMenuTrigger asChild>
                <FilterTrigger label={t('filters.sort', { by: currentLabel })} />
            </DropdownMenuTrigger>
            <DropdownMenuContent align="end" className="w-52">
                {sortOptions.map((option) => (
                    <DropdownMenuItem
                        key={option.id}
                        className="justify-between"
                        onClick={() =>
                            onSort(
                                option.id,
                                currentSort === option.id && currentDirection === 'DESC'
                                    ? 'ASC'
                                    : 'DESC'
                            )
                        }
                    >
                        {option.label}
                        {currentSort === option.id && (
                            <Arrow
                                size={16}
                                className="text-neutral-500"
                                aria-label={
                                    currentDirection === 'ASC'
                                        ? t('filters.smallest')
                                        : t('filters.largest')
                                }
                            />
                        )}
                    </DropdownMenuItem>
                ))}
            </DropdownMenuContent>
        </DropdownMenu>
    );
};
