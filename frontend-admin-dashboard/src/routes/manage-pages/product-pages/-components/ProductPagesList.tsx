import { useQuery, useMutation, keepPreviousData } from '@tanstack/react-query';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { listProductPages, deleteProductPage } from '../-services/product-pages-service';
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
import { useNavigate } from '@tanstack/react-router';
import { useEffect, useState } from 'react';
import { CreateProductPageDialog } from './CreateProductPageDialog';
import { useToast } from '@/hooks/use-toast';
import { MyButton } from '@/components/design-system/button';
import { StatusPill } from '@/components/design-system/status-chips';
import type {
    ProductPageListSort,
    ProductPageListStatus,
    ProductPageSummary,
} from '../-types/product-page-types';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { MyPagination } from '@/components/design-system/pagination';
import { cn } from '@/lib/utils';
import { DotsThreeVertical, Plus, Trash } from '@phosphor-icons/react';
import {
    DropdownMenu,
    DropdownMenuContent,
    DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import { UtmLinkMenuItem } from '@/components/common/utm/utm-link-menu-item';
import { UtmBuilderDialog } from '@/components/common/utm/utm-builder-dialog';
import { useUtmBuilderEnabled } from '@/hooks/use-utm-builder-enabled';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { getLearnerPortalUrl } from '@/lib/learner-portal-url';
import {
    getTerminology,
    getTerminologyPlural,
} from '@/components/common/layout-container/sidebar/utils';
import { ContentTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { EmptyState } from '@/components/design-system/empty-state';
import { PageHeader } from '@/components/design-system/page-header';
import { initialsOf } from '@/components/design-system/initials';
import { Segmented } from '@/components/design-system/segmented';
import { SearchField } from '@/components/design-system/search-field';

const PAGE_SIZE = 12;

const SORT_OPTIONS: { value: ProductPageListSort; label: string }[] = [
    { value: 'LATEST', label: 'Latest' },
    { value: 'OLDEST', label: 'Oldest' },
    { value: 'NAME_ASC', label: 'A to Z' },
    { value: 'NAME_DESC', label: 'Z to A' },
];

const useDebounced = <T,>(value: T, delayMs = 300): T => {
    const [debounced, setDebounced] = useState(value);
    useEffect(() => {
        const id = setTimeout(() => setDebounced(value), delayMs);
        return () => clearTimeout(id);
    }, [value, delayMs]);
    return debounced;
};

const CardSkeleton = () => (
    <div className="animate-pulse overflow-hidden rounded-xl border border-neutral-200 bg-white">
        <div className="h-24 bg-neutral-100" />
        <div className="space-y-2 p-4">
            <div className="h-4 w-2/3 rounded bg-neutral-100" />
            <div className="h-3 w-1/3 rounded bg-neutral-100" />
            <div className="mt-4 flex gap-2">
                <div className="h-8 flex-1 rounded bg-neutral-100" />
                <div className="h-8 w-8 rounded bg-neutral-100" />
            </div>
        </div>
    </div>
);

export const ProductPagesList = () => {
    const instituteId = getCurrentInstituteId();
    const courseLower = getTerminology(ContentTerms.Course, SystemTerms.Course).toLocaleLowerCase();
    const coursesLower = getTerminologyPlural(
        ContentTerms.Course,
        SystemTerms.Course
    ).toLocaleLowerCase();
    const navigate = useNavigate();
    const { toast } = useToast();
    const [isCreateDialogOpen, setIsCreateDialogOpen] = useState(false);
    const [deletingId, setDeletingId] = useState<string | null>(null);
    const [deleteConfirmPage, setDeleteConfirmPage] = useState<ProductPageSummary | null>(null);
    const [utmPage, setUtmPage] = useState<ProductPageSummary | null>(null);
    const [search, setSearch] = useState('');
    const [status, setStatus] = useState<ProductPageListStatus>('ALL');
    const [sort, setSort] = useState<ProductPageListSort>('LATEST');
    const [pageIndex, setPageIndex] = useState(0);
    const debouncedSearch = useDebounced(search.trim(), 300);
    const { instituteDetails } = useInstituteDetailsStore();
    // One action in the ⋮ menu today, so hide the trigger entirely rather than
    // opening an empty popover for institutes that never enabled the builder.
    const { enabled: utmEnabled } = useUtmBuilderEnabled();

    /**
     * Public URL of a product page, on the institute's OWN learner domain.
     * A link built on the shared learner.vacademy.io fallback shows Vacademy
     * branding in the message and in WhatsApp's unfurl — see
     * lib/learner-portal-url.
     */
    const productPageUrl = (page: Pick<ProductPageSummary, 'code'>) =>
        page.code
            ? getLearnerPortalUrl(
                  `/product-pages/${encodeURIComponent(page.code)}?instituteId=${encodeURIComponent(
                      instituteId || ''
                  )}`,
                  instituteDetails?.learner_portal_base_url
              )
            : '';

    const { data, isLoading, isFetching, refetch } = useQuery({
        queryKey: ['productPagesList', instituteId, debouncedSearch, status, sort, pageIndex],
        queryFn: () =>
            listProductPages(instituteId!, {
                search: debouncedSearch,
                status,
                sort,
                page: pageIndex,
                size: PAGE_SIZE,
            }),
        enabled: !!instituteId,
        placeholderData: keepPreviousData,
    });

    const pages = data?.content ?? [];
    const totalPages = data?.total_pages ?? 0;
    const activeCount = data?.active_count ?? 0;
    const draftCount = data?.draft_count ?? 0;
    const hasFilters = !!debouncedSearch || status !== 'ALL';

    // Deleting the last card of the last page leaves that page empty: step back.
    useEffect(() => {
        if (data && data.content.length === 0 && pageIndex > 0 && pageIndex >= data.total_pages) {
            setPageIndex(Math.max(data.total_pages - 1, 0));
        }
    }, [data, pageIndex]);

    const changeStatus = (next: ProductPageListStatus) => {
        setStatus(next);
        setPageIndex(0);
    };

    const deleteMutation = useMutation({
        mutationFn: (id: string) => deleteProductPage(id),
        onSuccess: () => {
            toast({ title: 'Deleted', description: 'The product page is gone.' });
            setDeletingId(null);
            refetch();
        },
        onError: () => {
            toast({ title: 'Error', description: 'Failed to delete product page', variant: 'destructive' });
            setDeletingId(null);
        },
    });

    const confirmDelete = () => {
        if (!deleteConfirmPage) return;
        setDeletingId(deleteConfirmPage.id);
        deleteMutation.mutate(deleteConfirmPage.id);
        setDeleteConfirmPage(null);
    };

    if (!instituteId) return <div className="text-neutral-500">No institute selected</div>;

    return (
        <div className="animate-fadeIn flex flex-col gap-6">
            {/* Page header */}
            <PageHeader title="Product pages" description={<>Sell several {coursesLower} together on one page, with one payment.</>} actions={<MyButton
                    buttonType="primary"
                    scale="medium"
                    onClick={() => setIsCreateDialogOpen(true)}
                >
                    <Plus className="size-4" />
                    New product page
                </MyButton>} />

            {/* Status chips + search + sort */}
            {(isLoading || hasFilters || activeCount + draftCount > 0) && (
                <div className="flex flex-col gap-3 lg:flex-row lg:items-center lg:justify-between">
                    <Segmented<ProductPageListStatus>
                        label="Status"
                        value={status}
                        onChange={changeStatus}
                        options={[
                            { value: 'ALL', label: 'All', count: activeCount + draftCount },
                            { value: 'ACTIVE', label: 'Active', count: activeCount },
                            { value: 'DRAFT', label: 'Draft', count: draftCount },
                        ]}
                    />

                    <div className="flex flex-col gap-2 sm:flex-row sm:items-center">
                        <SearchField
                            value={search}
                            onChange={(e) => {
                                    setSearch(e.target.value);
                                    setPageIndex(0);
                                }}
                            placeholder="Search by name or code"
                            aria-label="Search product pages"
                            onClear={() => {
                                        setSearch('');
                                        setPageIndex(0);
                                    }}
                            clearLabel="Clear search"
                        />
                        <Select
                            value={sort}
                            onValueChange={(value) => {
                                setSort(value as ProductPageListSort);
                                setPageIndex(0);
                            }}
                        >
                            <SelectTrigger className="sm:w-40" aria-label="Sort product pages">
                                <SelectValue />
                            </SelectTrigger>
                            <SelectContent>
                                {SORT_OPTIONS.map((option) => (
                                    <SelectItem key={option.value} value={option.value}>
                                        {option.label}
                                    </SelectItem>
                                ))}
                            </SelectContent>
                        </Select>
                    </div>
                </div>
            )}

            {/* Content */}
            {isLoading ? (
                <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4">
                    {Array.from({ length: 4 }).map((_, i) => (
                        <CardSkeleton key={i} />
                    ))}
                </div>
            ) : pages.length === 0 && hasFilters ? (
                <EmptyState
                    title="No product pages match"
                    description="Try a different search or status."
                    action={<MyButton
                            buttonType="secondary"
                            scale="medium"
                            onClick={() => {
                                setSearch('');
                                setStatus('ALL');
                                setPageIndex(0);
                            }}
                        >
                            Clear filters
                        </MyButton>}
                />
            ) : pages.length === 0 ? (
                <EmptyState
                    title="No product pages yet"
                    description={<>Create a product page to let learners add several {coursesLower} to a cart
                        and pay in one go.</>}
                    action={<MyButton buttonType="secondary" scale="medium" onClick={() => setIsCreateDialogOpen(true)}>
                            <Plus className="size-4" />
                            Create your first product page
                        </MyButton>}
                />
            ) : (
                <div
                    className={cn(
                        'grid gap-4 transition-opacity sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4',
                        isFetching && 'opacity-60'
                    )}
                >
                    {pages.map((page) => {
                        const isActive = page.status === 'ACTIVE';
                        const isDeleting = deletingId === page.id;

                        return (
                            <div
                                key={page.id}
                                className="flex flex-col overflow-hidden rounded-xl border border-neutral-200 bg-white transition-colors hover:border-neutral-300"
                            >
                                <div className="relative flex h-24 items-center justify-center border-b border-neutral-200 bg-neutral-50">
                                    <span
                                        aria-hidden
                                        className="select-none text-display text-neutral-500"
                                    >
                                        {initialsOf(page.name)}
                                    </span>
                                    <StatusPill
                                        tone={isActive ? 'success' : 'neutral'}
                                        className="absolute end-3 top-3"
                                    >
                                        {isActive ? 'Active' : 'Draft'}
                                    </StatusPill>
                                </div>

                                <div className="flex flex-1 flex-col p-4">
                                    <h3 className="break-words text-body font-semibold text-neutral-900">
                                        {page.name}
                                    </h3>

                                    <p className="mt-0.5 text-caption text-neutral-600">
                                        {page.mapping_count > 0 &&
                                            `${page.mapping_count} ${
                                                page.mapping_count !== 1 ? coursesLower : courseLower
                                            } · `}
                                        Code {page.code}
                                    </p>

                                    <div className="mt-auto flex items-center gap-2 pt-4">
                                        <MyButton
                                            scale="small"
                                            buttonType="secondary"
                                            className="flex-1"
                                            onClick={() =>
                                                navigate({
                                                    to: '/manage-pages/product-pages/editor/$productPageId',
                                                    params: { productPageId: page.id },
                                                })
                                            }
                                        >
                                            Edit
                                        </MyButton>

                                        {utmEnabled && (
                                            <DropdownMenu>
                                                <DropdownMenuTrigger asChild>
                                                    <MyButton
                                                        scale="small"
                                                        buttonType="secondary"
                                                        layoutVariant="icon"
                                                        title="More actions"
                                                    >
                                                        <DotsThreeVertical className="size-3.5" />
                                                    </MyButton>
                                                </DropdownMenuTrigger>
                                                <DropdownMenuContent align="end">
                                                    <UtmLinkMenuItem
                                                        hidden={!page.code}
                                                        onSelect={() => setUtmPage(page)}
                                                    />
                                                </DropdownMenuContent>
                                            </DropdownMenu>
                                        )}

                                        <MyButton
                                            scale="small"
                                            buttonType="secondary"
                                            layoutVariant="icon"
                                            disable={isDeleting}
                                            onClick={() => setDeleteConfirmPage(page)}
                                            title="Delete page"
                                        >
                                            {isDeleting ? (
                                                <span className="size-3.5 animate-spin rounded-full border-2 border-neutral-300 border-t-neutral-600" />
                                            ) : (
                                                <Trash className="size-3.5" />
                                            )}
                                        </MyButton>
                                    </div>
                                </div>
                            </div>
                        );
                    })}
                </div>
            )}

            {totalPages > 1 && (
                <MyPagination
                    currentPage={pageIndex}
                    totalPages={totalPages}
                    onPageChange={setPageIndex}
                />
            )}

            <UtmBuilderDialog
                open={!!utmPage}
                onOpenChange={(open) => !open && setUtmPage(null)}
                baseUrl={utmPage ? productPageUrl(utmPage) : ''}
                sourceType="PRODUCT_PAGE"
                entityName={utmPage?.name}
            />

            <CreateProductPageDialog
                open={isCreateDialogOpen}
                onOpenChange={setIsCreateDialogOpen}
                onCreated={(id) => {
                    navigate({
                        to: '/manage-pages/product-pages/editor/$productPageId',
                        params: { productPageId: id },
                    });
                }}
            />

            <AlertDialog
                open={!!deleteConfirmPage}
                onOpenChange={(open) => !open && setDeleteConfirmPage(null)}
            >
                <AlertDialogContent>
                    <AlertDialogHeader>
                        <AlertDialogTitle>Delete &quot;{deleteConfirmPage?.name}&quot;?</AlertDialogTitle>
                        <AlertDialogDescription>
                            This will permanently delete this product page. Learners with the link will no
                            longer be able to access it.
                        </AlertDialogDescription>
                    </AlertDialogHeader>
                    <AlertDialogFooter>
                        <AlertDialogCancel>Cancel</AlertDialogCancel>
                        <AlertDialogAction
                            onClick={confirmDelete}
                            className="bg-danger-600 text-white hover:bg-danger-700"
                        >
                            Delete
                        </AlertDialogAction>
                    </AlertDialogFooter>
                </AlertDialogContent>
            </AlertDialog>
        </div>
    );
};
