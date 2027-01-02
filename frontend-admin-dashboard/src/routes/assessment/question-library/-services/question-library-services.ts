import { useCallback, useEffect, useMemo, useState } from 'react';
import { create } from 'zustand';
import { useMutation, useQueries, useQuery, useQueryClient } from '@tanstack/react-query';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BASE_URL } from '@/constants/urls';
import { getInstituteId } from '@/constants/helper';
import type { QuestionResponse } from '@/types/assessments/question-paper-template';
import type {
    QuestionBankFilters,
    QuestionBankQuestion,
} from '@/routes/assessment/question-papers/-utils/question-bank-services';

/**
 * Question Library: the questions and papers the platform provides, in a topic tree.
 * One institute manages it (LibraryTree.can_manage). Every other one reads and copies only
 * the topics (courses) it was given; those come back as its top level.
 * Backend: assessment_service QuestionLibraryController.
 */
const LIBRARY_BASE = `${BASE_URL}/assessment-service/question-library/v1`;

export const LIBRARY_TREE_KEY = 'QUESTION_LIBRARY_TREE';
export const LIBRARY_QUESTIONS_KEY = 'QUESTION_LIBRARY_QUESTIONS';
export const LIBRARY_PAPERS_KEY = 'QUESTION_LIBRARY_PAPERS';
export const LIBRARY_AVAILABILITY_KEY = 'QUESTION_LIBRARY_AVAILABILITY';
export const LIBRARY_TAGS_KEY = 'QUESTION_LIBRARY_SUBJECT_TAGS';
export const LIBRARY_LABELS_KEY = 'QUESTION_LIBRARY_TAGS';
export const LIBRARY_ACCESS_KEY = 'QUESTION_LIBRARY_ACCESS';
export const LIBRARY_FACETS_KEY = 'QUESTION_LIBRARY_FACETS';

export interface LibraryNode {
    id: string;
    parent_id: string | null;
    name: string;
    description?: string | null;
    display_order: number;
    /** 1 for a top-level topic. */
    depth: number;
    /** Distinct live questions here and in every topic below. */
    question_count: number;
    easy_count: number;
    medium_count: number;
    hard_count: number;
    /** Owner only: how many institutes this topic is hidden from. */
    hidden_count?: number | null;
    /** Topics directly below this one, also when they are not loaded yet. */
    child_count?: number;
    /** Search results only: the full name, and the course the topic sits in. */
    path?: string | null;
    course_id?: string | null;
}

export interface LibrarySummary {
    total_questions: number;
    unsorted_questions: number;
    added_last_week: number;
    topic_count: number;
    by_difficulty: Record<string, number>;
    by_type: Record<string, number>;
}

export interface LibraryTree {
    nodes: LibraryNode[];
    summary: LibrarySummary;
    max_depth: number;
    /** True for staff of the institute that owns the library. Everyone else reads and copies. */
    can_manage: boolean;
}

/** A whole question paper kept under a topic. */
export interface LibraryPaper {
    id: string;
    title: string;
    node_id: string;
    question_count: number;
}

export interface LibraryCopiedQuestion {
    source_question_id: string;
    question_id: string;
    question_type?: string | null;
    text?: string | null;
}

export interface LibraryCopyResult {
    copied: LibraryCopiedQuestion[];
    /** Skipped because the section already has a copy of them. */
    already_in_section: number;
    failed: number;
}

export const LIBRARY_TAG_KINDS = ['CONCEPT', 'PYQ', 'SOURCE'] as const;
export type LibraryTagKind = (typeof LIBRARY_TAG_KINDS)[number];

/** A concept, past-paper or source tag. question_count is set only in tag lists. */
export interface LibraryTag {
    tag_id: string;
    tag_name: string;
    kind: LibraryTagKind;
    question_count?: number | null;
}

/** An institute a topic is hidden from. */
export interface LibraryAccess {
    institute_id: string;
    institute_name?: string | null;
    created_at?: string | null;
}

export interface LibraryQuestion {
    question: QuestionBankQuestion;
    node_ids: string[];
    /** Full names of those topics; they may not be loaded here. */
    node_paths?: string[];
    assessment_count: number;
    tags?: LibraryTag[];
}

