import { useMemo } from 'react';
import { useQuery } from '@tanstack/react-query';
import { AxiosError } from 'axios';
import { toast } from 'sonner';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { CONTENT_SCOPE_ME } from '@/constants/urls';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { getBackendErrorBody } from '@/lib/report-api-error';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import {
    CONTENT_SCOPE_OFF,
    lectureScopeTag,
    normalizeContentScope,
    resolveLectureAccess,
} from '@/lib/content-scope';
import type { ContentScope, LectureAccess, LectureScopeTag } from '@/lib/content-scope';

/**
 * Branch lectures — the one place the admin app learns whether the institute
 * uses them and what the signed-in user may edit. Rules live in
 * `@/lib/content-scope`; this file only fetches and caches the answer.
 *
 * If the call fails for any reason the scope is CONTENT_SCOPE_OFF, so every
 * screen looks and behaves exactly as it did before this feature.
 */

/** Latest answer per institute, for code that is not a React component (the 403 handler). */
const latestScopeByInstitute = new Map<string, ContentScope>();

export const contentScopeQueryKey = (instituteId: string) => ['CONTENT_SCOPE_ME', instituteId];

export async function fetchContentScope(instituteId: string): Promise<ContentScope> {
    const response = await authenticatedAxiosInstance.get(CONTENT_SCOPE_ME, {
        params: { instituteId },
    });
    const scope = normalizeContentScope(response.data);
    latestScopeByInstitute.set(instituteId, scope);
    return scope;
}

/** Cached per institute. Returns CONTENT_SCOPE_OFF while loading and on any failure. */
export function useContentScope(): ContentScope {
    const instituteId = getCurrentInstituteId() || '';
    const { data } = useQuery({
        queryKey: contentScopeQueryKey(instituteId),
        queryFn: () => fetchContentScope(instituteId),
        enabled: !!instituteId,
        staleTime: 5 * 60 * 1000,
        retry: false,
        refetchOnWindowFocus: false,
    });
    return data ?? CONTENT_SCOPE_OFF;
}

export interface LectureScopeView {
    scope: ContentScope;
    /** True only when the setting is on AND this user is limited to their own batches. */
    restricted: boolean;
    /** Access + tag for one lecture, from its `chapter_in_package_sessions`. */
    resolve: (lectureBatchIds: readonly string[] | null | undefined) => {
        access: LectureAccess;
        tag: LectureScopeTag | null;
    };
}

/**
 * What a course screen needs to draw its lectures. `currentBatchId` is the
 * batch (package session) the screen is showing.
 */
export function useLectureScope(input: {
    courseId: string;
    currentBatchId?: string | null;
}): LectureScopeView {
    const scope = useContentScope();
    const batches = useInstituteDetailsStore((s) => s.instituteDetails?.batches_for_sessions);
    const { courseId, currentBatchId } = input;

    return useMemo(() => {
        const courseBatchIds = scope.enabled
            ? (batches ?? []).filter((b) => b.package_dto?.id === courseId).map((b) => b.id)
            : [];
        return {
            scope,
            restricted: scope.enabled && scope.restricted,
            resolve: (lectureBatchIds) => ({
                access: resolveLectureAccess(scope, lectureBatchIds),
                tag: lectureScopeTag({ scope, lectureBatchIds, currentBatchId, courseBatchIds }),
            }),
        };
    }, [scope, batches, courseId, currentBatchId]);
}

// ---- Refusals -------------------------------------------------------------
// When the server refuses a content change (403) it says why in plain words,
// e.g. "This lecture is shared by other batches. You can add your own lecture
// instead." Content is written from dozens of places (one per slide type), so
// the message is shown from here rather than from each of them. It only acts
// for a user the server told us is restricted; nobody else is affected.

const REFUSAL_TOAST_ID = 'content-scope-refusal';
const refusedErrors = new WeakSet<object>();

/** True when `error` (or its `cause`) was already shown to the user as a content refusal. */
export function wasContentScopeRefusal(error: unknown): boolean {
    if (!error || typeof error !== 'object') return false;
    if (refusedErrors.has(error)) return true;
    const cause = (error as { cause?: unknown }).cause;
    return !!cause && typeof cause === 'object' && refusedErrors.has(cause);
}

/** The server's sentence for a refused content change, or undefined when `error` is not one. */
export function contentScopeRefusalMessage(
    error: unknown,
    scope: ContentScope
): string | undefined {
    if (!scope.enabled || !scope.restricted) return undefined;
    if (!(error instanceof AxiosError) || error.response?.status !== 403) return undefined;
    const method = (error.config?.method ?? '').toLowerCase();
    if (method === 'get' || method === 'head' || method === 'options') return undefined;
    if (!(error.config?.url ?? '').includes('/admin-core-service/')) return undefined;
    const body = getBackendErrorBody(error);
    const message = body?.message || body?.ex;
    return typeof message === 'string' && message.trim() ? message.trim() : undefined;
}

authenticatedAxiosInstance.interceptors.response.use(undefined, (error: unknown) => {
    try {
        const scope =
            latestScopeByInstitute.get(getCurrentInstituteId() || '') ?? CONTENT_SCOPE_OFF;
        const message = contentScopeRefusalMessage(error, scope);
        if (message) {
            toast.error(message, { id: REFUSAL_TOAST_ID, className: 'error-toast' });
            refusedErrors.add(error as object);
        }
    } catch {
        // Showing the reason must never change how the failure is handled.
    }
    return Promise.reject(error);
});
