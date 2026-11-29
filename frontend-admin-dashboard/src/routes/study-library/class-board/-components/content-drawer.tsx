import { useMemo, useState } from 'react';
import {
    CaretDown,
    CaretRight,
    FilePdf,
    FilmStrip,
    MagnifyingGlass,
    PresentationChart,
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
import { matchesSearch } from '@/components/common/class-board/board-library';
import type { BoardLibraryItem } from '@/components/common/class-board/board-library';
import { useBoardLibrary } from './use-board-library';
import type { BoardBatchRef, LibraryModule, LibrarySubject } from './use-board-library';

/**
 * The content drawer: the batch's course, subject → module → lecture →
 * slides, showing only what a board can host (animated decks, PDFs, uploaded
 * videos). Tapping an item places it on the board.
 */
interface ContentDrawerProps {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    batch: BoardBatchRef | null;
    /** Resolves when the item is on the board. */
    onPlace: (item: BoardLibraryItem) => Promise<void>;
}

const KIND_ICON = {
    deck: PresentationChart,
    pdf: FilePdf,
    video: FilmStrip,
} as const;

const MIN_SEARCH = 2;

interface FoundItem {
    item: BoardLibraryItem;
    path: string;
}

export function ContentDrawer({ open, onOpenChange, batch, onPlace }: ContentDrawerProps) {
    const { t } = useTranslation('classBoard');
    const [query, setQuery] = useState('');
    const [openSubjects, setOpenSubjects] = useState<string[]>([]);
    const [openModules, setOpenModules] = useState<string[]>([]);
    const [placing, setPlacing] = useState<string | null>(null);
    const searching = query.trim().length >= MIN_SEARCH;

    // A level with one entry is opened for the teacher (courses with fewer levels).
    const library = useBoardLibrary(batch, {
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
                        if (matchesSearch(item.title, query)) {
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
            if (matchesSearch(item.title, query)) results.push({ item, path: '' });
        });
        return results;
    }, [searching, subjects, library.directItems, query]);

    const toggle = (list: string[], id: string) =>
        list.indexOf(id) >= 0 ? list.filter((item) => item !== id) : list.concat(id);

    const place = async (item: BoardLibraryItem) => {
        if (placing) return;
        setPlacing(item.slideId);
        try {
            await onPlace(item);
        } finally {
            setPlacing(null);
        }
    };

    const renderItem = (item: BoardLibraryItem, path?: string) => {
        const Icon = KIND_ICON[item.kind];
        const busy = placing === item.slideId;
        return (
            <li key={`${item.chapterId ?? ''}:${item.slideId}`}>
                <MyButton
                    type="button"
                    buttonType="secondary"
                    scale="large"
                    className="h-auto min-h-12 w-full touch-manipulation justify-start gap-3 whitespace-normal px-3 py-2 text-start sm:min-w-0"
                    disable={placing !== null}
                    onClick={() => void place(item)}
                    data-testid={`board-item-${item.slideId}`}
                >
                    {busy ? (
                        <Spinner size={22} className="shrink-0 animate-spin text-primary-500" />
                    ) : (
                        <Icon size={22} className="shrink-0 text-primary-500" aria-hidden />
                    )}
                    <span className="flex min-w-0 flex-1 flex-col">
                        <span className="break-words text-body font-semibold text-neutral-700">
                            {item.title || t(`kind.${item.kind}`)}
                        </span>
                        <span className="text-caption text-neutral-500">
                            {path ? `${t(`kind.${item.kind}`)} · ${path}` : t(`kind.${item.kind}`)}
                        </span>
                    </span>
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
                {module.chapters && module.chapters.every((c) => c.items.length === 0) && (
                    <p className="text-caption text-neutral-500">{t('drawer.emptyModule')}</p>
                )}
                {(module.chapters || [])
                    .filter((chapter) => chapter.items.length > 0)
                    .map((chapter) => (
                        <div key={chapter.id} className="flex flex-col gap-2">
                            {chapter.name && (
                                <p className="text-caption font-semibold text-neutral-500">
                                    {chapter.name}
                                </p>
                            )}
                            <ul className="flex flex-col gap-2">
                                {chapter.items.map((item) => renderItem(item))}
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

                <div className="min-h-0 flex-1 overflow-y-auto pe-1">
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
                            {library.directItems.length > 0 && (
                                <ul className="flex flex-col gap-2">
                                    {library.directItems.map((item) => renderItem(item))}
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