export interface LibraryQuestionPage {
    content: LibraryQuestion[];
    total_elements?: number;
    total_pages?: number;
    /** A Spring Page may name its envelope either way: see pageTotals. */
    totalElements?: number;
    totalPages?: number;
    number?: number;
}

export interface LibraryRandomPickBody {
    library_node_ids?: string[];
    question_types?: string[];
    exclude_question_ids?: string[];
    easy?: number;
    medium?: number;
    hard?: number;
}

export interface LibraryRandomPickResult {
    /** EASY, MEDIUM and HARD, always all three. */
    available: Record<string, number>;
    questions: LibraryQuestion[];
}

/** The bank filter; library_node_ids / unsorted_only live on it so the assessment picker can use them too. */
export type LibraryFilters = QuestionBankFilters;

/** How many questions one filter value gives (a topic, here). */
export interface LibraryFacetCount {
    id: string;
    count: number;
}

/**
 * The number next to each filter value. Each group is counted with the other filters set and
 * its own left out, so a second ticked value shows what it adds. A value missing from a group
 * matches nothing (zero).
 */
export interface LibraryFacets {
    difficulties: Record<string, number>;
    question_types: Record<string, number>;
    /** Children of the open topic (the top level when none is open). */
    topics: LibraryFacetCount[];
    tags: LibraryTag[];
}

export interface LibrarySubjectTag {
    tag_id: string;
    tag_name: string;
    question_count: number;
}

export interface LibraryActionResult {
    nodes_created: number;
    affected: number;
}

export interface LibraryEditResult {
    question_id: string;
    versioned: boolean;
    previous_question_id?: string | null;
    assessment_count?: number;
}

/** A node with its children, built from the flat list the API returns. */
export interface LibraryTreeNode extends LibraryNode {
    children: LibraryTreeNode[];
}

export const buildTree = (nodes: LibraryNode[]): LibraryTreeNode[] => {
    const byId = new Map<string, LibraryTreeNode>();
    nodes.forEach((node) => byId.set(node.id, { ...node, children: [] }));
    const roots: LibraryTreeNode[] = [];
    byId.forEach((node) => {
        const parent = node.parent_id ? byId.get(node.parent_id) : undefined;
        if (parent) parent.children.push(node);
        else roots.push(node);
    });
    const sort = (list: LibraryTreeNode[]) => {
        list.sort((a, b) => a.display_order - b.display_order || a.name.localeCompare(b.name));
        list.forEach((child) => sort(child.children));
    };
    sort(roots);
    return roots;
};

/** Totals of a question page, whichever way the envelope spells them. */
export const pageTotals = (page: LibraryQuestionPage | undefined) => ({
    elements: page?.total_elements ?? page?.totalElements ?? 0,
    pages: page?.total_pages ?? page?.totalPages ?? 0,
});

/** "Physics › Mechanics › Friction" for a node id. */
export const nodePath = (nodeId: string, nodes: LibraryNode[]): string => {
    const byId = new Map(nodes.map((node) => [node.id, node]));
    const parts: string[] = [];
    let current = byId.get(nodeId);
    const seen = new Set<string>();
    while (current && !seen.has(current.id)) {
        seen.add(current.id);
        parts.unshift(current.name);
        current = current.parent_id ? byId.get(current.parent_id) : undefined;
    }
    return parts.join(' › ');
};

/** Ids of a node and everything below it. */
export const subtreeIds = (nodeId: string, nodes: LibraryNode[]): Set<string> => {
    const children = new Map<string, string[]>();
    nodes.forEach((node) => {
        if (!node.parent_id) return;
        children.set(node.parent_id, [...(children.get(node.parent_id) ?? []), node.id]);
    });
    const result = new Set<string>();
    const queue = [nodeId];
    while (queue.length) {
        const id = queue.shift() as string;
        if (result.has(id)) continue;
        result.add(id);
        queue.push(...(children.get(id) ?? []));
    }
    return result;
};

