import { useCallback, useEffect, useMemo, useState } from 'react';
import {
    BookmarkSimple,
    CaretDown,
    CaretRight,
    ClockCounterClockwise,
    MagnifyingGlass,
    Spinner,
    WarningCircle,
} from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import {
    Sheet,
    SheetContent,
    SheetDescription,
    SheetHeader,
    SheetTitle,
} from '@/components/ui/sheet';
import { cn } from '@/lib/utils';
import { LIBRARY_FILTERS, matchesSearch } from '@/components/common/class-board/board-library';
import type {
    BoardLibraryItem,
    LibraryFilter,
} from '@/components/common/class-board/board-library';
import {
    boardSources,
    pushRecent,
    readRecent,
    recentKey,
    recentToStore,
    withSourceBatch,
} from '@/components/common/class-board/board-sources';
import type { RecentItem } from '@/components/common/class-board/board-sources';
import { SearchableSelect } from '@/components/design-system/searchable-select';
import { TokenKey } from '@/constants/auth/tokens';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { getTokenDecodedData, getTokenFromCookie } from '@/lib/auth/sessionUtility';
import { useContentScope } from '@/services/content-scope';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { ITEM_ICON } from './item-icons';
import { useBoardLibrary } from './use-board-library';
import type { BoardBatchRef, LibraryModule, LibrarySubject } from './use-board-library';

/**
 * The content drawer: the batch's course, subject → module → lecture →
 * slides. Every slide of a lecture is here, with its type: tapping one puts it
 * on the board — live where the board has a player for it, as drawing for a
 * whiteboard slide, as a card that opens the slide's own viewer otherwise.
 * The chips narrow the list to one type.
 *
 * The switcher at the top chooses where the content comes from: the board's
 * own batch (the default) or any other course + batch this user can open.
 * "Recent" keeps the last few things this user placed, on this device.
 */
interface ContentDrawerProps {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    batch: BoardBatchRef | null;
    /** Resolves when the item is on the board. */
    onPlace: (item: BoardLibraryItem) => Promise<void>;
    /** "Add to a lecture…": copy the slide into a lecture of the board's batch. `from` is the batch it is listed under. */
    onAddToLecture: (item: BoardLibraryItem, from: string) => void;
}

type DrawerFilter = 'all' | LibraryFilter;
const FILTER_CHIPS: readonly DrawerFilter[] = ['all', ...LIBRARY_FILTERS];

const MIN_SEARCH = 2;

interface FoundItem {
    item: BoardLibraryItem;
    path: string;
}

