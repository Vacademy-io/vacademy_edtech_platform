import { KeyReturn } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { SearchField } from '@/components/design-system/search-field';
import { StudentSearchBoxProps } from '@/routes/manage-students/students-list/-types/students-list-types';

/** Searches on Enter: the arrow at the end shows while the typed text is not yet applied. */
export const StudentSearchBox = ({
    searchInput,
    searchFilter,
    onSearchChange,
    onSearchEnter,
    onClearSearch,
    placeholder,
}: StudentSearchBoxProps) => {
    const { t } = useTranslation('designSystem');
    const pending = searchInput !== searchFilter;

    return (
        <SearchField
            fill
            value={searchInput}
            onChange={onSearchChange}
            onKeyDown={(e) => {
                if (e.key === 'Enter') {
                    e.preventDefault();
                    onSearchEnter();
                }
            }}
            placeholder={placeholder || t('search.people')}
            onClear={pending ? undefined : onClearSearch}
            trailing={
                pending ? (
                    <button
                        type="button"
                        onClick={onSearchEnter}
                        aria-label={t('search.apply')}
                        className="flex size-6 items-center justify-center rounded-sm text-neutral-600 transition-colors hover:bg-neutral-100 hover:text-neutral-800 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                    >
                        <KeyReturn aria-hidden className="size-4" />
                    </button>
                ) : undefined
            }
        />
    );
};
