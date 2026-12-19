import { useMemo } from 'react';
import { keepPreviousData, useQueries, useQuery } from '@tanstack/react-query';
import { TREE_OUTLINE_LEVELS, useOpenCourses } from './question-library-services';
import type { LibraryQuestion } from './question-library-services';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BASE_URL } from '@/constants/urls';

/**
 * Content Library materials: videos, PDFs and interactive pages on the same topic tree as the
 * library questions. Backends: assessment_service ContentLibraryController (what there is) and
 * admin_core_service ContentLibraryDeliveryController (putting it into a course).
 */
const LIBRARY = `${BASE_URL}/assessment-service/content-library/v1`;
const DELIVERY = `${BASE_URL}/admin-core-service/content-library/v1`;

export const MATERIAL_KINDS = ['VIDEO', 'PDF', 'INTERACTIVE'] as const;
export type MaterialKind = (typeof MATERIAL_KINDS)[number];

export interface LibraryMaterial {
    id: string;
    kind: MaterialKind;
    /** FILE is copied to our storage on first use; YOUTUBE and LINK stay where they are. */
    delivery: 'FILE' | 'YOUTUBE' | 'LINK';
    title: string;
    description?: string | null;
    language?: string | null;
    source: string;
    source_page_url?: string | null;
    content_url: string;
    thumbnail_url?: string | null;
    size_bytes?: number | null;
    licence: string;
    credit: string;
    file_id?: string | null;
    copy_status: 'NONE' | 'PENDING' | 'COPYING' | 'READY' | 'FAILED';
    /** REVIEW items are seen by the library owner only. */
    status?: 'REVIEW' | 'ACTIVE';
}

export interface MaterialPage {
    content: LibraryMaterial[];
    total_elements: number;
    total_pages: number;
    number: number;
}

export type KindCounts = Partial<Record<MaterialKind, number>>;

export interface MaterialCounts {
    by_node: Record<string, KindCounts>;
    total: KindCounts;
    languages: string[];
    /** Imported items nobody approved yet. Always 0 for institutes other than the owner. */
    waiting?: number;
}

export interface LibraryInterest {
    /** False until the institute has said what it teaches. */
    chosen: boolean;
    node_ids: string[];
    languages: string[];
}

export interface PackChapter {
    node_id: string;
    name: string;
    materials: LibraryMaterial[];
}

export interface LibraryPack {
    node_id: string;
    name: string;
    chapters: PackChapter[];
}

export interface MaterialFilters {
    node_ids?: string[];
    kinds?: MaterialKind[];
    languages?: string[];
    search?: string;
    waiting?: boolean;
}

export interface DeliveryResult {
    course_id?: string | null;
    chapters: number;
    slides: number;
}

export const MATERIAL_COUNTS_KEY = 'CONTENT_LIBRARY_COUNTS';
export const MATERIALS_KEY = 'CONTENT_LIBRARY_MATERIALS';
export const INTEREST_KEY = 'CONTENT_LIBRARY_INTEREST';
export const PACK_KEY = 'CONTENT_LIBRARY_PACK';

const fetchCounts = async (
    instituteId: string,
    part: { levels: number } | { under: string }
): Promise<MaterialCounts> =>
    (
        await authenticatedAxiosInstance.get<MaterialCounts>(`${LIBRARY}/counts`, {
            params: { instituteId, ...part },
        })
    ).data;

/** Counts for the topics that are loaded: the outline, and every course opened so far. */
export const useMaterialCounts = (instituteId: string) => {
    const openIds = useOpenCourses((state) => state.ids);
    const outline = useQuery({
        queryKey: [MATERIAL_COUNTS_KEY, instituteId, 'OUTLINE'],
        queryFn: () => fetchCounts(instituteId, { levels: TREE_OUTLINE_LEVELS }),
        enabled: !!instituteId,
        staleTime: 5 * 60_000,
    });
    const courses = useQueries({
        queries: openIds.map((id) => ({
            queryKey: [MATERIAL_COUNTS_KEY, instituteId, id],
            queryFn: () => fetchCounts(instituteId, { under: id }),
            enabled: !!instituteId,
            staleTime: 5 * 60_000,
        })),
    });
    const version = courses.map((course) => course.dataUpdatedAt).join();
    const data = useMemo(
        () =>
            outline.data && {
                ...outline.data,
                by_node: Object.assign(
                    {},
                    outline.data.by_node,
                    ...courses.map((course) => course.data?.by_node ?? {})
                ) as MaterialCounts['by_node'],
            },
        // eslint-disable-next-line react-hooks/exhaustive-deps -- courses is a new array every render
        [outline.data, version]
    );
    return { data };
};