/** Levels in the subtree rooted at nodeId (1 = no children). */
export const subtreeHeight = (nodeId: string, nodes: LibraryNode[]): number => {
    const kids = nodes.filter((node) => node.parent_id === nodeId);
    return 1 + kids.reduce((best, kid) => Math.max(best, subtreeHeight(kid.id, nodes)), 0);
};

// ------------------------------------------------------------------ API

/** A part of the tree: its first levels, or the whole course one topic sits in. */
export const fetchLibraryTree = async (
    instituteId: string,
    part: { levels: number } | { under: string }
): Promise<LibraryTree> => {
    const { data } = await authenticatedAxiosInstance.get<LibraryTree>(`${LIBRARY_BASE}/tree`, {
        params: { instituteId, ...part },
    });
    return data;
};

export const searchLibraryTopics = async (
    instituteId: string,
    query: string
): Promise<LibraryNode[]> => {
    const { data } = await authenticatedAxiosInstance.get<LibraryNode[]>(
        `${LIBRARY_BASE}/tree/search`,
        { params: { instituteId, query } }
    );
    return data;
};

export const fetchLibraryQuestions = async (
    instituteId: string,
    filters: LibraryFilters,
    pageNo: number,
    pageSize: number
): Promise<LibraryQuestionPage> => {
    const { data } = await authenticatedAxiosInstance.post<LibraryQuestionPage>(
        `${LIBRARY_BASE}/questions/filter`,
        filters,
        { params: { instituteId, pageNo, pageSize } }
    );
    return data;
};

/** Counts for the filter panel. Same body as the question list; scopeNodeId is the open topic. */
export const fetchLibraryFacets = async (
    instituteId: string,
    filters: LibraryFilters,
    scopeNodeId?: string | null
): Promise<LibraryFacets> => {
    const { data } = await authenticatedAxiosInstance.post<LibraryFacets>(
        `${LIBRARY_BASE}/questions/facets`,
        filters,
        { params: { instituteId, scopeNodeId: scopeNodeId ?? undefined } }
    );
    return data;
};

/**
 * Ids of every question a page reader returns, up to max, a page at a time: "select all"
 * across pages. Pass (pageNo, size) => fetchLibraryQuestions(instituteId, filters, pageNo, size).
 */
export const collectMatchingIds = async (
    fetchPage: (pageNo: number, pageSize: number) => Promise<LibraryQuestionPage>,
    max: number,
    pageSize = 100
): Promise<string[]> => {
    const ids: string[] = [];
    for (let pageNo = 0; ids.length < max; pageNo += 1) {
        const result = await fetchPage(pageNo, pageSize);
        result.content.forEach((row) => ids.push(row.question.id));
        if (result.content.length < pageSize) break;
    }
    return ids.slice(0, max);
};

const post = async <T>(path: string, instituteId: string, body: unknown): Promise<T> => {
    const { data } = await authenticatedAxiosInstance.post<T>(`${LIBRARY_BASE}${path}`, body, {
        params: { instituteId },
    });
    return data;
};

export const createLibraryNode = (
    instituteId: string,
    body: { name: string; description?: string; parent_id?: string | null }
) => post<LibraryNode>('/nodes', instituteId, body);

export const updateLibraryNode = async (
    instituteId: string,
    nodeId: string,
    body: { name?: string; description?: string }
) => {
    const { data } = await authenticatedAxiosInstance.put<string>(`${LIBRARY_BASE}/nodes`, body, {
        params: { instituteId, nodeId },
    });
    return data;
};

export const moveLibraryNode = (instituteId: string, nodeId: string, parentId: string | null) =>
    post<string>('/nodes/move', instituteId, { node_id: nodeId, parent_id: parentId });

export const reorderLibraryNodes = (
    instituteId: string,
    parentId: string | null,
    orderedNodeIds: string[]
) =>
    post<string>('/nodes/reorder', instituteId, {
        parent_id: parentId,
        ordered_node_ids: orderedNodeIds,
    });

export const deleteLibraryNode = async (instituteId: string, nodeId: string) => {
    const { data } = await authenticatedAxiosInstance.delete<LibraryActionResult>(
        `${LIBRARY_BASE}/nodes`,
        { params: { instituteId, nodeId } }
    );
    return data;
};

