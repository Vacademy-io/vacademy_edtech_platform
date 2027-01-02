import { useState, useEffect } from 'react';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { InventoryFilters as FiltersType } from '../-types/inventory-types';
import { getTerminologyPlural } from '@/components/common/layout-container/sidebar/utils';
import { ContentTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { SearchField } from '@/components/design-system/search-field';
import { MyButton } from '@/components/design-system/button';

interface FilterOption {
    id: string;
    name: string;
}

interface FilterOptionsMap {
    courses: FilterOption[];
    levels: FilterOption[];
    sessions: FilterOption[];
}

interface InventoryFiltersProps {
    filters: FiltersType;
    onFiltersChange: (filters: FiltersType) => void;
    filterOptions: FilterOptionsMap;
}

export const InventoryFilters = ({
    filters,
    onFiltersChange,
    filterOptions,
}: InventoryFiltersProps) => {
    const [searchInput, setSearchInput] = useState(filters.search ?? '');

    // Debounce search input
    useEffect(() => {
        const timer = setTimeout(() => {
            if (searchInput !== (filters.search ?? '')) {
                onFiltersChange({
                    ...filters,
                    search: searchInput || undefined,
                });
            }
        }, 300);
        return () => clearTimeout(timer);
    }, [searchInput]);

    const hasActiveFilters =
        filters.levelId || filters.sessionId || filters.search;

    const clearAllFilters = () => {
        setSearchInput('');
        onFiltersChange({});
    };

    return (
        <div className="flex flex-wrap items-center gap-2">
            <SearchField
                placeholder="Search by name"
                aria-label="Search by name"
                value={searchInput}
                onChange={(e) => setSearchInput(e.target.value)}
                onClear={() => setSearchInput('')}
            />
            <Select
                            value={filters.levelId || '__all__'}
                            onValueChange={(value) =>
                                onFiltersChange({
                                    ...filters,
                                    levelId: value === '__all__' ? undefined : value,
                                })
                            }
                        >
                            <SelectTrigger className="w-44">
                                <SelectValue placeholder={`All ${getTerminologyPlural(ContentTerms.Level, SystemTerms.Level)}`} />
                            </SelectTrigger>
                            <SelectContent>
                                <SelectItem value="__all__">{`All ${getTerminologyPlural(ContentTerms.Level, SystemTerms.Level)}`}</SelectItem>
                                {filterOptions.levels.map((level) => (
                                    <SelectItem key={level.id} value={level.id}>
                                        {level.name}
                                    </SelectItem>
                                ))}
                            </SelectContent>
                        </Select>
            <Select
                            value={filters.sessionId || '__all__'}
                            onValueChange={(value) =>
                                onFiltersChange({
                                    ...filters,
                                    sessionId: value === '__all__' ? undefined : value,
                                })
                            }
                        >
                            <SelectTrigger className="w-44">
                                <SelectValue placeholder={`All ${getTerminologyPlural(ContentTerms.Session, SystemTerms.Session)}`} />
                            </SelectTrigger>
                            <SelectContent>
                                <SelectItem value="__all__">{`All ${getTerminologyPlural(ContentTerms.Session, SystemTerms.Session)}`}</SelectItem>
                                {filterOptions.sessions.map((session) => (
                                    <SelectItem key={session.id} value={session.id}>
                                        {session.name}
                                    </SelectItem>
                                ))}
                            </SelectContent>
                        </Select>
            {hasActiveFilters && (
                <MyButton type="button" buttonType="text" scale="small" onClick={clearAllFilters}>
                    Clear all
                </MyButton>
            )}
        </div>
    );
};