export const useMaterials = (
    instituteId: string,
    filters: MaterialFilters,
    pageNo: number,
    pageSize: number,
    enabled = true
) =>
    useQuery({
        queryKey: [MATERIALS_KEY, instituteId, filters, pageNo, pageSize],
        queryFn: async () =>
            (
                await authenticatedAxiosInstance.post<MaterialPage>(
                    `${LIBRARY}/materials/filter`,
                    filters,
                    { params: { instituteId, pageNo, pageSize } }
                )
            ).data,
        enabled: !!instituteId && enabled,
        staleTime: 60_000,
    });

export const useLibraryInterest = (instituteId: string) =>
    useQuery({
        queryKey: [INTEREST_KEY, instituteId],
        queryFn: async () =>
            (
                await authenticatedAxiosInstance.get<LibraryInterest>(`${LIBRARY}/interest`, {
                    params: { instituteId },
                })
            ).data,
        enabled: !!instituteId,
        staleTime: 5 * 60_000,
    });

export const saveLibraryInterest = async (
    instituteId: string,
    body: Pick<LibraryInterest, 'node_ids' | 'languages'>
) =>
    (
        await authenticatedAxiosInstance.put<LibraryInterest>(
            `${LIBRARY}/interest`,
            { chosen: true, ...body },
            { params: { instituteId } }
        )
    ).data;

export const fetchLibraryPack = async (
    instituteId: string,
    nodeId: string | null,
    languages: string[]
): Promise<LibraryPack> =>
    (
        await authenticatedAxiosInstance.get<LibraryPack>(`${LIBRARY}/pack`, {
            params: {
                instituteId,
                nodeId,
                languages: languages.length ? languages.join(',') : undefined,
            },
        })
    ).data;

export const useLibraryPack = (instituteId: string, nodeId: string | null, languages: string[]) =>
    useQuery({
        queryKey: [PACK_KEY, instituteId, nodeId, languages],
        queryFn: () => fetchLibraryPack(instituteId, nodeId, languages),
        enabled: !!instituteId && !!nodeId,
        staleTime: 60_000,
    });

/** What the course side needs. A FILE item without a file id was not prepared, so it has no value. */
export const toDeliveryItem = (material: LibraryMaterial) => ({
    title: material.title,
    kind: material.kind,
    delivery: material.delivery,
    value: material.delivery === 'FILE' ? material.file_id ?? '' : material.content_url,
    credit: material.credit,
    licence: material.licence,
    source_url: material.source_page_url ?? null,
});

const PREPARE_AT_ONCE = 100;

/**
 * Reserves a stored file for each item. The answer comes back at once and the files follow in
 * the background, so slides can be made straight away.
 */
export const prepareMaterials = async (
    instituteId: string,
    ids: string[]
): Promise<Map<string, LibraryMaterial>> => {
    const ready = new Map<string, LibraryMaterial>();
    for (let i = 0; i < ids.length; i += PREPARE_AT_ONCE) {
        const { data } = await authenticatedAxiosInstance.post<LibraryMaterial[]>(
            `${LIBRARY}/materials/prepare`,
            { ids: ids.slice(i, i + PREPARE_AT_ONCE) },
            { params: { instituteId } }
        );
        data.forEach((material) => ready.set(material.id, material));
    }
    return ready;
};