export const assignLibraryQuestions = (
    instituteId: string,
    body: {
        question_ids: string[];
        node_ids: string[];
        mode?: 'ADD' | 'MOVE';
        from_node_id?: string | null;
    }
) => post<LibraryActionResult>('/questions/assign', instituteId, body);

export const removeLibraryQuestions = (
    instituteId: string,
    body: { question_ids: string[]; node_id: string }
) => post<LibraryActionResult>('/questions/remove', instituteId, body);

export const editLibraryQuestion = (instituteId: string, question: unknown) =>
    post<LibraryEditResult>('/questions/edit', instituteId, question);

export const addPaperToLibraryNode = (
    instituteId: string,
    body: { question_paper_id: string; node_id: string }
) => post<LibraryActionResult>('/papers/add-to-node', instituteId, body);

export const removeLibraryPaper = (
    instituteId: string,
    body: { question_paper_id: string; node_id: string }
) => post<LibraryActionResult>('/papers/remove', instituteId, body);

export const fetchLibraryPapers = async (instituteId: string, nodeId?: string) => {
    const { data } = await authenticatedAxiosInstance.get<LibraryPaper[]>(
        `${LIBRARY_BASE}/papers`,
        {
            params: { instituteId, nodeId },
        }
    );
    return data;
};

/**
 * Copies picked questions, or one whole paper, into the caller's institute. A test links
 * to the returned copies, never to the library rows, so editing them stays in that test.
 */
export const copyLibraryQuestions = (
    instituteId: string,
    body: {
        question_ids?: string[];
        question_paper_id?: string;
        exclude_question_ids?: string[];
    }
) => post<LibraryCopyResult>('/questions/copy', instituteId, body);

/** Random questions per difficulty. Reads only: adding them still goes through the copy call. */
export const randomPickLibraryQuestions = (instituteId: string, body: LibraryRandomPickBody) =>
    post<LibraryRandomPickResult>('/questions/random-pick', instituteId, body);

/** One of this institute's copies. Its test may not have been saved yet. */
export const fetchLibraryCopy = async (instituteId: string, questionId: string) => {
    const { data } = await authenticatedAxiosInstance.get<QuestionResponse>(
        `${LIBRARY_BASE}/copies`,
        { params: { instituteId, questionId } }
    );
    return data;
};

/** Saves an edit to one of this institute's copies. The server refuses anything else. */
export const editLibraryCopy = (instituteId: string, question: unknown) =>
    post<boolean>('/copies/edit', instituteId, question);

export const fetchLibrarySubjectTags = async (instituteId: string) => {
    const { data } = await authenticatedAxiosInstance.get<LibrarySubjectTag[]>(
        `${LIBRARY_BASE}/subject-tags`,
        { params: { instituteId } }
    );
    return data;
};

export const importLibrarySubjectTags = (
    instituteId: string,
    body: { tag_ids: string[]; parent_id?: string | null }
) => post<LibraryActionResult>('/subject-tags/import', instituteId, body);

/** Concept / past-paper / source tags in use under a topic, or across all the caller sees. */
export const fetchLibraryTags = async (instituteId: string, nodeId?: string) => {
    const { data } = await authenticatedAxiosInstance.get<LibraryTag[]>(`${LIBRARY_BASE}/tags`, {
        params: { instituteId, nodeId },
    });
    return data;
};

export const addLibraryTag = (
    instituteId: string,
    body: { question_ids: string[]; kind: LibraryTagKind; name: string }
) => post<LibraryActionResult>('/tags/add', instituteId, body);

export const removeLibraryTag = (
    instituteId: string,
    body: { question_ids: string[]; tag_id: string }
) => post<LibraryActionResult>('/tags/remove', instituteId, body);

/** Renames a library tag everywhere; a name another tag already has merges the two. */
export const renameLibraryTag = (instituteId: string, body: { tag_id: string; name: string }) =>
    post<LibraryActionResult>('/tags/rename', instituteId, body);

