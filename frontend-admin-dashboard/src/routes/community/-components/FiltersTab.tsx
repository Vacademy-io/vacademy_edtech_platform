import {
    FilterStreamDropdown,
    FilterSubjectDropdown,
    FilterDifficultiesDropdown,
    FilterTypesDropdown,
} from './FilterDropdown';
import { Chip } from './Chips';
import { useState } from 'react';
import { useSelectedFilterStore } from '../-store/useSlectedFilterOption';
import { useFilterStore } from '../-store/useFilterOptions';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';

/** How many tags show before "See more". */
const TAGS_AT_FIRST = 12;

export function FiltersTab() {
    const { t } = useTranslation('communityFiltersTab');
    const { options } = useFilterStore();
    const [expanded, setExpanded] = useState(false);
    const { selected } = useSelectedFilterStore();

    const tags = (options?.tags ?? []).filter((tag) => tag.tagName?.trim());

    return (
        <div className="flex flex-col gap-3 border-b border-neutral-200 pb-5">
            <div className="flex flex-wrap items-center gap-2">
                {selected.level && (
                    <FilterStreamDropdown
                        placeholder={t('selectStream')}
                        FilterList={options.streams[selected.level?.levelId] || []}
                    />
                )}
                {selected.stream && (
                    <FilterSubjectDropdown
                        FilterList={options.subjects[selected.stream.streamId] || []}
                        placeholder={t('selectSubject')}
                    />
                )}
                <FilterDifficultiesDropdown
                    FilterList={options.difficulties || []}
                    placeholder={t('selectDifficulty')}
                />
                <FilterTypesDropdown
                    FilterList={options.types || []}
                    placeholder={t('selectType')}
                />
            </div>
            {tags.length > 0 && (
                <div className="flex flex-wrap items-center gap-2">
                    {(expanded ? tags : tags.slice(0, TAGS_AT_FIRST)).map((tag) => (
                        <Chip key={tag.tagId} tag={tag} />
                    ))}
                    {tags.length > TAGS_AT_FIRST && (
                        <MyButton
                            type="button"
                            buttonType="text"
                            scale="small"
                            onClick={() => setExpanded(!expanded)}
                        >
                            {t(expanded ? 'seeLess' : 'seeMore')}
                        </MyButton>
                    )}
                </div>
            )}
        </div>
    );
}
