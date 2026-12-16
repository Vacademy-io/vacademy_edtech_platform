import { useEffect, useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import {
    CursorClick,
    FilePdf,
    FolderSimple,
    Sparkle,
    VideoCamera,
    WarningCircle,
} from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyPagination } from '@/components/design-system/pagination';
import { Checkbox } from '@/components/ui/checkbox';
import { Input } from '@/components/ui/input';
import { Skeleton } from '@/components/ui/skeleton';
import {
    libraryErrorMessage,
    isPartlyLoaded,
    subtreeIds,
    useLibraryTree,
    type LibraryNode,
} from '../../-services/question-library-services';
import {
    MATERIAL_COUNTS_KEY,
    MATERIALS_KEY,
    PACK_KEY,
    reviewMaterials,
    totalOf,
    useLibraryInterest,
    useMaterials,
    type LibraryMaterial,
    type MaterialCounts,
    type MaterialKind,
} from '../../-services/content-library-services';
import { CourseBreadcrumb } from '../CourseBrowser';
import { AddToChapterDialog } from './AddToChapterDialog';
import { InterestDialog } from './InterestDialog';
import { MaterialPreviewDialog } from './MaterialPreviewDialog';
import { PackDialog } from './PackDialog';

const PAGE_SIZE = 24;
const MAX_READY_COURSES = 6;
const ICONS = { VIDEO: VideoCamera, PDF: FilePdf, INTERACTIVE: CursorClick } as const;

const MaterialCard = ({
    material,
    checked,
    onToggle,
    onPreview,
}: {
    material: LibraryMaterial;
    checked: boolean;
    onToggle: () => void;
    onPreview: () => void;
}) => {
    const { t } = useTranslation('assessmentQuestionLibrary');
    const [broken, setBroken] = useState(false);
    const Icon = ICONS[material.kind];
    return (
        <article className="flex items-start gap-3 rounded-lg border border-neutral-200 bg-white p-3 shadow-sm">
            <button
                type="button"
                onClick={onPreview}
                aria-label={`${t('materials.list.preview')}: ${material.title}`}
                className="flex aspect-video w-24 shrink-0 items-center justify-center overflow-hidden rounded-md bg-primary-50 text-primary-500 hover:bg-primary-100"
            >
                {material.thumbnail_url && !broken ? (
                    <img
                        src={material.thumbnail_url}
                        alt=""
                        loading="lazy"
                        onError={() => setBroken(true)}
                        className="size-full object-contain"
                    />
                ) : (
                    <Icon size={24} />
                )}
            </button>
            <label className="flex min-w-0 flex-1 cursor-pointer items-start gap-2">
                <Checkbox
                    checked={checked}
                    onCheckedChange={onToggle}
                    aria-label={t('materials.list.select', { title: material.title })}
                    className="mt-0.5"
                />
                <span className="flex min-w-0 flex-1 flex-col gap-1">
                    <span className="line-clamp-2 break-words text-body text-neutral-700">
                        {material.title}
                    </span>
                    <span className="truncate text-caption text-neutral-500">
                        {[material.language, material.credit].filter(Boolean).join(' · ')}
                    </span>
                </span>
            </label>
        </article>
    );
};