/** Takes a library tag off every question. */
export const deleteLibraryTag = (instituteId: string, body: { tag_id: string }) =>
    post<LibraryActionResult>('/tags/delete', instituteId, body);

export interface LibraryAutoTagResult {
    /** Every question this batch looked at: send them all back as exclude_question_ids. */
    attempted_ids: string[];
    tagged: number;
    /** Untagged questions left under the topic, not counting the ones tried. */
    remaining: number;
    tags: string[];
}

/** One batch of AI concept tags under a topic. limit 0 only counts what is left. Owner only. */
export const autoTagLibrary = (
    instituteId: string,
    body: { node_id: string; exclude_question_ids?: string[]; limit?: number }
) => post<LibraryAutoTagResult>('/tags/auto', instituteId, body);

export interface LibraryImportResult {
    created: number;
    nodes_created: number;
    /** "Item 3: ..." for each question that could not be saved (1-based, request order). */
    errors: string[];
}

/**
 * New questions saved straight into the library, each under its topic. path names topics
 * below parent_id; missing ones are created. Owner only. At most 500 items per call.
 */
export const importLibraryQuestions = (
    instituteId: string,
    body: {
        parent_id?: string | null;
        items: {
            path: string[];
            question: unknown;
            difficulty: string;
            tags: { kind: LibraryTagKind; name: string }[];
        }[];
    }
) => post<LibraryImportResult>('/questions/import', instituteId, body);

export const setLibraryDifficulty = (
    instituteId: string,
    body: { question_ids: string[]; difficulty: string }
) => post<LibraryActionResult>('/questions/difficulty', instituteId, body);

export const fetchLibraryAccess = async (instituteId: string, nodeId: string) => {
    const { data } = await authenticatedAxiosInstance.get<LibraryAccess[]>(
        `${LIBRARY_BASE}/hidden`,
        { params: { instituteId, nodeId } }
    );
    return data;
};

/** Hides a topic, with everything below it, from another institute (by its id). */
export const hideLibraryTopic = (
    instituteId: string,
    body: { node_id: string; institute_id: string }
) => post<LibraryAccess>('/hidden', instituteId, body);

/** Shows a hidden topic to that institute again. */
export const showLibraryTopic = (
    instituteId: string,
    body: { node_id: string; institute_id: string }
) => post<LibraryActionResult>('/hidden/remove', instituteId, body);

// ------------------------------------------------------------------ hooks

export const useLibraryTags = (instituteId: string | undefined, nodeId?: string) =>
    useQuery({
        queryKey: [LIBRARY_LABELS_KEY, instituteId, nodeId],
        queryFn: () => fetchLibraryTags(instituteId as string, nodeId),
        enabled: !!instituteId,
        staleTime: 30 * 1000,
    });

export const useLibraryAccess = (instituteId: string | undefined, nodeId: string | undefined) =>
    useQuery({
        queryKey: [LIBRARY_ACCESS_KEY, instituteId, nodeId],
        queryFn: () => fetchLibraryAccess(instituteId as string, nodeId as string),
        enabled: !!instituteId && !!nodeId,
    });

/** Courses and the topics right inside them. Boards and classes fit in this, chapters do not. */
export const TREE_OUTLINE_LEVELS = 2;
const TREE_STALE = 30 * 1000;

/**
 * The courses whose topics are loaded. Shared by the page, its tabs and every topic picker, so
 * a course opened in one is there in the others.
 */
export const useOpenCourses = create<{ ids: string[]; add: (ids: string[]) => void }>((set) => ({
    ids: [],
    add: (ids) =>
        set((state) => {
            const fresh = ids.filter((id, i) => !state.ids.includes(id) && ids.indexOf(id) === i);
            return fresh.length ? { ids: [...state.ids, ...fresh] } : state;
        }),
}));

/** The top-level topic above a loaded one, or itself. */
export const courseIdOf = (nodeId: string, nodes: LibraryNode[]): string | undefined =>
    nodeTrail(nodeId, nodes)[0]?.id;

