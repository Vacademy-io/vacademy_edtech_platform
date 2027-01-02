import { useEffect, useState } from 'react';
import { useMutation, useQuery } from '@tanstack/react-query';
import { useNavigate, useSearch } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { Plus } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { EmptyState } from '@/components/design-system/empty-state';
import { PageHeader } from '@/components/design-system/page-header';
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
import { Skeleton } from '@/components/ui/skeleton';
import { UtmBuilderDialog } from '@/components/common/utm/utm-builder-dialog';
import { useToast } from '@/hooks/use-toast';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { fetchBothInstituteAPIs } from '@/services/student-list-section/getInstituteDetails';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { useCataloguePermissions } from '../-hooks/use-catalogue-permissions';
import { formatBadgeCount, usePendingReviewCount } from '../-hooks/use-pending-review-count';
import { useSitePlans } from '../-hooks/use-site-plans';
import { deleteCatalogueConfig, getCatalogueTags } from '../-services/catalogue-service';
import { useBlogManagerStore } from '../-stores/blog-manager-store';
import { useFolderLibraryStore } from '../-stores/folder-library-store';
import { useReviewManagerStore } from '../-stores/review-manager-store';
import { getCatalogueSiteUrl } from '../-utils/learner-site-url';
import { BlogManagerDialog } from './blog/BlogManagerDialog';
import { CreateCatalogueDialog } from './CreateCatalogueDialog';
import { FolderLibraryDialog } from './folders/FolderLibraryDialog';
import { ReviewsManagerDialog } from './reviews/ReviewsManagerDialog';
import { SiteCard } from './SiteCard';

const GRID = 'grid gap-4 sm:grid-cols-2 xl:grid-cols-3 2xl:grid-cols-4';

