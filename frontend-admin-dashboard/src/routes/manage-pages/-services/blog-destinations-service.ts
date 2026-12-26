import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import {
    BASE_URL,
    CATALOGUE_BLOG_DESTINATION,
    CATALOGUE_BLOG_DESTINATION_REBUILD,
    CATALOGUE_BLOG_DESTINATIONS,
} from '@/constants/urls';

/**
 * External websites that show the institute's blog (a product or brand site, a
 * client's own site). Each reads a feed of published posts when it builds and
 * is rebuilt through its deploy hook about a minute after a live post changes.
 * The hook and secret are write-only: the server returns only whether they are
 * set and the hook's host.
 */

export type BlogDestinationStatus = 'ACTIVE' | 'PAUSED';
export type BlogDestinationResult = 'OK' | 'FAILED' | 'BLOCKED';

export interface BlogDestination {
    id: string;
    institute_id: string;
    name: string;
    blog_url: string;
    feed_path: string;
    has_hook: boolean;
    hook_host?: string | null;
    has_secret: boolean;
    categories: string[];
    status: BlogDestinationStatus;
    pending: boolean;
    pending_since?: string | null;
    last_synced_at?: string | null;
    last_triggered_at?: string | null;
    last_result?: BlogDestinationResult | null;
    last_http_status?: number | null;
    last_error?: string | null;
    consecutive_failures?: number | null;
    created_at?: string | null;
    updated_at?: string | null;
}

/**
 * On edit an undefined field is left as is. hook_url / hook_secret: undefined
 * keeps the stored value, '' removes it.
 */
export interface BlogDestinationInput {
    name?: string;
    blog_url?: string;
    hook_url?: string;
    hook_secret?: string;
    categories?: string[];
    status?: BlogDestinationStatus;
}

/** The full feed address the website reads when it builds. */
export const blogFeedUrl = (destination: Pick<BlogDestination, 'feed_path'>) => `${BASE_URL}${destination.feed_path}`;

export const listBlogDestinations = async (instituteId: string): Promise<BlogDestination[]> => {
    const res = await authenticatedAxiosInstance.get<BlogDestination[]>(CATALOGUE_BLOG_DESTINATIONS(instituteId));
    return res.data;
};

export const createBlogDestination = async (
    instituteId: string,
    input: BlogDestinationInput
): Promise<BlogDestination> => {
    const res = await authenticatedAxiosInstance.post<BlogDestination>(CATALOGUE_BLOG_DESTINATIONS(instituteId), input);
    return res.data;
};

export const updateBlogDestination = async (
    instituteId: string,
    destinationId: string,
    input: BlogDestinationInput
): Promise<BlogDestination> => {
    const res = await authenticatedAxiosInstance.put<BlogDestination>(
        CATALOGUE_BLOG_DESTINATION(instituteId, destinationId),
        input
    );
    return res.data;
};

export const deleteBlogDestination = async (instituteId: string, destinationId: string): Promise<void> => {
    await authenticatedAxiosInstance.delete(CATALOGUE_BLOG_DESTINATION(instituteId, destinationId));
};

export const rebuildBlogDestination = async (instituteId: string, destinationId: string): Promise<BlogDestination> => {
    const res = await authenticatedAxiosInstance.post<BlogDestination>(
        CATALOGUE_BLOG_DESTINATION_REBUILD(instituteId, destinationId)
    );
    return res.data;
};
