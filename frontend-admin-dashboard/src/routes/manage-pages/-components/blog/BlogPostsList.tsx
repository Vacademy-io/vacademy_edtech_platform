import { useEffect, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Plus, PencilSimple, Trash, DotsThreeVertical, ArrowSquareOut } from '@phosphor-icons/react';
import { AiMark } from '@/components/design-system/ai-mark';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { MyButton } from '@/components/design-system/button';
import { StatusChip } from '@/components/design-system/status-chips';
import { useToast } from '@/hooks/use-toast';
import {
    AlertDialog,
    AlertDialogAction,
    AlertDialogCancel,
    AlertDialogContent,
    AlertDialogDescription,
    AlertDialogFooter,
    AlertDialogHeader,
    AlertDialogTitle,
} from '@/components/ui/alert-dialog';
import {
    DropdownMenu,
    DropdownMenuContent,
    DropdownMenuItem,
    DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import { useCataloguePermissions } from '../../-hooks/use-catalogue-permissions';
import {
    archiveBlogPost,
    deleteBlogPost,
    listBlogPosts,
    publishBlogPost,
    unpublishBlogPost,
    type BlogPost,
    type BlogPostStatus,
} from '../../-services/blog-service';
import { Link } from '@tanstack/react-router';
import { useBlogManagerStore } from '../../-stores/blog-manager-store';
import { SearchField } from '@/components/design-system/search-field';
import { cn } from '@/lib/utils';
import { EmptyState } from '@/components/design-system/empty-state';
import { MyPagination } from '@/components/design-system/pagination';
import { PageHeader } from '@/components/design-system/page-header';
import { Segmented } from '@/components/design-system/segmented';
import { formatDate as writeDate } from '@/lib/formatters';

/**
 * Website Builder → Blog: every post of the institute, any status.
 *
 * Posts are rows, not page JSON, so this list is where an article's lifecycle
 * lives — draft, publish, unpublish, archive, delete — independently of any
 * site's draft/publish cycle. A post an AI app wrote over MCP arrives here as a
 * DRAFT (marked with its source) and goes live only when someone presses
 * Publish in this list or in the editor.
 */

const STATUS_FILTERS: Array<{ key: BlogPostStatus | 'ALL'; label: string }> = [
    { key: 'ALL', label: 'All' },
    { key: 'PUBLISHED', label: 'Published' },
    { key: 'DRAFT', label: 'Drafts' },
    { key: 'ARCHIVED', label: 'Archived' },
];

const statusChip = (status: BlogPostStatus) => {
    if (status === 'PUBLISHED') return <StatusChip text="Published" textSize="text-xs" status="SUCCESS" />;
    if (status === 'ARCHIVED') return <StatusChip text="Archived" textSize="text-xs" status="INFO" showIcon={false} />;
    return <StatusChip text="Draft" textSize="text-xs" status="WARNING" showIcon={false} />;
};

const formatDate = (iso?: string | null) => {
    if (!iso) return '—';
    const d = new Date(iso);
    return Number.isNaN(d.getTime()) ? '—' : writeDate(d);
};

const RowSkeleton = () => (
    <div className="grid animate-pulse grid-cols-[1fr_auto] items-center gap-4 px-5 py-4">
        <div className="space-y-2">
            <div className="h-4 w-1/2 rounded bg-neutral-100" />
            <div className="h-3 w-1/3 rounded bg-neutral-100" />
        </div>
        <div className="h-8 w-24 rounded bg-neutral-100" />
    </div>
);

interface BlogPostsListProps {
    /** 'new' opens a blank editor; any other id edits that post. */
    onOpenPost: (postId: string) => void;
}

export const BlogPostsList = ({ onOpenPost }: BlogPostsListProps) => {
    const instituteId = getCurrentInstituteId();
    const { toast } = useToast();
    const queryClient = useQueryClient();
    const { canWrite, canDelete, canPublish } = useCataloguePermissions();
    const [status, setStatus] = useState<BlogPostStatus | 'ALL'>('ALL');
    const [q, setQ] = useState('');
    const [debouncedQ, setDebouncedQ] = useState('');
    const [page, setPage] = useState(0);
    const [deleteTarget, setDeleteTarget] = useState<BlogPost | null>(null);

    useEffect(() => {
        const handle = setTimeout(() => setDebouncedQ(q.trim()), 300);
        return () => clearTimeout(handle);
    }, [q]);

    const { data, isLoading, isFetching } = useQuery({
        queryKey: ['catalogue-blog-posts', instituteId, status, debouncedQ, page],
        queryFn: () => listBlogPosts(instituteId!, { status, q: debouncedQ, page, size: 20 }),
        enabled: !!instituteId,
        placeholderData: (prev) => prev,
    });

    const invalidate = () => queryClient.invalidateQueries({ queryKey: ['catalogue-blog-posts', instituteId] });

    const statusMutation = useMutation({
        mutationFn: ({ id, action }: { id: string; action: 'publish' | 'unpublish' | 'archive' }) =>
            action === 'publish'
                ? publishBlogPost(instituteId!, id)
                : action === 'unpublish'
                  ? unpublishBlogPost(instituteId!, id)
                  : archiveBlogPost(instituteId!, id),
        onSuccess: (_post, { action }) => {
            toast({
                title: action === 'publish' ? 'Published' : action === 'unpublish' ? 'Moved to drafts' : 'Archived',
                description:
                    action === 'publish' ? 'The post is live on every site with a Blog section.' : undefined,
            });
            invalidate();
        },
        onError: () => toast({ title: 'Error', description: 'The post could not be updated', variant: 'destructive' }),
    });

    const deleteMutation = useMutation({
        mutationFn: (id: string) => deleteBlogPost(instituteId!, id),
        onSuccess: () => {
            toast({ title: 'Deleted', description: 'The post was deleted' });
            invalidate();
        },
        onError: () => toast({ title: 'Error', description: 'The post could not be deleted', variant: 'destructive' }),
    });

    if (!instituteId) return <div className="p-6 text-neutral-500">No institute selected</div>;

    const posts = data?.content ?? [];
    const totalPages = data?.total_pages ?? 0;

    return (
        <div className="flex flex-col gap-6 p-6 lg:p-8">
            <PageHeader
                className="pe-10"
                title="Blog"
                description="Articles shown by the Blog section of your websites. Publishing a post never republishes the site."
                actions={
                    <>
                        {canPublish && (
                            <MyButton asChild buttonType="text" scale="medium">
                                <Link
                                    to="/manage-pages/blog-engine"
                                    onClick={() => useBlogManagerStore.getState().close()}
                                >
                                    Blog engine and websites
                                </Link>
                            </MyButton>
                        )}
                        {canWrite && (
                            <MyButton
                                buttonType="primary"
                                scale="medium"
                                onClick={() => onOpenPost('new')}
                            >
                                <Plus className="size-4" /> New post
                            </MyButton>
                        )}
                    </>
                }
            />

            <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
                <Segmented
                    size="small"
                    value={status}
                    onChange={(value) => {
                        setStatus(value);
                        setPage(0);
                    }}
                    options={STATUS_FILTERS.map((f) => ({ value: f.key, label: f.label }))}
                />
                <SearchField
                    value={q}
                    onChange={(e) => {
                            setQ(e.target.value);
                            setPage(0);
                        }}
                    placeholder="Search title, slug or category"
                />
            </div>

            {isLoading ? (
                <div className="divide-y divide-neutral-100 rounded-lg border border-neutral-200 bg-white">
                    <RowSkeleton />
                    <RowSkeleton />
                    <RowSkeleton />
                </div>
            ) : posts.length === 0 ? (
                <EmptyState
                    title={
                        debouncedQ || status !== 'ALL' ? 'No posts match this filter' : 'No posts yet'
                    }
                    description="Write your first article, then drop a Blog section on any website page to show it."
                    action={
                        canWrite &&
                        !debouncedQ &&
                        status === 'ALL' && (
                            <MyButton
                                buttonType="secondary"
                                scale="medium"
                                onClick={() => onOpenPost('new')}
                            >
                                <Plus className="size-4" /> New post
                            </MyButton>
                        )
                    }
                />
            ) : (
                <div
                    className={cn(
                        'divide-y divide-neutral-100 rounded-lg border border-neutral-200 bg-white',
                        isFetching && 'opacity-70'
                    )}
                >
                    {posts.map((post) => (
                        <div
                            key={post.id}
                            className="grid grid-cols-[1fr_auto] items-center gap-4 px-5 py-4"
                        >
                            <button
                                type="button"
                                className="min-w-0 text-left"
                                onClick={() =>
                                    onOpenPost(post.id)
                                }
                            >
                                <div className="flex flex-wrap items-center gap-2">
                                    <span className="truncate text-sm font-semibold text-neutral-800">{post.title}</span>
                                    {statusChip(post.status)}
                                    {post.source === 'MCP' && (
                                        <span
                                            className="inline-flex items-center gap-1 rounded-full bg-neutral-100 px-2 py-0.5 text-caption font-medium text-neutral-700"
                                            title="Written by an AI app connected over MCP"
                                        >
                                            <AiMark className="size-3" /> AI app
                                        </span>
                                    )}
                                </div>
                                <div className="mt-1 flex flex-wrap items-center gap-x-3 gap-y-0.5 text-xs text-neutral-500">
                                    <span className="font-mono">/{post.slug}</span>
                                    {post.category && <span>{post.category}</span>}
                                    {post.author_name && <span>by {post.author_name}</span>}
                                    <span>
                                        {post.status === 'PUBLISHED'
                                            ? `Published ${formatDate(post.published_at)}`
                                            : `Edited ${formatDate(post.updated_at)}`}
                                    </span>
                                </div>
                            </button>
                            <div className="flex items-center gap-2">
                                {canPublish && post.status !== 'PUBLISHED' && (
                                    <MyButton
                                        buttonType="primary"
                                        scale="small"
                                        disable={statusMutation.isPending}
                                        onClick={() => statusMutation.mutate({ id: post.id, action: 'publish' })}
                                    >
                                        Publish
                                    </MyButton>
                                )}
                                {canPublish && post.status === 'PUBLISHED' && (
                                    <MyButton
                                        buttonType="secondary"
                                        scale="small"
                                        disable={statusMutation.isPending}
                                        onClick={() => statusMutation.mutate({ id: post.id, action: 'unpublish' })}
                                    >
                                        Unpublish
                                    </MyButton>
                                )}
                                <DropdownMenu>
                                    <DropdownMenuTrigger asChild>
                                        <button
                                            type="button"
                                            className="flex size-8 items-center justify-center rounded-md text-neutral-500 hover:bg-neutral-100 hover:text-neutral-900"
                                            aria-label="More actions"
                                        >
                                            <DotsThreeVertical className="size-5" />
                                        </button>
                                    </DropdownMenuTrigger>
                                    <DropdownMenuContent align="end">
                                        <DropdownMenuItem
                                            onClick={() =>
                                                onOpenPost(post.id)
                                            }
                                        >
                                            <PencilSimple className="size-4" /> Edit
                                        </DropdownMenuItem>
                                        {canPublish && post.status !== 'ARCHIVED' && (
                                            <DropdownMenuItem
                                                onClick={() => statusMutation.mutate({ id: post.id, action: 'archive' })}
                                            >
                                                <ArrowSquareOut className="size-4" /> Archive
                                            </DropdownMenuItem>
                                        )}
                                        {canDelete && (
                                            <DropdownMenuItem
                                                className="text-danger-600 focus:text-danger-600"
                                                onClick={() => setDeleteTarget(post)}
                                            >
                                                <Trash className="size-4" /> Delete
                                            </DropdownMenuItem>
                                        )}
                                    </DropdownMenuContent>
                                </DropdownMenu>
                            </div>
                        </div>
                    ))}
                </div>
            )}

            {totalPages > 1 && (
                <MyPagination currentPage={page} totalPages={totalPages} onPageChange={setPage} />
            )}

            <AlertDialog open={!!deleteTarget} onOpenChange={(open) => !open && setDeleteTarget(null)}>
                <AlertDialogContent>
                    <AlertDialogHeader>
                        <AlertDialogTitle>Delete this post?</AlertDialogTitle>
                        <AlertDialogDescription>
                            “{deleteTarget?.title}” will be removed permanently. Prefer Archive if you may want it back.
                        </AlertDialogDescription>
                    </AlertDialogHeader>
                    <AlertDialogFooter>
                        <AlertDialogCancel>Cancel</AlertDialogCancel>
                        <AlertDialogAction
                            className="bg-danger-600 text-white hover:bg-danger-700"
                            onClick={() => {
                                if (deleteTarget) deleteMutation.mutate(deleteTarget.id);
                                setDeleteTarget(null);
                            }}
                        >
                            Delete
                        </AlertDialogAction>
                    </AlertDialogFooter>
                </AlertDialogContent>
            </AlertDialog>
        </div>
    );
};
