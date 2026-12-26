import { useTranslation } from 'react-i18next';
import { MagnifyingGlass, X } from '@phosphor-icons/react';
import { Input } from '@/components/ui/input';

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
            <div className="relative">
                <MagnifyingGlass
                    size={20}
                    className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-neutral-500"
                />
                <Input
                    value={value}
                    maxLength={200}
                    onChange={(event) => onChange(event.target.value)}
                    onKeyDown={(event) => event.key === 'Escape' && onChange('')}
                    placeholder={t('search.placeholder')}
                    aria-label={t('search.label')}
                    className="h-12 rounded-lg border-neutral-300 bg-white px-10 text-subtitle focus-visible:border-primary-400"
                />
                {value && (
                    <button
                        type="button"
                        onClick={() => onChange('')}
                        aria-label={t('search.clear')}
                        className="absolute right-3 top-1/2 -translate-y-1/2 rounded-full p-1 text-neutral-500 hover:bg-neutral-100"
                    >
                        <X size={16} />
                    </button>
                )}
            </div>
            {!value && <p className="text-caption text-neutral-500">{t('search.hint')}</p>}
        </form>
    );
};
