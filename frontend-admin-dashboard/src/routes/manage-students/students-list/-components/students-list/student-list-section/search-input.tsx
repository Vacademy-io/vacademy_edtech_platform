import { SearchField } from '@/components/design-system/search-field';

interface SearchInputProps {
    searchInput: string;
    onSearchChange: (event: React.ChangeEvent<HTMLInputElement>) => void;
    placeholder: string;
}

export const SearchInput = ({ searchInput, onSearchChange, placeholder }: SearchInputProps) => {
    return <SearchField value={searchInput} onChange={onSearchChange} placeholder={placeholder} />;
};