export const createCourseFromPack = async (
    instituteId: string,
    courseName: string,
    chapters: PackChapter[]
): Promise<DeliveryResult> => {
    const ready = await prepareMaterials(
        instituteId,
        chapters.flatMap((chapter) => chapter.materials.map((material) => material.id))
    );
    const { data } = await authenticatedAxiosInstance.post<DeliveryResult>(
        `${DELIVERY}/create-course`,
        {
            course_name: courseName,
            chapters: chapters
                .map((chapter) => ({
                    name: chapter.name,
                    items: chapter.materials.flatMap((material) => {
                        const item = ready.get(material.id);
                        return item ? [toDeliveryItem(item)] : [];
                    }),
                }))
                .filter((chapter) => chapter.items.length > 0),
        },
        { params: { instituteId } }
    );
    return data;
};

export const addMaterialsToChapter = async (
    instituteId: string,
    body: {
        package_session_id: string;
        chapter_id: string;
        publish: boolean;
        at_top: boolean;
        items: ReturnType<typeof toDeliveryItem>[];
    }
): Promise<DeliveryResult> =>
    (
        await authenticatedAxiosInstance.post<DeliveryResult>(`${DELIVERY}/add-to-chapter`, body, {
            params: { instituteId },
        })
    ).data;

/** Owner only: shows reviewed items to every institute, or takes them out of the library. */
export const reviewMaterials = async (
    instituteId: string,
    action: 'approve' | 'remove',
    ids: string[]
) => {
    await authenticatedAxiosInstance.post(
        `${LIBRARY}/materials/${action}`,
        { ids },
        { params: { instituteId } }
    );
};

export const totalOf = (counts: KindCounts | undefined) =>
    MATERIAL_KINDS.reduce((sum, kind) => sum + (counts?.[kind] ?? 0), 0);

// ---------------------------------------------------------------- one search over everything

export const SEARCH_KEY = 'CONTENT_LIBRARY_SEARCH';

export type SearchKind = MaterialKind | 'QUESTION';

/** What results can be narrowed by, in the order shown. KIND has its own row of tabs. */
export const SEARCH_TAG_GROUPS = [
    'CLASS',
    'SUBJECT',
    'TOPIC',
    'BOARD',
    'LANGUAGE',
    'AUDIENCE',
] as const;
export type SearchTagGroup = (typeof SEARCH_TAG_GROUPS)[number];
export type SearchTags = Partial<Record<SearchTagGroup | 'KIND', string[]>>;

export interface SearchTagCount {
    value: string;
    count: number;
}

export interface SearchTopic {
    id: string;
    name: string;
    /** "NCERT › Class 10 › Science › Electricity" */
    path: string;
    counts: Partial<Record<SearchKind, number>>;
}

export interface SearchHit {
    kind: SearchKind;
    path: string;
    for_teachers: boolean;
    material?: LibraryMaterial | null;
    question?: LibraryQuestion | null;
}

export interface LibrarySearchResult {
    query: string;
    /** Tags read from the typed words. Taking the phrase out of the text undoes one. */
    detected: { group: SearchTagGroup | 'KIND'; value: string; phrase: string }[];
    /** The spelling that was searched in place of the typed one. */
    corrected?: string | null;
    /** No item has every word, so these come near it. */
    closest: boolean;
    totals: Partial<Record<SearchKind, number>>;
    tags: Partial<Record<SearchTagGroup | 'KIND', SearchTagCount[]>>;
    topics: SearchTopic[];
    /** A page of one kind when one is picked, otherwise the first few of every kind. */
    hits: SearchHit[];
    number: number;
    size: number;
    /** More items match than were counted. */
    capped: boolean;
}

export const useLibrarySearch = (
    instituteId: string,
    query: string,
    tags: SearchTags,
    pageNo: number,
    pageSize: number
) =>
    useQuery({
        queryKey: [SEARCH_KEY, instituteId, query, tags, pageNo, pageSize],
        queryFn: async () =>
            (
                await authenticatedAxiosInstance.post<LibrarySearchResult>(
                    `${LIBRARY}/search`,
                    { query, tags },
                    { params: { instituteId, pageNo, pageSize } }
                )
            ).data,
        enabled: !!instituteId && query.length > 1,
        staleTime: 60_000,
        // The old results stay until the new ones are in, so typing does not flicker.
        placeholderData: keepPreviousData,
    });
