import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { CaretDown, CaretUp } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import {
    SEARCH_TAG_GROUPS,
    type LibrarySearchResult,
    type SearchTagGroup,
    type SearchTags,
} from '../../-services/content-library-services';
import { isPicked } from './search-tags';

const SHOWN_AT_FIRST = 6;

export const useTagName = () => {
    const { t } = useTranslation('assessmentQuestionLibrary');
    return (group: SearchTagGroup | 'KIND', value: string) => {
        if (group === 'CLASS') return t('search.classValue', { number: value });
        if (group === 'KIND') return t(`search.kinds.${value}`);
        if (group === 'AUDIENCE') return t(`search.audience.${value}`);
        return value;
    };
};

/** Every tag the results have, with how many items it leaves. A group with one value says nothing. */
export const LibrarySearchTags = ({
    result,
    tags,
    onToggle,
}: {
    result: LibrarySearchResult;
    tags: SearchTags;
    onToggle: (group: SearchTagGroup, value: string) => void;
}) => {
    const { t } = useTranslation('assessmentQuestionLibrary');
    const nameOf = useTagName();
    const [open, setOpen] = useState(false);
    const [long, setLong] = useState<Set<string>>(new Set());

    const groups = SEARCH_TAG_GROUPS.map((group) => {
        const items = result.tags[group] ?? [];
        const picked = items.filter((item) => isPicked(group, item.value, tags, result.detected));
        // Classes keep their order, so a picked one is never hidden behind "Show more".
        const first = long.has(group) ? items : items.slice(0, SHOWN_AT_FIRST);
        const visible = items.filter((item) => first.includes(item) || picked.includes(item));
        return { group, items, picked, visible };
    }).filter(({ items, picked }) => items.length > 1 || picked.length > 0);
    if (groups.length === 0) return null;

    return (
        <aside className="flex h-fit flex-col gap-4 rounded-lg border border-neutral-200 bg-white p-4 lg:w-64 lg:shrink-0">
            <button
                type="button"
                className="flex items-center justify-between text-body font-semibold text-neutral-700 lg:hidden"
                aria-expanded={open}
                onClick={() => setOpen((value) => !value)}
            >
                {t('search.narrow')}
                {open ? <CaretUp size={16} /> : <CaretDown size={16} />}
            </button>
            <h3 className="hidden text-body font-semibold text-neutral-700 lg:block">
                {t('search.narrow')}
            </h3>
            <div className={cn('flex-col gap-4 lg:flex', open ? 'flex' : 'hidden')}>
                {groups.map(({ group, items, visible }) => (
                    <section key={group} className="flex flex-col gap-2">
                        <h4 className="text-caption font-semibold text-neutral-500">
                            {t(`search.groups.${group}`)}
                        </h4>
                        <div className="flex flex-wrap gap-2">
                            {visible.map((item) => {
                                const picked = isPicked(group, item.value, tags, result.detected);
                                return (
                                    <button
                                        key={item.value}
                                        type="button"
                                        aria-pressed={picked}
                                        onClick={() => onToggle(group, item.value)}
                                        className={cn(
                                            'max-w-full break-words rounded-full border px-3 py-1 text-left',
                                            picked
                                                ? 'border-primary-400 bg-primary-50 text-primary-500'
                                                : 'border-neutral-200 text-neutral-600 hover:border-primary-400'
                                        )}
                                    >
                                        <span className="block text-caption">
                                            {nameOf(group, item.value)}{' '}
                                            <span className="text-neutral-500">
                                                {item.count.toLocaleString()}
                                            </span>
                                        </span>
                                    </button>
                                );
                            })}
                        </div>
                        {items.length > SHOWN_AT_FIRST && (
                            <button
                                type="button"
                                className="w-fit text-caption text-primary-500 hover:underline"
                                onClick={() =>
                                    setLong((prev) => {
                                        const next = new Set(prev);
                                        if (!next.delete(group)) next.add(group);
                                        return next;
                                    })
                                }
                            >
                                {long.has(group) ? t('search.less') : t('search.more')}
                            </button>
                        )}
                    </section>
                ))}
            </div>
        </aside>
    );
};