export function ContentDrawer({
    open,
    onOpenChange,
    batch,
    onPlace,
    onAddToLecture,
}: ContentDrawerProps) {
    const { t } = useTranslation('classBoard');
    const [query, setQuery] = useState('');
    const [openSubjects, setOpenSubjects] = useState<string[]>([]);
    const [openModules, setOpenModules] = useState<string[]>([]);
    const [placing, setPlacing] = useState<string | null>(null);
    const [filter, setFilter] = useState<DrawerFilter>('all');

    // Every course + batch this user can open, the board's own first.
    const scope = useContentScope();
    const allBatches = useInstituteDetailsStore((s) => s.instituteDetails?.batches_for_sessions);
    const sources = useMemo(
        () =>
            boardSources({
                batches: allBatches,
                scope,
                boardBatchId: batch?.packageSessionId ?? '',
            }),
        [allBatches, scope, batch?.packageSessionId]
    );
    const [sourceId, setSourceId] = useState('');
    const source = sources.find((item) => item.packageSessionId === sourceId) ?? null;
    // What the tree shows: the chosen course, else the board's own batch.
    const shownBatch = useMemo<BoardBatchRef | null>(
        () =>
            source && !source.own
                ? {
                      packageSessionId: source.packageSessionId,
                      courseId: source.courseId,
                      levelId: source.levelId,
                      sessionId: source.sessionId,
                  }
                : batch,
        [source, batch]
    );
    const shownBatchId = shownBatch?.packageSessionId ?? '';
    const sourceOptions = useMemo(
        () =>
            sources.map((item) => ({
                value: item.packageSessionId,
                label: item.own ? t('drawer.thisBoard', { name: item.label }) : item.label,
            })),
        [sources, t]
    );

    // Recent: per user, on this device. Storage may be unavailable — then there is no row.
    const storageKey = useMemo(() => {
        const user = getTokenDecodedData(getTokenFromCookie(TokenKey.accessToken))?.user || '';
        return recentKey(user, getCurrentInstituteId() || '');
    }, []);
    const [recent, setRecent] = useState<RecentItem[]>([]);
    useEffect(() => {
        if (!open) return;
        try {
            setRecent(readRecent(window.localStorage.getItem(storageKey)));
        } catch (error) {
            setRecent([]);
        }
    }, [open, storageKey]);
    const remember = useCallback(
        (entry: RecentItem) => {
            setRecent((list) => {
                const next = pushRecent(list, recentToStore(entry));
                try {
                    window.localStorage.setItem(storageKey, JSON.stringify(next));
                } catch (error) {
                    // Private mode / full storage: the row just does not persist.
                }
                return next;
            });
        },
        [storageKey]
    );
    // Only what this user can still open.
    const recentShown = useMemo(
        () =>
            recent.filter((entry) =>
                sources.some((item) => item.packageSessionId === entry.packageSessionId)
            ),
        [recent, sources]
    );
    const shown = (item: BoardLibraryItem) => filter === 'all' || item.filter === filter;
    const searching = query.trim().length >= MIN_SEARCH;

    // A level with one entry is opened for the teacher (courses with fewer levels).
    const library = useBoardLibrary(shownBatch, {
        enabled: open,
        openModuleIds: openModules,
        loadAll: searching,
    });
    const subjects = library.subjects;
    const onlySubject = subjects.length === 1 ? subjects[0] : undefined;

    const found = useMemo<FoundItem[]>(() => {
        if (!searching) return [];
        const results: FoundItem[] = [];
        subjects.forEach((subject) =>
            (subject.modules || []).forEach((module) =>
                (module.chapters || []).forEach((chapter) =>
                    chapter.items.forEach((item) => {
                        if (shown(item) && matchesSearch(item.title, query)) {
                            results.push({
                                item,
                                path: [subject.name, module.name, chapter.name]
                                    .filter(Boolean)
                                    .join(' · '),
                            });
                        }
                    })
                )
            )
        );
        library.directItems.forEach((item) => {
            if (shown(item) && matchesSearch(item.title, query)) results.push({ item, path: '' });
        });
        return results;
        // `shown` only depends on `filter`.
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [searching, subjects, library.directItems, query, filter]);

    const toggle = (list: string[], id: string) =>
        list.indexOf(id) >= 0 ? list.filter((item) => item !== id) : list.concat(id);

    const place = async (item: BoardLibraryItem, fromBatchId: string = shownBatchId) => {
        if (placing) return;
        setPlacing(item.slideId);
        try {
            // The element remembers which batch the item was taken from.
            await onPlace(withSourceBatch(item, fromBatchId));
            if (fromBatchId) remember({ item, packageSessionId: fromBatchId });
        } finally {
            setPlacing(null);
        }
    };

    const renderItem = (item: BoardLibraryItem, path?: string) => {
        const Icon = ITEM_ICON[item.type];
        const busy = placing === item.slideId;
        const typeLabel = t(`type.${item.type}`);
        // What a tap does when it is not a live item.
        const how =
            item.kind === 'presentation'
                ? t('drawer.asDrawing')
                : item.kind === 'card'
                  ? t('drawer.asCard')
                  : '';
        const caption = [typeLabel, how, path].filter(Boolean).join(' · ');
        return (
            <li
                key={`${item.chapterId ?? ''}:${item.slideId}`}
                className="flex items-stretch gap-1"
            >
                <MyButton
                    type="button"
                    buttonType="secondary"
                    scale="large"
                    className="h-auto min-h-12 min-w-0 flex-1 touch-manipulation justify-start gap-3 whitespace-normal px-3 py-2 text-start sm:min-w-0"
                    disable={placing !== null}
                    onClick={() => void place(item)}
                    data-testid={`board-item-${item.slideId}`}
                    data-item-type={item.type}
                >
                    {busy ? (
                        <Spinner size={22} className="shrink-0 animate-spin text-primary-500" />
                    ) : (
                        <Icon size={22} className="shrink-0 text-primary-500" aria-hidden />
                    )}
                    <span className="flex min-w-0 flex-1 flex-col">
                        <span className="break-words text-body font-semibold text-neutral-700">
                            {item.title || typeLabel}
                        </span>
                        <span className="text-caption text-neutral-500">{caption}</span>
                    </span>
                </MyButton>
                <MyButton
                    type="button"
                    buttonType="secondary"
                    layoutVariant="icon"
                    scale="large"
                    className="h-auto min-h-12 w-12 shrink-0 touch-manipulation"
                    // A slide that is in no lecture has nothing to copy from: the label says so.
                    disable={placing !== null || !item.chapterId}
                    aria-label={t(item.chapterId ? 'strip.addToLecture' : 'strip.addToLectureNone')}
                    title={t(item.chapterId ? 'strip.addToLecture' : 'strip.addToLectureNone')}
                    onClick={() => onAddToLecture(item, shownBatchId)}
                    data-testid={`board-item-add-${item.slideId}`}
                >
                    <BookmarkSimple size={20} />
                </MyButton>
            </li>
        );
    };

    const renderModule = (module: LibraryModule, flat: boolean) => {
        const isOpen = flat || openModules.indexOf(module.id) >= 0;
        const body = isOpen && (
            <div className="flex flex-col gap-3">
                {module.loading && <Loading label={t('drawer.loading')} />}
                {module.failed && (
                    <p className="text-caption text-danger-600">{t('drawer.error')}</p>
                )}
                {module.chapters && module.chapters.every((c) => !c.items.some(shown)) && (
                    <p className="text-caption text-neutral-500">
                        {t(filter === 'all' ? 'drawer.emptyModule' : 'drawer.emptyFilter')}
                    </p>
                )}
                {(module.chapters || [])
                    .filter((chapter) => chapter.items.some(shown))
                    .map((chapter) => (
                        <div key={chapter.id} className="flex flex-col gap-2">
                            {chapter.name && (
                                <p className="text-caption font-semibold text-neutral-500">
                                    {chapter.name}
                                </p>
                            )}
                            <ul className="flex flex-col gap-2">
                                {chapter.items.filter(shown).map((item) => renderItem(item))}
                            </ul>
                        </div>
                    ))}
            </div>
        );
        if (flat) return <div key={module.id}>{body}</div>;
        return (
            <div key={module.id} className="flex flex-col gap-2">
                <TreeRow
                    label={module.name || t('drawer.unnamedModule')}
                    open={isOpen}
                    level={2}
                    onClick={() => setOpenModules((list) => toggle(list, module.id))}
                />
                {isOpen && <div className="ps-4">{body}</div>}
            </div>
        );
    };

    const renderSubject = (subject: LibrarySubject, flat: boolean) => {
        const isOpen = flat || openSubjects.indexOf(subject.id) >= 0;
        const modules = subject.modules || [];
        const body = isOpen && (
            <div className="flex flex-col gap-2">
                {subject.loading && <Loading label={t('drawer.loading')} />}
                {subject.failed && (
                    <p className="text-caption text-danger-600">{t('drawer.error')}</p>
                )}
                {subject.modules && modules.length === 0 && (
                    <p className="text-caption text-neutral-500">{t('drawer.emptyModule')}</p>
                )}
                {modules.map((module) => renderModule(module, modules.length === 1))}
            </div>
        );
        if (flat) return <div key={subject.id}>{body}</div>;
        return (
            <div key={subject.id} className="flex flex-col gap-2">
                <TreeRow
                    label={subject.name || t('drawer.unnamedSubject')}
                    open={isOpen}
                    level={1}
                    onClick={() => setOpenSubjects((list) => toggle(list, subject.id))}
                />
                {isOpen && <div className="ps-4">{body}</div>}
            </div>
        );
    };

    const nothing =
        !library.loading &&
        !library.failed &&
        subjects.length === 0 &&
        library.directItems.length === 0;

    return (
        <Sheet open={open} onOpenChange={onOpenChange}>
            <SheetContent
                side="right"
                className="flex w-full flex-col gap-4 p-4 sm:max-w-md"
                data-testid="board-drawer"
            >
                <SheetHeader className="text-start">
                    <SheetTitle>{t('drawer.heading')}</SheetTitle>
                    <SheetDescription>{t('drawer.help')}</SheetDescription>
                </SheetHeader>

                <div className="relative">
                    <MagnifyingGlass
                        size={18}
                        className="pointer-events-none absolute start-3 top-1/2 -translate-y-1/2 text-neutral-400"
                        aria-hidden
                    />
                    <MyInput
                        // "text", not "search": the editor only leaves keys alone
                        // in text / number / password inputs (a search input
                        // would lose Backspace to it and trigger tool shortcuts).
                        inputType="text"
                        inputPlaceholder={t('drawer.search')}
                        input={query}
                        onChangeFunction={(event) => setQuery(event.target.value)}
                        size="large"
                        className="h-11 w-full ps-9 sm:w-full"
                        aria-label={t('drawer.search')}
                        data-testid="board-drawer-search"
                    />
                </div>

                {sources.length > 1 && (
                    <div className="flex shrink-0 flex-col gap-1">
                        <span className="text-caption font-semibold text-neutral-600">
                            {t('drawer.source')}
                        </span>
                        <div data-testid="board-drawer-source">
                            <SearchableSelect
                                options={sourceOptions}
                                value={shownBatchId}
                                onChange={(value) => {
                                    // Picking the same one again must not clear it.
                                    if (!value) return;
                                    setSourceId(value);
                                    setOpenSubjects([]);
                                    setOpenModules([]);
                                }}
                                placeholder={t('drawer.source')}
                                searchPlaceholder={t('drawer.sourceSearch')}
                                emptyText={t('drawer.sourceEmpty')}
                                triggerClassName="h-11 w-full"
                                // Inside a sheet a portalled list cannot be scrolled.
                                portal={false}
                            />
                        </div>
                    </div>
                )}

                <div
                    className="-mx-1 flex shrink-0 gap-2 overflow-x-auto px-1 pb-1"
                    role="group"
                    aria-label={t('drawer.filterLabel')}
                >
                    {FILTER_CHIPS.map((chip) => (
                        <MyButton
                            key={chip}
                            type="button"
                            buttonType={filter === chip ? 'primary' : 'secondary'}
                            scale="medium"
                            aria-pressed={filter === chip}
                            className="h-10 shrink-0 touch-manipulation rounded-full px-4 sm:min-w-0"
                            onClick={() => setFilter(chip)}
                            data-testid={`board-filter-${chip}`}
                        >
                            {t(`drawer.filter.${chip}`)}
                        </MyButton>
                    ))}
                </div>

                <div className="min-h-0 flex-1 overflow-y-auto pe-1">
                    {!searching && recentShown.length > 0 && (
                        <div className="mb-4 flex flex-col gap-2" data-testid="board-drawer-recent">
                            <p className="flex items-center gap-1 text-caption font-semibold text-neutral-500">
                                <ClockCounterClockwise size={16} aria-hidden />
                                {t('drawer.recent')}
                            </p>
                            <div className="-mx-1 flex gap-2 overflow-x-auto px-1 pb-1">
                                {recentShown.map((entry) => {
                                    const Icon = ITEM_ICON[entry.item.type];
                                    return (
                                        <MyButton
                                            key={`${entry.packageSessionId}:${entry.item.chapterId ?? ''}:${entry.item.slideId}`}
                                            type="button"
                                            buttonType="secondary"
                                            scale="medium"
                                            className="h-11 max-w-48 shrink-0 touch-manipulation justify-start gap-2 px-3 sm:min-w-0"
                                            disable={placing !== null}
                                            title={entry.item.title}
                                            onClick={() =>
                                                void place(entry.item, entry.packageSessionId)
                                            }
                                        >
                                            <Icon
                                                size={18}
                                                className="shrink-0 text-primary-500"
                                                aria-hidden
                                            />
                                            <span className="truncate text-caption font-semibold text-neutral-700">
                                                {entry.item.title || t(`type.${entry.item.type}`)}
                                            </span>
                                        </MyButton>
                                    );
                                })}
                            </div>
                        </div>
                    )}
                    {!batch && <p className="text-body text-neutral-500">{t('drawer.noBatch')}</p>}
                    {library.loading && <Loading label={t('drawer.loading')} />}
                    {library.failed && (
                        <div className="flex flex-col items-center gap-3 py-8 text-center">
                            <WarningCircle size={28} className="text-danger-500" />
                            <p className="text-body text-neutral-600">{t('drawer.error')}</p>
                            <MyButton
                                type="button"
                                buttonType="secondary"
                                scale="medium"
                                onClick={library.retry}
                            >
                                {t('drawer.retry')}
                            </MyButton>
                        </div>
                    )}
                    {batch && nothing && (
                        <p className="py-8 text-center text-body text-neutral-500">
                            {t('drawer.empty')}
                        </p>
                    )}

                    {searching ? (
                        <div className="flex flex-col gap-2">
                            {library.searchLoading && <Loading label={t('drawer.searching')} />}
                            {!library.searchLoading && found.length === 0 && (
                                <p className="py-8 text-center text-body text-neutral-500">
                                    {t('drawer.noMatch')}
                                </p>
                            )}
                            <ul className="flex flex-col gap-2">
                                {found.map((entry) => renderItem(entry.item, entry.path))}
                            </ul>
                        </div>
                    ) : (
                        <div className="flex flex-col gap-2">
                            {library.directItems.some(shown) && (
                                <ul className="flex flex-col gap-2">
                                    {library.directItems
                                        .filter(shown)
                                        .map((item) => renderItem(item))}
                                </ul>
                            )}
                            {subjects.map((subject) =>
                                renderSubject(subject, onlySubject?.id === subject.id)
                            )}
                        </div>
                    )}
                </div>
            </SheetContent>
        </Sheet>
    );
}

function Loading({ label }: { label: string }) {
    return (
        <div className="flex items-center gap-2 py-3 text-caption text-neutral-500" role="status">
            <Spinner size={18} className="animate-spin" />
            {label}
        </div>
    );
}

function TreeRow({
    label,
    open,
    level,
    onClick,
}: {
    label: string;
    open: boolean;
    level: 1 | 2;
    onClick: () => void;
}) {
    return (
        <MyButton
            type="button"
            buttonType="text"
            scale="large"
            aria-expanded={open}
            className={cn(
                'h-auto min-h-11 w-full touch-manipulation justify-start gap-2 whitespace-normal px-2 py-1 text-start text-neutral-700 hover:bg-neutral-100 sm:min-w-0',
                level === 1 ? 'text-subtitle font-semibold' : 'text-body font-semibold'
            )}
            onClick={onClick}
        >
            {open ? (
                <CaretDown size={16} className="shrink-0" aria-hidden />
            ) : (
                <CaretRight size={16} className="shrink-0 rtl:rotate-180" aria-hidden />
            )}
            <span className="min-w-0 flex-1 break-words">{label}</span>
        </MyButton>
    );
}
