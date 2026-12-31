import { useTranslation } from 'react-i18next';
import { SearchField } from '@/components/design-system/search-field';

interface ScheduleTestSearchComponent {
    onSearch: (searchValue: string) => void;
    searchText: string;
    setSearchText: (text: string) => void;
    clearSearch: () => void;
}

export const ScheduleTestSearchComponent = ({
    onSearch,
    searchText,
    setSearchText,
    clearSearch,
}: ScheduleTestSearchComponent) => {
    const { t } = useTranslation('homeworkCreationScheduleTestSearchComponent');
    const handleSearch = (e: React.KeyboardEvent<HTMLInputElement>) => {
        if (e.key === 'Enter') {
            onSearch(searchText);
        }
    };

    return (
        <SearchField
            value={searchText}
            onChange={(e) => setSearchText(e.target.value)}
            onKeyDown={handleSearch}
            placeholder={t('searchPlaceholder')}
            onClear={clearSearch}
        />
    );
};
