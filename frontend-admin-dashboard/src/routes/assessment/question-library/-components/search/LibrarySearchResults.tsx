import { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { BookOpen, WarningCircle, X } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyPagination } from '@/components/design-system/pagination';
import { Skeleton } from '@/components/ui/skeleton';
import { cn } from '@/lib/utils';
import { libraryErrorMessage, useLibraryTree } from '../../-services/question-library-services';
import {
    fetchLibraryPack,
    MATERIAL_COUNTS_KEY,
    MATERIALS_KEY,
    PACK_KEY,
    reviewMaterials,
    SEARCH_KEY,
    useLibrarySearch,
    type LibraryMaterial,
    type SearchKind,
    type SearchTags,
    type SearchTopic,
} from '../../-services/content-library-services';
import { LibraryQuestionCard } from '../LibraryQuestionCard';
import { AddToChapterDialog } from '../materials/AddToChapterDialog';
import { MaterialCard } from '../materials/MaterialCard';
import { MaterialPreviewDialog } from '../materials/MaterialPreviewDialog';
import { LibrarySearchTags, useTagName } from './LibrarySearchTags';
import {
    isPicked,
    tagsOfTopic,
    withoutPhrase,
    withoutTag,
    withTag,
    type TagGroup,
} from './search-tags';

const PAGE_SIZE = 24;
const KINDS: SearchKind[] = ['VIDEO', 'INTERACTIVE', 'PDF', 'QUESTION'];

