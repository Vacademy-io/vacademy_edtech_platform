import { useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { toast } from 'sonner';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { ArrowSquareOut, Copy, PencilSimple, Plus, Trash } from '@phosphor-icons/react';
import { MyDialog } from '@/components/design-system/dialog';
import { MyButton } from '@/components/design-system/button';
import { DashboardLoader } from '@/components/core/dashboard-loader';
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
import { getInstituteId } from '@/constants/helper';
import { getUserId } from '@/utils/userDetails';
import { getTerminology } from '@/components/common/layout-container/sidebar/utils';
import { OtherTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { handleFetchCampaignsList } from '@/routes/audience-manager/list/-services/get-campaigns-list';
import { useBookingPages, useDeleteBookingPage } from '../-hooks/use-meetings';
import { BookingPageDTO } from '../-types/meetings-types';
import { publicBookingLink } from '../-utils/meetings-utils';
import { BookingPageForm } from './BookingPageForm';
import { EmptyState } from '@/components/design-system/empty-state';

interface BookingPagesManagerDialogProps {
    open: boolean;
    onOpenChange: (open: boolean) => void;
}

type ViewState = { mode: 'list' } | { mode: 'create' } | { mode: 'edit'; page: BookingPageDTO };

const copyLink = async (link: string, t: TFunction) => {
    try {
        await navigator.clipboard.writeText(link);
        toast.success(t('toast.linkCopied'));
    } catch {
        toast.error(t('toast.copyFailed'));
    }
};

export const BookingPagesManagerDialog = ({ open, onOpenChange }: BookingPagesManagerDialogProps) => {
    const { t } = useTranslation('meetingsBookingPagesManagerDialog');
    const instituteId = getInstituteId();
    const currentUserId = getUserId();
    const [view, setView] = useState<ViewState>({ mode: 'list' });
    const [deleteTarget, setDeleteTarget] = useState<BookingPageDTO | null>(null);

    const audienceTerm = getTerminology(OtherTerms.AudienceList, SystemTerms.AudienceList);

    const {
        data: pages,
        isLoading,
        error,
        refetch,
    } = useBookingPages({
        instituteId,
        hostUserId: currentUserId || undefined,
        enabled: open,
    });

    // Audience choices for the optional "attach to an audience list" select.
    const { data: campaignsData } = useQuery({
        ...handleFetchCampaignsList({ institute_id: instituteId ?? '', page: 0, size: 100 }),
        enabled: open && !!instituteId,
    });
    const audienceOptions = useMemo(
        () =>
            (campaignsData?.content ?? [])
                .map((campaign) => ({
                    id: campaign.campaign_id || campaign.id || campaign.audience_id || '',
                    label: campaign.campaign_name,
                }))
                .filter((option) => !!option.id),
        [campaignsData]
    );
    const audienceLabelById = useMemo(
        () => new Map(audienceOptions.map((option) => [option.id, option.label])),
        [audienceOptions]
    );

    const deletePage = useDeleteBookingPage();

    const handleDelete = () => {
        if (!deleteTarget?.id || !instituteId) return;
        deletePage.mutate({ id: deleteTarget.id, instituteId }, {
            onSuccess: () => {
                toast.success(t('toast.deleted'));
                setDeleteTarget(null);
            },
            onError: () => toast.error(t('toast.deleteFailed')),
        });
    };

    const heading =
        view.mode === 'create'
            ? t('heading.create')
            : view.mode === 'edit'
              ? t('heading.edit')
              : t('heading.list');

    let body: React.ReactNode;
    if (!instituteId) {
        body = <p className="text-body text-neutral-500">{t('missingInstitute')}</p>;
    } else if (view.mode === 'create') {
        body = (
            <BookingPageForm
                instituteId={instituteId}
                audienceOptions={audienceOptions}
                onSaved={(page) => {
                    // This list only shows pages hosted by the current user, so
                    // a page created for someone else would otherwise look like
                    // a failed create.
                    if (page.host_user_id && page.host_user_id !== currentUserId) {
                        toast.info(
                            t('toast.createdForOtherHost', {
                                hostName: page.host_name || t('toast.anotherUser'),
                            })
                        );
                    }
                    setView({ mode: 'list' });
                }}
                onCancel={() => setView({ mode: 'list' })}
            />
        );
    } else if (view.mode === 'edit') {
        body = (
            <BookingPageForm
                instituteId={instituteId}
                initialPage={view.page}
                audienceOptions={audienceOptions}
                onSaved={() => setView({ mode: 'list' })}
                onCancel={() => setView({ mode: 'list' })}
            />
        );
    } else if (isLoading) {
        body = (
            <div className="flex min-h-32 flex-col items-center justify-center gap-2">
                <DashboardLoader />
                <p className="text-caption text-neutral-500">{t('loading')}</p>
            </div>
        );
    } else if (error) {
        body = (
            <EmptyState
                tone="danger"
                title={t('error.title')}
                description={t('error.description')}
                action={<MyButton
                        type="button"
                        buttonType="secondary"
                        scale="small"
                        className="sm:min-w-0"
                        onClick={() => refetch()}
                    >
                        {t('error.retry')}
                    </MyButton>}
            />
        );
    } else {
        const list = pages ?? [];
        body = (
            <div className="flex flex-col gap-3">
                <div className="flex flex-wrap items-center justify-between gap-2">
                    <div>
                        <p className="text-body font-semibold text-neutral-900">
                            {t('list.title')}
                        </p>
                        <p className="text-caption text-neutral-600">{t('list.description')}</p>
                    </div>
                    {list.length > 0 && (
                        <MyButton
                            type="button"
                            buttonType="primary"
                            scale="small"
                            onClick={() => setView({ mode: 'create' })}
                        >
                            <Plus className="size-3.5" />
                            {t('list.newBookingPage')}
                        </MyButton>
                    )}
                </div>

                {list.length === 0 ? (
                    <EmptyState
                        compact
                        title={t('list.emptyTitle')}
                        description={t('list.emptyDescription')}
                        action={<MyButton
                                type="button"
                                buttonType="secondary"
                                scale="small"
                                className="sm:min-w-0"
                                onClick={() => setView({ mode: 'create' })}
                            >
                                <Plus className="size-3.5" />
                                {t('list.newBookingPage')}
                            </MyButton>}
                    />
                ) : (
                    <div className="divide-y divide-neutral-100 rounded-xl border border-neutral-200">
                        {list.map((page) => {
                            const link = publicBookingLink(page.slug);
                            const audienceLabel = page.audience_id
                                ? audienceLabelById.get(page.audience_id)
                                : undefined;
                            return (
                                <div
                                    key={page.id}
                                    className="flex flex-col gap-2 px-4 py-3 sm:flex-row sm:items-center sm:justify-between"
                                >
                                    <div className="min-w-0">
                                        <p className="truncate text-body font-semibold text-neutral-900">
                                            {page.title}
                                        </p>
                                        <p className="mt-0.5 break-words text-caption text-neutral-600">
                                            {[
                                                page.duration_minutes != null &&
                                                    t('list.durationMin', {
                                                        count: page.duration_minutes,
                                                    }),
                                                audienceLabel &&
                                                    t('list.audienceLabel', {
                                                        term: audienceTerm,
                                                        label: audienceLabel,
                                                    }),
                                                link,
                                            ]
                                                .filter(Boolean)
                                                .join(' · ')}
                                        </p>
                                    </div>
                                    <div className="flex shrink-0 items-center gap-1">
                                        {link && (
                                            <MyButton
                                                type="button"
                                                buttonType="secondary"
                                                scale="small"
                                                layoutVariant="icon"
                                                title={t('actions.open')}
                                                onClick={() =>
                                                    window.open(link, '_blank', 'noopener,noreferrer')
                                                }
                                            >
                                                <ArrowSquareOut className="size-3.5" />
                                            </MyButton>
                                        )}
                                        {link && (
                                            <MyButton
                                                type="button"
                                                buttonType="secondary"
                                                scale="small"
                                                layoutVariant="icon"
                                                title={t('actions.copy')}
                                                onClick={() => copyLink(link, t)}
                                            >
                                                <Copy className="size-3.5" />
                                            </MyButton>
                                        )}
                                        <MyButton
                                            type="button"
                                            buttonType="secondary"
                                            scale="small"
                                            layoutVariant="icon"
                                            title={t('actions.edit')}
                                            onClick={() => setView({ mode: 'edit', page })}
                                        >
                                            <PencilSimple className="size-3.5" />
                                        </MyButton>
                                        <MyButton
                                            type="button"
                                            buttonType="secondary"
                                            scale="small"
                                            layoutVariant="icon"
                                            title={t('actions.delete')}
                                            onClick={() => setDeleteTarget(page)}
                                        >
                                            <Trash className="size-3.5 text-danger-600" />
                                        </MyButton>
                                    </div>
                                </div>
                            );
                        })}
                    </div>
                )}
            </div>
        );
    }

    return (
        <>
            <MyDialog
                heading={heading}
                open={open}
                onOpenChange={(next) => {
                    if (!next) setView({ mode: 'list' });
                    onOpenChange(next);
                }}
                dialogWidth="max-w-3xl"
            >
                {body}
            </MyDialog>

            <AlertDialog open={!!deleteTarget} onOpenChange={(o) => !o && setDeleteTarget(null)}>
                <AlertDialogContent>
                    <AlertDialogHeader>
                        <AlertDialogTitle>{t('deleteDialog.title')}</AlertDialogTitle>
                        <AlertDialogDescription>
                            {t('deleteDialog.description', { title: deleteTarget?.title ?? '' })}
                        </AlertDialogDescription>
                    </AlertDialogHeader>
                    <AlertDialogFooter>
                        <AlertDialogCancel disabled={deletePage.isPending}>
                            {t('deleteDialog.cancel')}
                        </AlertDialogCancel>
                        <AlertDialogAction
                            onClick={(e) => {
                                e.preventDefault();
                                handleDelete();
                            }}
                            disabled={deletePage.isPending}
                            className="bg-danger-600 text-white hover:bg-danger-700"
                        >
                            {deletePage.isPending ? t('deleteDialog.deleting') : t('deleteDialog.delete')}
                        </AlertDialogAction>
                    </AlertDialogFooter>
                </AlertDialogContent>
            </AlertDialog>
        </>
    );
};