/** True when the topic has topics below it that are not loaded yet. */
export const isPartlyLoaded = (nodeId: string, nodes: LibraryNode[]): boolean => {
    const node = nodes.find((other) => other.id === nodeId);
    return !!node?.child_count && !nodes.some((other) => other.parent_id === nodeId);
};

/** A loaded course replaces its own topics in the outline, so a deleted topic does not linger. */
export const mergeTree = (outline: LibraryNode[], courses: LibraryNode[][]): LibraryNode[] => {
    if (courses.length === 0) return outline;
    const known = new Map(outline.map((node) => [node.id, node]));
    const topOf = (node: LibraryNode): string => {
        const parent = node.parent_id ? known.get(node.parent_id) : undefined;
        return parent ? topOf(parent) : node.id;
    };
    const loaded = new Map<string, LibraryNode[]>();
    courses.forEach((nodes) => {
        const top = nodes.find((node) => !node.parent_id);
        if (top && known.has(top.id)) loaded.set(top.id, nodes);
    });
    return [
        ...outline.filter((node) => !loaded.has(topOf(node))),
        ...Array.from(loaded.values()).flat(),
    ];
};

/**
 * The topic tree, loaded in parts: the outline first, then a course when somebody opens it.
 * data.nodes holds what is loaded so far. openCourses takes ids of any topics in it.
 */
export const useLibraryTree = (instituteId: string | undefined) => {
    const openIds = useOpenCourses((state) => state.ids);
    const add = useOpenCourses((state) => state.add);
    const outline = useQuery({
        queryKey: [LIBRARY_TREE_KEY, instituteId, 'OUTLINE'],
        queryFn: () => fetchLibraryTree(instituteId as string, { levels: TREE_OUTLINE_LEVELS }),
        enabled: !!instituteId,
        staleTime: TREE_STALE,
    });
    const courses = useQueries({
        queries: openIds.map((id) => ({
            queryKey: [LIBRARY_TREE_KEY, instituteId, id],
            queryFn: () => fetchLibraryTree(instituteId as string, { under: id }),
            enabled: !!instituteId,
            staleTime: TREE_STALE,
        })),
    });
    const version = courses.map((course) => course.dataUpdatedAt).join();
    const data = useMemo(
        () =>
            outline.data && {
                ...outline.data,
                nodes: mergeTree(
                    outline.data.nodes,
                    courses.flatMap((course) => (course.data ? [course.data.nodes] : []))
                ),
            },
        // eslint-disable-next-line react-hooks/exhaustive-deps -- courses is a new array every render
        [outline.data, version]
    );
    const nodes = data?.nodes;
    const openCourses = useCallback(
        (nodeIds: string[]) =>
            add(nodeIds.flatMap((id) => (nodes ? courseIdOf(id, nodes) ?? [] : []))),
        [add, nodes]
    );
    return {
        data,
        isLoading: outline.isLoading,
        isLoadingCourse: courses.some((course) => course.isLoading),
        isError: outline.isError || courses.some((course) => course.isError),
        error: outline.error ?? courses.find((course) => course.error)?.error ?? null,
        refetch: () => {
            void outline.refetch();
            courses.filter((course) => course.isError).forEach((course) => void course.refetch());
        },
        openCourses,
    };
};

/** Topics matching the words, found on the server because most of the tree is not loaded. */
export const useTopicSearch = (query: string) => {
    const instituteId = getInstituteId() ?? '';
    const [applied, setApplied] = useState('');
    useEffect(() => {
        const timer = window.setTimeout(() => setApplied(query.trim()), 300);
        return () => window.clearTimeout(timer);
    }, [query]);
    return useQuery({
        queryKey: [LIBRARY_TREE_KEY, instituteId, 'SEARCH', applied],
        queryFn: () => searchLibraryTopics(instituteId, applied),
        enabled: !!instituteId && applied.length > 1,
        placeholderData: (previous) => previous,
        staleTime: TREE_STALE,
    });
};