/** One kind of material: what the institute teaches first, then topics, then the items to pick. */
export const MaterialsTab = ({
    kind,
    instituteId,
    counts,
}: {
    kind: MaterialKind;
    instituteId: string;
    counts?: MaterialCounts;
}) => {
    const { t } = useTranslation('assessmentQuestionLibrary');
    const tree = useLibraryTree(instituteId);
    const nodes = useMemo(() => tree.data?.nodes ?? [], [tree.data]);
    const interest = useLibraryInterest(instituteId);

    const [current, setCurrent] = useState<string | null>(null);
    const [showAll, setShowAll] = useState(false);
    const [search, setSearch] = useState('');
    const [applied, setApplied] = useState('');
    const [page, setPage] = useState(0);
    const [checked, setChecked] = useState<Set<string>>(new Set());
    const [adding, setAdding] = useState<string[] | null>(null);
    const [preview, setPreview] = useState<LibraryMaterial | null>(null);
    const [choosing, setChoosing] = useState(false);
    const [reviewing, setReviewing] = useState(false);
    const [busy, setBusy] = useState(false);
    const queryClient = useQueryClient();
    const waiting = tree.data?.can_manage ? counts?.waiting ?? 0 : 0;
    const [packNode, setPackNode] = useState<LibraryNode | null>(null);

    useEffect(() => {
        const timer = window.setTimeout(() => {
            setApplied(search.trim());
            setPage(0);
        }, 350);
        return () => window.clearTimeout(timer);
    }, [search]);

    const mine = useMemo(() => interest.data?.node_ids ?? [], [interest.data]);
    const myLanguages = useMemo(() => interest.data?.languages ?? [], [interest.data]);
    const onlyMine = !showAll && (mine.length > 0 || myLanguages.length > 0);
    const languages = onlyMine ? myLanguages : [];
    const countOf = (id: string) => counts?.by_node[id]?.[kind] ?? 0;

    // At the top, an institute that chose sees its own picks, not the whole tree.
    const folders = useMemo(() => {
        const list =
            current === null && onlyMine && mine.length > 0
                ? nodes.filter((node) => mine.includes(node.id))
                : nodes.filter((node) => (node.parent_id ?? null) === current);
        return list
            .filter((node) => (counts?.by_node[node.id]?.[kind] ?? 0) > 0)
            .sort((a, b) => a.display_order - b.display_order || a.name.localeCompare(b.name));
    }, [nodes, current, onlyMine, mine, counts, kind]);

    // Chapters come with their course: the open one, and those the institute teaches.
    const { openCourses } = tree;
    useEffect(() => {
        openCourses([...(current ? [current] : []), ...mine]);
    }, [current, mine, openCourses]);
    const loadingTopics = !!current && isPartlyLoaded(current, nodes);

    const currentNode = current ? nodes.find((node) => node.id === current) ?? null : null;
    useEffect(() => {
        if (current && tree.data && !currentNode) setCurrent(null);
    }, [current, currentNode, tree.data]);

    const filters = useMemo(
        () => ({
            kinds: [kind],
            node_ids: current ? [current] : onlyMine && mine.length ? mine : undefined,
            languages: languages.length ? languages : undefined,
            search: applied || undefined,
            waiting: reviewing || undefined,
        }),
        // eslint-disable-next-line react-hooks/exhaustive-deps
        [kind, current, onlyMine, mine, myLanguages, applied, reviewing]
    );
    const materials = useMaterials(
        instituteId,
        filters,
        page,
        PAGE_SIZE,
        !interest.isLoading && !tree.isLoading
    );
    const rows = materials.data?.content ?? [];

    const open = (id: string | null) => {
        setCurrent(id);
        setPage(0);
    };
    const toggle = (id: string) =>
        setChecked((prev) => {
            const next = new Set(prev);
            if (next.has(id)) next.delete(id);
            else next.add(id);
            return next;
        });

    const review = async (action: 'approve' | 'remove') => {
        if (
            action === 'remove' &&
            !window.confirm(t('materials.review.confirmRemove', { count: checked.size }))
        )
            return;
        setBusy(true);
        try {
            await reviewMaterials(instituteId, action, Array.from(checked));
            setChecked(new Set());
            setPage(0);
            await Promise.all(
                [MATERIALS_KEY, MATERIAL_COUNTS_KEY, PACK_KEY].map((key) =>
                    queryClient.invalidateQueries({ queryKey: [key] })
                )
            );
        } catch (error) {
            toast.error(libraryErrorMessage(error, t('materials.review.failed')));
        } finally {
            setBusy(false);
        }
    };

    // A course is made from a subject: a topic with chapters in it and nothing below those.
    const subjects = useMemo(() => {
        const children = new Map<string, LibraryNode[]>();
        const byId = new Map(nodes.map((node) => [node.id, node]));
        const namesAbove = (node: LibraryNode) => {
            const names: string[] = [];
            let at = node.parent_id ? byId.get(node.parent_id) : undefined;
            while (at) {
                names.unshift(at.name);
                at = at.parent_id ? byId.get(at.parent_id) : undefined;
            }
            return names;
        };
        nodes.forEach((node) => {
            if (node.parent_id)
                children.set(node.parent_id, [...(children.get(node.parent_id) ?? []), node]);
        });
        return nodes
            .map((node) => ({
                node,
                chapters: (children.get(node.id) ?? []).filter(
                    (chapter) => totalOf(counts?.by_node[chapter.id]) > 0
                ).length,
                // A board that is not open yet still says how much sits below its classes.
                deeper: (children.get(node.id) ?? []).some(
                    (chapter) => children.has(chapter.id) || (chapter.child_count ?? 0) > 0
                ),
            }))
            .filter((subject) => subject.chapters > 1 && !subject.deeper)
            .map((subject) => {
                const [board, ...above] = namesAbove(subject.node);
                return { ...subject, board, title: [...above, subject.node.name].join(' ') };
            });
    }, [nodes, counts]);
    const inView = useMemo(() => {
        const roots = current ? [current] : onlyMine && mine.length ? mine : null;
        if (!roots) return subjects;
        const ids = new Set(roots.flatMap((id) => Array.from(subtreeIds(id, nodes))));
        return subjects.filter((subject) => ids.has(subject.node.id));
    }, [subjects, current, onlyMine, mine, nodes]);

    return (
        <div className="flex flex-col gap-5">
            <section className="flex flex-col gap-3 rounded-lg border border-primary-200 bg-primary-50/50 p-4 sm:flex-row sm:items-center">
                <div className="flex min-w-0 flex-1 flex-col gap-1">
                    <h2 className="text-subtitle font-semibold text-neutral-700">
                        {t('materials.teach.title')}
                    </h2>
                    <p className="text-body text-neutral-600">
                        {mine.length > 0
                            ? nodes
                                  .filter((node) => mine.includes(node.id))
                                  .map((node) => node.name)
                                  .join(', ')
                            : t('materials.teach.text')}
                    </p>
                </div>
                <div className="flex flex-wrap gap-2">
                    {(mine.length > 0 || myLanguages.length > 0) && (
                        <MyButton
                            buttonType="text"
                            scale="medium"
                            onClick={() => {
                                setShowAll((value) => !value);
                                open(null);
                            }}
                        >
                            {showAll ? t('materials.teach.showMine') : t('materials.teach.showAll')}
                        </MyButton>
                    )}
                    <MyButton
                        buttonType={interest.data?.chosen ? 'secondary' : 'primary'}
                        scale="medium"
                        onClick={() => setChoosing(true)}
                    >
                        {interest.data?.chosen
                            ? t('materials.teach.change')
                            : t('materials.teach.choose')}
                    </MyButton>
                </div>
            </section>

            {(waiting > 0 || reviewing) && (
                <section className="flex flex-col gap-3 rounded-lg border border-neutral-200 bg-neutral-50 p-4 sm:flex-row sm:items-center">
                    <p className="flex-1 text-body text-neutral-700">
                        {t('materials.review.waiting', { count: waiting })}
                    </p>
                    <MyButton
                        buttonType="secondary"
                        scale="medium"
                        onClick={() => {
                            setReviewing((value) => !value);
                            setChecked(new Set());
                            setPage(0);
                        }}
                    >
                        {reviewing ? t('materials.review.stop') : t('materials.review.start')}
                    </MyButton>
                </section>
            )}

            <CourseBreadcrumb nodes={nodes} currentId={current} onOpen={open} />

            {!reviewing && (inView.length > 0 || (!current && nodes.length > 0)) && (
                <section className="flex flex-col gap-2">
                    <h3 className="text-body font-semibold text-neutral-700">
                        {t('materials.ready.title')}
                    </h3>
                    <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-3">
                        {inView
                            .slice(0, MAX_READY_COURSES)
                            .map(({ node, board, title, chapters }) => (
                                <button
                                    key={node.id}
                                    type="button"
                                    onClick={() => setPackNode(node)}
                                    className="flex items-center gap-3 rounded-lg border border-primary-200 bg-white p-3 text-left shadow-sm hover:border-primary-400"
                                >
                                    <Sparkle size={20} className="shrink-0 text-primary-500" />
                                    <span className="flex min-w-0 flex-1 flex-col">
                                        <span className="truncate text-body font-semibold text-neutral-700">
                                            {title}
                                        </span>
                                        <span className="text-caption text-neutral-500">
                                            {[
                                                board,
                                                t('materials.ready.chapters', { count: chapters }),
                                            ]
                                                .filter(Boolean)
                                                .join(' · ')}
                                        </span>
                                    </span>
                                    <span className="shrink-0 text-body text-primary-500">
                                        {t('materials.ready.use')}
                                    </span>
                                </button>
                            ))}
                    </div>
                    {(inView.length > MAX_READY_COURSES || inView.length === 0) && (
                        <p className="text-caption text-neutral-500">{t('materials.ready.more')}</p>
                    )}
                </section>
            )}

            {(tree.isLoading || loadingTopics) && (
                <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4">
                    {Array.from({ length: 4 }, (_, i) => (
                        <Skeleton key={i} className="h-16 w-full" />
                    ))}
                </div>
            )}

            {folders.length > 0 && (
                <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4">
                    {folders.map((node) => (
                        <button
                            key={node.id}
                            type="button"
                            onClick={() => open(node.id)}
                            className="flex items-center gap-3 rounded-lg border border-neutral-200 bg-white p-3 text-left shadow-sm hover:border-primary-300"
                        >
                            <FolderSimple size={20} className="shrink-0 text-primary-500" />
                            <span className="flex min-w-0 flex-col">
                                <span className="truncate text-body font-semibold text-neutral-700">
                                    {node.name}
                                </span>
                                <span className="text-caption text-neutral-500">
                                    {t('materials.browse.items', { count: countOf(node.id) })}
                                </span>
                            </span>
                        </button>
                    ))}
                </div>
            )}

            <div className="flex flex-col gap-3 sm:flex-row sm:items-center">
                <Input
                    value={search}
                    onChange={(event) => setSearch(event.target.value)}
                    placeholder={t('materials.list.search')}
                    aria-label={t('materials.list.search')}
                    className="sm:max-w-sm"
                />
                <span className="flex-1 text-caption text-neutral-500">
                    {materials.data &&
                        t('materials.browse.items', { count: materials.data.total_elements })}
                </span>
                {tree.data?.can_manage && rows.length > 0 && (
                    <MyButton
                        buttonType="text"
                        scale="medium"
                        onClick={() =>
                            setChecked((prev) => new Set([...prev, ...rows.map((row) => row.id)]))
                        }
                    >
                        {t('materials.review.selectPage')}
                    </MyButton>
                )}
                {checked.size > 0 && (
                    <div className="flex flex-wrap items-center gap-2">
                        <span className="text-body text-neutral-600">
                            {t('materials.list.selected', { count: checked.size })}
                        </span>
                        <MyButton
                            buttonType="text"
                            scale="medium"
                            onClick={() => setChecked(new Set())}
                        >
                            {t('materials.list.clear')}
                        </MyButton>
                        {tree.data?.can_manage && (
                            <MyButton
                                buttonType="secondary"
                                scale="medium"
                                disable={busy}
                                onClick={() => void review('remove')}
                            >
                                {t('materials.review.remove')}
                            </MyButton>
                        )}
                        {reviewing ? (
                            <MyButton
                                scale="medium"
                                disable={busy}
                                onClick={() => void review('approve')}
                            >
                                {t('materials.review.approve')}
                            </MyButton>
                        ) : (
                            <MyButton scale="medium" onClick={() => setAdding(Array.from(checked))}>
                                {t('materials.list.add')}
                            </MyButton>
                        )}
                    </div>
                )}
            </div>

            {(materials.isError || tree.isError) && (
                <div className="flex items-center gap-2 rounded-lg border border-danger-200 bg-danger-50 p-4 text-body text-neutral-700">
                    <WarningCircle size={18} className="text-danger-600" />
                    <span className="flex-1">{t('materials.loadFailed')}</span>
                    <MyButton
                        buttonType="secondary"
                        scale="small"
                        onClick={() => {
                            void tree.refetch();
                            void materials.refetch();
                        }}
                    >
                        {t('common.retry')}
                    </MyButton>
                </div>
            )}
            {materials.isLoading && (
                <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-3">
                    {Array.from({ length: 8 }, (_, i) => (
                        <Skeleton key={i} className="h-20 w-full" />
                    ))}
                </div>
            )}
            {materials.data && rows.length === 0 && (
                <p className="rounded-lg border border-neutral-200 bg-white p-6 text-center text-body text-neutral-500">
                    {t('materials.list.empty')}
                </p>
            )}
            {rows.length > 0 && (
                <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-3">
                    {rows.map((material) => (
                        <MaterialCard
                            key={material.id}
                            material={material}
                            checked={checked.has(material.id)}
                            onToggle={() => toggle(material.id)}
                            onPreview={() => setPreview(material)}
                        />
                    ))}
                </div>
            )}
            {(materials.data?.total_pages ?? 0) > 1 && (
                <MyPagination
                    currentPage={page}
                    totalPages={materials.data?.total_pages ?? 0}
                    onPageChange={setPage}
                />
            )}

            <MaterialPreviewDialog material={preview} onClose={() => setPreview(null)} />
            <InterestDialog
                open={choosing}
                onClose={() => {
                    setChoosing(false);
                    open(null);
                }}
                instituteId={instituteId}
                nodes={nodes}
                counts={counts}
                interest={interest.data}
            />
            <AddToChapterDialog
                ids={adding}
                instituteId={instituteId}
                onClose={() => setAdding(null)}
                onAdded={() => {
                    setAdding(null);
                    setChecked(new Set());
                }}
            />
            <PackDialog
                node={packNode}
                nodes={nodes}
                instituteId={instituteId}
                languages={languages}
                onClose={() => setPackNode(null)}
            />
        </div>
    );
};
