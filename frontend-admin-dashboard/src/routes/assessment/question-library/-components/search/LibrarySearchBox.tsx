import { useTranslation } from 'react-i18next';
import { SearchField } from '@/components/design-system/search-field';

/** The one search box above the whole library. */
export const LibrarySearchBox = ({
    value,
    onChange,
    onSubmit,
}: {
    value: string;
    onChange: (value: string) => void;
    onSubmit: () => void;
}) => {
    const { t } = useTranslation('assessmentQuestionLibrary');
    return (
        <form
            role="search"
            className="flex flex-col gap-1"
            onSubmit={(event) => {
                event.preventDefault();
                onSubmit();
            }}
        >
            <SearchField
                fill
                value={value}
                maxLength={200}
                onChange={(event) => onChange(event.target.value)}
                onKeyDown={(event) => event.key === 'Escape' && onChange('')}
                placeholder={t('search.placeholder')}
                aria-label={t('search.label')}
                onClear={() => onChange('')}
                clearLabel={t('search.clear')}
            />
            {!value && <p className="text-caption text-neutral-500">{t('search.hint')}</p>}
        </form>
    );
};