/** Everything that matches the search on one page: chapters, then each kind, with tags beside it. */
export const LibrarySearchResults = ({
    instituteId,
    query,
    onQueryChange,
}: {
    instituteId: string;
    query: string;
    /** A tag that came from the typed words is taken off by changing the words. */
    onQueryChange: (query: string) => void;
}) => {
    const { t } = useTranslation('assessmentQuestionLibrary');
    const nameOf = useTagName();
    const queryClient = useQueryClient();
    const canManage = !!useLibraryTree(instituteId).data?.can_manage;
    const [tags, setTags] = useState<SearchTags>({});
    const [page, setPage] = useState(0);
    const [checked, setChecked] = useState<Set<string>>(new Set());
    const [adding, setAdding] = useState<string[] | null>(null);
    const [preview, setPreview] = useState<LibraryMaterial | null>(null);
    const [busy, setBusy] = useState(false);

    const search = useLibrarySearch(instituteId, query, tags, page, PAGE_SIZE);
    const result = search.data;
    useEffect(() => {
        setPage(0);
        // A chapter belongs to what was searched before; class, board and language still hold.
        setTags((prev) => (prev.TOPIC?.length ? { ...prev, TOPIC: [] } : prev));
    }, [query]);

    const change = (next: SearchTags) => {
        setTags(next);
        setPage(0);
    };
    const detected = result?.detected ?? [];
    const toggle = (group: TagGroup, value: string) => {
        const typed = detected.find((tag) => tag.group === group && tag.value === value);
        if (typed) {
            onQueryChange(withoutPhrase(query, typed.phrase));
            change(withoutTag(tags, group, value));
        } else if (isPicked(group, value, tags)) change(withoutTag(tags, group, value));
        else change(withTag(tags, group, value));
    };
    /** One kind at a time; null is all of them. */
    const showKind = (kind: SearchKind | null) => {
        const typed = detected.find((tag) => tag.group === 'KIND');
        if (typed) onQueryChange(withoutPhrase(query, typed.phrase));
        change({ ...tags, KIND: kind ? [kind] : [] });
    };

    const kind = KINDS.find((value) => isPicked('KIND', value, tags, detected)) ?? null;
    const picked = (Object.keys(tags) as TagGroup[])
        .flatMap((group) => (tags[group] ?? []).map((value) => ({ group, value })))
        .concat(detected.map(({ group, value }) => ({ group, value })))
        .filter(
            (tag, i, all) =>
                tag.group !== 'KIND' &&
                all.findIndex((x) => x.group === tag.group && x.value === tag.value) === i
        );
    const kindCount = (value: SearchKind) =>
        result?.tags.KIND?.find((tag) => tag.value === value)?.count ?? 0;
    const total = KINDS.reduce((sum, value) => sum + (result?.totals[value] ?? 0), 0);

    const check = (id: string) =>
        setChecked((prev) => {
            const next = new Set(prev);
            if (!next.delete(id)) next.add(id);
            return next;
        });

    const addTopic = async (topic: SearchTopic) => {
        setBusy(true);
        try {
            const pack = await fetchLibraryPack(instituteId, topic.id, []);
            const ids = pack.chapters.flatMap((chapter) => chapter.materials.map((m) => m.id));
            if (ids.length) setAdding(ids);
            else toast.info(t('search.topicEmpty'));
        } catch (error) {
            toast.error(libraryErrorMessage(error, t('materials.loadFailed')));
        } finally {
            setBusy(false);
        }
    };

    const remove = async () => {
        if (!window.confirm(t('materials.review.confirmRemove', { count: checked.size }))) return;
        setBusy(true);
        try {
            await reviewMaterials(instituteId, 'remove', Array.from(checked));
            setChecked(new Set());
            await Promise.all(
                [SEARCH_KEY, MATERIALS_KEY, MATERIAL_COUNTS_KEY, PACK_KEY].map((key) =>
                    queryClient.invalidateQueries({ queryKey: [key] })
                )
            );
        } catch (error) {
            toast.error(libraryErrorMessage(error, t('materials.review.failed')));
        } finally {
            setBusy(false);
        }
    };

    if (search.isError && !result) {
        return (
            <div className="flex items-center gap-2 rounded-lg border border-danger-200 bg-danger-50 p-4 text-body text-neutral-700">
                <WarningCircle size={18} className="text-danger-600" />
                <span className="flex-1">{t('search.failed')}</span>
                <MyButton
                    buttonType="secondary"
                    scale="small"
                    onClick={() => void search.refetch()}
                >
                    {t('common.retry')}
                </MyButton>
            </div>
        );
    }
    if (!result) {
        return (
            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-3">
                {Array.from({ length: 9 }, (_, i) => (
                    <Skeleton key={i} className="h-24 w-full" />
                ))}
            </div>
        );
    }

    return (
        <div
            className={cn('flex flex-col gap-4', search.isPlaceholderData && 'opacity-60')}
            aria-busy={search.isFetching}
        >
            <div className="flex flex-wrap items-center gap-2" role="group">
                {[null, ...KINDS].map((value) => (
                    <button
                        key={value ?? 'ALL'}
                        type="button"
                        aria-pressed={kind === value}
                        onClick={() => showKind(value)}
                        className={cn(
                            'rounded-full border px-4 py-1 text-body',
                            kind === value
                                ? 'border-primary-300 bg-primary-50 text-primary-700'
                                : 'border-neutral-200 bg-white text-neutral-600 hover:border-primary-400'
                        )}
                    >
                        {value ? nameOf('KIND', value) : t('search.all')}{' '}
                        {value && kindCount(value).toLocaleString()}
                    </button>
                ))}
            </div>

            {picked.length > 0 && (
                <div
                    className="flex flex-wrap items-center gap-2"
                    role="group"
                    aria-label={t('search.picked')}
                >
                    {picked.map(({ group, value }) => (
                        <button
                            key={`${group}-${value}`}
                            type="button"
                            onClick={() => toggle(group, value)}
                            aria-label={t('search.removeTag', { name: nameOf(group, value) })}
                            className="flex items-center gap-1 rounded-full bg-neutral-100 px-2 py-0.5 text-caption font-medium text-neutral-700 hover:bg-neutral-200"
                        >
                            {nameOf(group, value)} <X size={12} />
                        </button>
                    ))}
                    {Object.values(tags).some((values) => values?.length) && (
                        <button
                            type="button"
                            className="text-caption text-neutral-500 hover:underline"
                            onClick={() => change({})}
                        >
                            {t('search.clearTags')}
                        </button>
                    )}
                </div>
            )}

            <div aria-live="polite" className="text-body text-neutral-600 empty:hidden">
                {result.corrected && total > 0 && (
                    <p>{t('search.corrected', { text: result.corrected })}</p>
                )}
                {result.closest && total > 0 && <p>{t('search.closest')}</p>}
                {result.capped && <p>{t('search.capped')}</p>}
            </div>

            <div className="flex flex-col gap-4 lg:flex-row">
                <LibrarySearchTags result={result} tags={tags} onToggle={toggle} />
                <div className="flex min-w-0 flex-1 flex-col gap-6">
                    {checked.size > 0 && (
                        <div className="sticky top-2 z-10 flex flex-wrap items-center gap-2 rounded-lg border border-primary-200 bg-primary-50 p-3">
                            <span className="flex-1 text-body text-neutral-700">
                                {t('materials.list.selected', { count: checked.size })}
                            </span>
                            <MyButton
                                buttonType="text"
                                scale="medium"
                                onClick={() => setChecked(new Set())}
                            >
                                {t('materials.list.clear')}
                            </MyButton>
                            {canManage && (
                                <MyButton
                                    buttonType="secondary"
                                    scale="medium"
                                    disable={busy}
                                    onClick={() => void remove()}
                                >
                                    {t('materials.review.remove')}
                                </MyButton>
                            )}
                            <MyButton scale="medium" onClick={() => setAdding(Array.from(checked))}>
                                {t('materials.list.add')}
                            </MyButton>
                        </div>
                    )}

                    {total === 0 && (
                        <div className="rounded-lg border border-neutral-200 bg-white p-6 text-center text-body text-neutral-600">
                            <p>{t('search.empty', { text: query })}</p>
                            <p className="text-neutral-500">{t('search.emptyHelp')}</p>
                        </div>
                    )}

                    {!kind && result.topics.length > 0 && (
                        <section className="flex flex-col gap-2">
                            <h3 className="text-body font-semibold text-neutral-900">
                                {t('search.topics')}
                            </h3>
                            <div className="grid grid-cols-1 gap-3 xl:grid-cols-3">
                                {result.topics.map((topic) => (
                                    <article
                                        key={topic.id}
                                        className="flex flex-col gap-2 rounded-lg border border-primary-200 bg-primary-50/50 p-3"
                                    >
                                        <div className="flex items-start gap-2">
                                            <BookOpen
                                                size={20}
                                                className="shrink-0 text-primary-500"
                                            />
                                            <div className="min-w-0">
                                                <p className="break-words text-body font-semibold text-neutral-700">
                                                    {topic.name}
                                                </p>
                                                <p className="text-caption text-neutral-600">
                                                    {topic.path
                                                        .split(' › ')
                                                        .slice(0, -1)
                                                        .join(' › ')}
                                                </p>
                                                <p className="text-caption text-neutral-500">
                                                    {KINDS.filter((value) => topic.counts[value])
                                                        .map(
                                                            (value) =>
                                                                `${nameOf('KIND', value)} ${topic.counts[value]}`
                                                        )
                                                        .join(' · ')}
                                                </p>
                                            </div>
                                        </div>
                                        <div className="mt-auto flex flex-wrap gap-4 text-caption">
                                            <button
                                                type="button"
                                                className="text-primary-500 hover:underline"
                                                onClick={() => change(tagsOfTopic(topic))}
                                            >
                                                {t('search.onlyTopic')}
                                            </button>
                                            <button
                                                type="button"
                                                disabled={busy}
                                                title={t('search.addTopicHelp')}
                                                className="text-primary-500 hover:underline disabled:opacity-50"
                                                onClick={() => void addTopic(topic)}
                                            >
                                                {t('search.addTopic')}
                                            </button>
                                        </div>
                                    </article>
                                ))}
                            </div>
                        </section>
                    )}

                    {KINDS.map((value) => {
                        const hits = result.hits.filter((hit) => hit.kind === value);
                        if (hits.length === 0) return null;
                        const all = result.totals[value] ?? 0;
                        return (
                            <section key={value} className="flex flex-col gap-2">
                                <div className="flex items-center justify-between">
                                    <h3 className="text-body font-semibold text-neutral-900">
                                        {nameOf('KIND', value)}
                                    </h3>
                                    {!kind && all > hits.length && (
                                        <button
                                            type="button"
                                            className="text-caption text-primary-500 hover:underline"
                                            onClick={() => showKind(value)}
                                        >
                                            {t('search.seeAll', { total: all.toLocaleString() })}
                                        </button>
                                    )}
                                </div>
                                {value === 'QUESTION' ? (
                                    <>
                                        <p className="text-caption text-neutral-500">
                                            {t('search.questionsHelp')}
                                        </p>
                                        {hits.map(
                                            (hit, i) =>
                                                hit.question && (
                                                    <LibraryQuestionCard
                                                        key={hit.question.question.id}
                                                        item={hit.question}
                                                        index={
                                                            (kind ? page * PAGE_SIZE : 0) + i + 1
                                                        }
                                                        nodes={[]}
                                                        checked={false}
                                                    />
                                                )
                                        )}
                                    </>
                                ) : (
                                    <div className="grid grid-cols-1 gap-3 md:grid-cols-2 2xl:grid-cols-3">
                                        {hits.map(({ material, path }) =>
                                            material ? (
                                                <MaterialCard
                                                    key={material.id}
                                                    material={material}
                                                    place={path}
                                                    checked={checked.has(material.id)}
                                                    onToggle={() => check(material.id)}
                                                    onPreview={() => setPreview(material)}
                                                />
                                            ) : null
                                        )}
                                    </div>
                                )}
                            </section>
                        );
                    })}

                    {kind && (result.totals[kind] ?? 0) > PAGE_SIZE && (
                        <MyPagination
                            currentPage={page}
                            totalPages={Math.ceil((result.totals[kind] ?? 0) / PAGE_SIZE)}
                            onPageChange={setPage}
                        />
                    )}
                </div>
            </div>

            <MaterialPreviewDialog material={preview} onClose={() => setPreview(null)} />
            <AddToChapterDialog
                ids={adding}
                instituteId={instituteId}
                onClose={() => setAdding(null)}
                onAdded={() => {
                    setAdding(null);
                    setChecked(new Set());
                }}
            />
        </div>
    );
};
