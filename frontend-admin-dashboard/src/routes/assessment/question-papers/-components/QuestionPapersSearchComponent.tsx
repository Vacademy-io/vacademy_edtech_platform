import { useTranslation } from 'react-i18next';
import { SearchField } from '@/components/design-system/search-field';

interface QuestionPapersSearchComponentProps {
    onSearch: (searchValue: string) => void;
    searchText: string;
    setSearchText: (text: string) => void;
    clearSearch: () => void;
}

export const QuestionPapersSearchComponent = ({
    onSearch,
    searchText,
    setSearchText,
    clearSearch,
}: QuestionPapersSearchComponentProps) => {
    const { t } = useTranslation('assessmentQuestionPapersSearchComponent');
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
            placeholder={t('searchQuestionPaperPlaceholder')}
            onClear={clearSearch}
        />
    );
};