export const CatalogueList = () => {
    const instituteId = getCurrentInstituteId();
    const navigate = useNavigate();
    const openBlog = useBlogManagerStore((s) => s.open);
    const openReviews = useReviewManagerStore((s) => s.open);
    const pendingReviews = usePendingReviewCount();
    const openFolders = useFolderLibraryStore((s) => s.open);
    const { data: sitePlans } = useSitePlans();
    const { t } = useTranslation('managePagesSiteList');
    const { t: tPlans } = useTranslation('sitePlans');
    // `?blog=list` / `?blog=<postId>` — deep link into the blog manager (MCP
    // hands these out). Consumed once, then stripped so closing the dialog
    // doesn't reopen it on the next render.
    const { blog: blogSearch, reviews: reviewsSearch } = useSearch({ strict: false }) as {
        blog?: string;
        reviews?: string;
    };
    useEffect(() => {
        if (!blogSearch) return;
        openBlog(blogSearch === 'list' ? null : blogSearch);
        navigate({ to: '/manage-pages', search: {}, replace: true });
    }, [blogSearch, openBlog, navigate]);
    // `?reviews=list` — the new-review email's "Review and approve" button. Same consume-once rule.
    useEffect(() => {
        if (!reviewsSearch) return;
        openReviews();
        navigate({ to: '/manage-pages', search: {}, replace: true });
    }, [reviewsSearch, openReviews, navigate]);
    const { toast } = useToast();
    const [isCreateDialogOpen, setIsCreateDialogOpen] = useState(false);
    const [deletingTag, setDeletingTag] = useState<string | null>(null);
    const [deleteConfirmTag, setDeleteConfirmTag] = useState<string | null>(null);
    const [utmTagName, setUtmTagName] = useState<string | null>(null);
    const { canWrite, canDelete } = useCataloguePermissions();
    const { instituteDetails, setInstituteDetails } = useInstituteDetailsStore();

    // Needed for the learner portal base URL behind each card's "view live site"
    // link. This route can be entered cold from the sidebar, so hydrate the store
    // the same way the editor does rather than falling back to the shared
    // learner domain and linking every institute at the wrong host.
    useEffect(() => {
        if (!instituteDetails) {
            fetchBothInstituteAPIs()
                .then(setInstituteDetails)
                .catch(() => {/* fallback to CATALOGUE_EDITOR_CONFIG.LEARNER_APP_URL */});
        }
    }, [instituteDetails, setInstituteDetails]);

    const {
        data: tags,
        isLoading,
        refetch,
    } = useQuery({
        queryKey: ['catalogueTags', instituteId],
        queryFn: () => getCatalogueTags(instituteId!),
        enabled: !!instituteId,
    });

    const deleteMutation = useMutation({
        mutationFn: (tagName: string) => {
            const catalogueId = tags?.find((tag) => tag.tagName === tagName)?.id;
            if (!catalogueId) throw new Error(`Site "${tagName}" not found`);
            return deleteCatalogueConfig(catalogueId);
        },
        onSuccess: () => {
            toast({ title: t('toast.deleted') });
            setDeletingTag(null);
            refetch();
        },
        onError: () => {
            toast({ title: t('toast.deleteFailed'), variant: 'destructive' });
            setDeletingTag(null);
        },
    });

    const confirmDelete = () => {
        if (!deleteConfirmTag) return;
        setDeletingTag(deleteConfirmTag);
        deleteMutation.mutate(deleteConfirmTag);
        setDeleteConfirmTag(null);
    };

    if (!instituteId) return <EmptyState title={t('noInstitute')} />;

    const newSite = (label: string) => (
        <MyButton
            buttonType="primary"
            scale="medium"
            onClick={() => setIsCreateDialogOpen(true)}
            disable={!canWrite}
        >
            <Plus size={16} />
            {label}
        </MyButton>
    );
    const hasSites = !!tags?.length;

    return (
        <div className="flex flex-col gap-6">
            <PageHeader
                title={t('title')}
                description={t('description')}
                actions={
                    <>
                        <MyButton
                            buttonType="secondary"
                            scale="medium"
                            onClick={() => openBlog()}
                            title={t('blogHint')}
                        >
                            {t('blog')}
                        </MyButton>
                        <MyButton
                            buttonType="secondary"
                            scale="medium"
                            onClick={() => openReviews()}
                            title={t('reviewsHint')}
                        >
                            {t('reviews')}
                            {pendingReviews > 0 && (
                                <span
                                    className="rounded-full bg-primary-50 px-1.5 text-caption font-semibold tabular-nums text-primary-700"
                                    aria-label={t('reviewsWaiting', { number: pendingReviews })}
                                >
                                    {formatBadgeCount(pendingReviews)}
                                </span>
                            )}
                        </MyButton>
                        <MyButton
                            buttonType="secondary"
                            scale="medium"
                            onClick={() => openFolders()}
                            title={t('foldersHint')}
                        >
                            {t('folders')}
                        </MyButton>
                        {!!sitePlans?.length && (
                            <MyButton
                                buttonType="secondary"
                                scale="medium"
                                onClick={() => navigate({ to: '/manage-pages/site-plans' })}
                            >
                                {tPlans('title')}
                            </MyButton>
                        )}
                        {/* With no site yet, the page itself asks for the first one. */}
                        {(isLoading || hasSites) && newSite(t('newSite'))}
                    </>
                }
            />

            {isLoading ? (
                <div className={GRID}>
                    {[0, 1, 2].map((key) => (
                        <Skeleton key={key} className="h-80 rounded-xl" />
                    ))}
                </div>
            ) : !hasSites ? (
                <EmptyState
                    title={t('empty.title')}
                    description={t('empty.description')}
                    action={newSite(t('empty.action'))}
                />
            ) : (
                <div className={GRID}>
                    {tags.map((tag) => (
                        <SiteCard
                            key={tag.tagName}
                            name={tag.tagName}
                            status={tag.status}
                            lastModified={tag.lastModified}
                            catalogueJson={tag.catalogueJson}
                            url={getCatalogueSiteUrl(
                                tag.tagName,
                                instituteDetails?.learner_portal_base_url
                            )}
                            canDelete={canDelete}
                            deleting={deletingTag === tag.tagName}
                            onDelete={() => setDeleteConfirmTag(tag.tagName)}
                            onUtmLink={() => setUtmTagName(tag.tagName)}
                        />
                    ))}
                </div>
            )}

            <UtmBuilderDialog
                open={!!utmTagName}
                onOpenChange={(open) => !open && setUtmTagName(null)}
                baseUrl={
                    utmTagName
                        ? getCatalogueSiteUrl(utmTagName, instituteDetails?.learner_portal_base_url)
                        : ''
                }
                sourceType="CATALOGUE"
                entityName={utmTagName ?? undefined}
            />

            <BlogManagerDialog />
            <ReviewsManagerDialog />
            <FolderLibraryDialog />
            <CreateCatalogueDialog
                open={isCreateDialogOpen}
                onOpenChange={setIsCreateDialogOpen}
                onSuccess={() => refetch()}
            />

            <AlertDialog
                open={!!deleteConfirmTag}
                onOpenChange={(open) => !open && setDeleteConfirmTag(null)}
            >
                <AlertDialogContent>
                    <AlertDialogHeader>
                        <AlertDialogTitle>
                            {t('confirmDelete.title', { name: deleteConfirmTag })}
                        </AlertDialogTitle>
                        <AlertDialogDescription>
                            {t('confirmDelete.description')}
                        </AlertDialogDescription>
                    </AlertDialogHeader>
                    <AlertDialogFooter>
                        <AlertDialogCancel>{t('confirmDelete.cancel')}</AlertDialogCancel>
                        <AlertDialogAction
                            onClick={confirmDelete}
                            className="bg-danger-600 text-white hover:bg-danger-700"
                        >
                            {t('confirmDelete.confirm')}
                        </AlertDialogAction>
                    </AlertDialogFooter>
                </AlertDialogContent>
            </AlertDialog>
        </div>
    );
};
