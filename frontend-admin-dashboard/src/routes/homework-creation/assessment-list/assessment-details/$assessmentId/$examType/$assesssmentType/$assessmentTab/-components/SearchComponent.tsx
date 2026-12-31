import { useTranslation } from 'react-i18next';
import { SearchField } from '@/components/design-system/search-field';

interface AssessmentDetailsSearchComponentProps {
    onSearch: (searchValue: string) => void;
    searchText: string;
    setSearchText: (text: string) => void;
    clearSearch: () => void;
    placeholderText?: string;
}

export const AssessmentDetailsSearchComponent = ({
    onSearch,
    searchText,
    setSearchText,
    clearSearch,
    placeholderText,
}: AssessmentDetailsSearchComponentProps) => {
    const { t } = useTranslation('homeworkCreationAssessmentDetailsSearchComponent');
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
            placeholder={placeholderText ? placeholderText : t('searchByNamePlaceholder')}
            onClear={clearSearch}
        />
    );
};