export const useLibraryQuestions = (
    instituteId: string | undefined,
    filters: LibraryFilters,
    pageNo: number,
    pageSize: number
) =>
    useQuery({
        queryKey: [LIBRARY_QUESTIONS_KEY, instituteId, filters, pageNo, pageSize],
        queryFn: () => fetchLibraryQuestions(instituteId as string, filters, pageNo, pageSize),
        enabled: !!instituteId,
        placeholderData: (previous) => previous,
    });

export const useLibraryFacets = (
    instituteId: string | undefined,
    filters: LibraryFilters,
    scopeNodeId?: string | null
) =>
    useQuery({
        queryKey: [LIBRARY_FACETS_KEY, instituteId, filters, scopeNodeId ?? null],
        queryFn: () => fetchLibraryFacets(instituteId as string, filters, scopeNodeId),
        enabled: !!instituteId,
        placeholderData: (previous) => previous,
        staleTime: 30 * 1000,
    });

export const useLibraryPapers = (instituteId: string | undefined, nodeId?: string) =>
    useQuery({
        queryKey: [LIBRARY_PAPERS_KEY, instituteId, nodeId],
        queryFn: () => fetchLibraryPapers(instituteId as string, nodeId),
        enabled: !!instituteId,
    });

/** How many questions random pick can offer per difficulty. */
export const useLibraryAvailability = (
    instituteId: string | undefined,
    body: LibraryRandomPickBody
) =>
    useQuery({
        queryKey: [LIBRARY_AVAILABILITY_KEY, instituteId, body],
        queryFn: () => randomPickLibraryQuestions(instituteId as string, body),
        enabled: !!instituteId,
    });

export const useLibrarySubjectTags = (instituteId: string | undefined, enabled: boolean) =>
    useQuery({
        queryKey: [LIBRARY_TAGS_KEY, instituteId],
        queryFn: () => fetchLibrarySubjectTags(instituteId as string),
        enabled: !!instituteId && enabled,
    });

/** Any write: refresh the tree counts and the question list. */
export const useLibraryMutation = <TArgs, TResult>(fn: (args: TArgs) => Promise<TResult>) => {
    const queryClient = useQueryClient();
    return useMutation({
        mutationFn: fn,
        onSuccess: () => {
            queryClient.invalidateQueries({ queryKey: [LIBRARY_TREE_KEY] });
            queryClient.invalidateQueries({ queryKey: [LIBRARY_QUESTIONS_KEY] });
            queryClient.invalidateQueries({ queryKey: [LIBRARY_FACETS_KEY] });
        },
    });
};

/** Refresh the tree counts and the question list after a write. */
export const useLibraryRefresh = () => {
    const queryClient = useQueryClient();
    return () => {
        queryClient.invalidateQueries({ queryKey: [LIBRARY_TREE_KEY] });
        queryClient.invalidateQueries({ queryKey: [LIBRARY_QUESTIONS_KEY] });
        queryClient.invalidateQueries({ queryKey: [LIBRARY_FACETS_KEY] });
        queryClient.invalidateQueries({ queryKey: [LIBRARY_PAPERS_KEY] });
        queryClient.invalidateQueries({ queryKey: [LIBRARY_LABELS_KEY] });
        queryClient.invalidateQueries({ queryKey: [LIBRARY_ACCESS_KEY] });
    };
};

/** "UPSC › Prelims GS › Polity" as a list of nodes, top first. */
export const nodeTrail = (nodeId: string | null, nodes: LibraryNode[]): LibraryNode[] => {
    if (!nodeId) return [];
    const byId = new Map(nodes.map((node) => [node.id, node]));
    const trail: LibraryNode[] = [];
    const seen = new Set<string>();
    let current = byId.get(nodeId);
    while (current && !seen.has(current.id)) {
        seen.add(current.id);
        trail.unshift(current);
        current = current.parent_id ? byId.get(current.parent_id) : undefined;
    }
    return trail;
};

/** Server message for a failed call, so the admin sees "Topic not found" instead of a 500. */
export const libraryErrorMessage = (error: unknown, fallback: string): string => {
    const response = (error as { response?: { data?: { ex?: string; message?: string } } })
        ?.response?.data;
    const detail = response?.ex || response?.message;
    return typeof detail === 'string' && detail ? detail : fallback;
};
