import { useEffect, useMemo, useState } from 'react';
import { useNavigate } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import type { ColumnDef } from '@tanstack/react-table';
import { toast } from 'sonner';
import {
    ChartBar,
    ClipboardText,
    DotsThree,
    LinkSimple,
    PencilSimple,
    Plus,
    ShareNetwork,
    WarningCircle,
} from '@phosphor-icons/react';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { MyButton } from '@/components/design-system/button';
import { MyTable, type TableData } from '@/components/design-system/table';
import { StatusChip, type StatusType } from '@/components/design-system/status-chips';
import { Skeleton } from '@/components/ui/skeleton';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Tabs, TabsList, TabsTrigger } from '@/components/ui/tabs';
import {
    DropdownMenu,
    DropdownMenuContent,
    DropdownMenuItem,
    DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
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
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { useDeleteSurvey, useSetSurveyStatus, useSurveyList } from '../-hooks/use-surveys';
import type { SurveyRow, SurveyStatus } from '../-types/survey-types';
import { surveyErrorMessage } from '../-utils/survey-errors';
import { publicSurveyUrl } from '../-utils/survey-link';
import { SurveyShareDialog } from './survey-share-dialog';

type Filter = 'ALL' | SurveyStatus;

const STATUS_CHIP: Record<SurveyStatus, StatusType> = {
    PUBLISHED: 'SUCCESS',
    DRAFT: 'WARNING',
    CLOSED: 'INFO',
};

const asTableData = <T,>(rows: T[]): TableData<T> => ({
    content: rows,
    total_pages: 1,
    page_no: 0,
    page_size: rows.length,
    total_elements: rows.length,
    last: true,
});

export function SurveyListPage() {
    const { t, i18n } = useTranslation('survey');
    const navigate = useNavigate();
    const { setNavHeading } = useNavHeadingStore();
    const { instituteDetails } = useInstituteDetailsStore();
    const query = useSurveyList();
    const setStatus = useSetSurveyStatus();
    const remove = useDeleteSurvey();
    const [filter, setFilter] = useState<Filter>('ALL');
    const [toDelete, setToDelete] = useState<SurveyRow | null>(null);
    // The id, not the row: the dialog must show the link as soon as the list refetches.
    const [shareId, setShareId] = useState<string | null>(null);

    useEffect(() => {
        setNavHeading(<h1 className="font-medium">{t('list.title')}</h1>);
    }, [setNavHeading, t]);

    const rows = useMemo(() => query.data ?? [], [query.data]);
    const counts = useMemo(
        () => ({
            ALL: rows.length,
            DRAFT: rows.filter((r) => r.status === 'DRAFT').length,
            PUBLISHED: rows.filter((r) => r.status === 'PUBLISHED').length,
            CLOSED: rows.filter((r) => r.status === 'CLOSED').length,
        }),
        [rows]
    );
    const shown = useMemo(
        () => (filter === 'ALL' ? rows : rows.filter((r) => r.status === filter)),
        [rows, filter]
    );

    const copyLink = async (row: SurveyRow) => {
        const url = publicSurveyUrl(row.public_slug, instituteDetails?.learner_portal_base_url);
        try {
            await navigator.clipboard.writeText(url);
            toast.success(t('list.linkCopied'));
        } catch {
            toast.error(t('list.linkCopyFailed'));
        }
    };

    const changeStatus = (row: SurveyRow, status: SurveyStatus) => {
        setStatus.mutate(
            { surveyId: row.id, status },
            {
                onSuccess: () => toast.success(t(`list.statusChanged.${status}`)),
                onError: (e) => toast.error(surveyErrorMessage(e, t('list.statusFailed'))),
            }
        );
    };

    const confirmDelete = () => {
        if (!toDelete) return;
        remove.mutate(toDelete.id, {
            onSuccess: () => {
                toast.success(t('list.deleted'));
                setToDelete(null);
            },
            onError: (e) => {
                toast.error(surveyErrorMessage(e, t('list.deleteFailed')));
                setToDelete(null);
            },
        });
    };

    const columns = useMemo<ColumnDef<SurveyRow>[]>(
        () => [
            {
                id: 'title',
                header: t('list.columns.survey'),
                size: 230,
                cell: ({ row }) => (
                    <div className="flex flex-col">
                        <span className="text-body font-medium text-neutral-900">
                            {row.original.title}
                        </span>
                        <span className="text-caption text-neutral-500">
                            {t('list.questions', { count: row.original.question_count })}
                            {' · '}
                            {row.original.anonymous ? t('list.anonymous') : t('list.named')}
                            {row.original.allow_public ? ` · ${t('list.publicLink')}` : ''}
                        </span>
                    </div>
                ),
            },
            {
                id: 'status',
                header: t('list.columns.status'),
                size: 120,
                cell: ({ row }) => (
                    <StatusChip
                        text={t(`status.${row.original.status}`)}
                        textSize="text-caption"
                        status={STATUS_CHIP[row.original.status]}
                    />
                ),
            },
            {
                id: 'responses',
                header: t('list.columns.responses'),
                size: 100,
                cell: ({ row }) => (
                    <span className="block text-end text-body tabular-nums text-neutral-900">
                        {row.original.response_count}
                    </span>
                ),
            },
            {
                id: 'closes',
                header: t('list.columns.closes'),
                size: 100,
                cell: ({ row }) => (
                    <span className="text-body text-neutral-600">
                        {row.original.ends_at
                            ? new Date(row.original.ends_at).toLocaleDateString(i18n.language)
                            : '—'}
                    </span>
                ),
            },
            {
                id: 'actions',
                header: '',
                size: 260,
                cell: ({ row }) => {
                    const r = row.original;
                    return (
                        <div className="flex items-center justify-end gap-1">
                            <MyButton
                                buttonType="secondary"
                                scale="small"
                                className="sm:min-w-0"
                                onClick={() =>
                                    void navigate({
                                        to: '/surveys/$surveyId',
                                        params: { surveyId: r.id },
                                    })
                                }
                            >
                                <PencilSimple className="me-1 size-3" />
                                {t('list.edit')}
                            </MyButton>
                            <MyButton
                                buttonType="secondary"
                                scale="small"
                                className="sm:min-w-0"
                                onClick={() =>
                                    void navigate({
                                        to: '/surveys/$surveyId/results',
                                        params: { surveyId: r.id },
                                    })
                                }
                            >
                                <ChartBar className="me-1 size-3" />
                                {t('list.results')}
                            </MyButton>
                            <MyButton
                                buttonType="secondary"
                                scale="small"
                                className="sm:min-w-0"
                                onClick={() => setShareId(r.id)}
                            >
                                <ShareNetwork className="me-1 size-3" />
                                {t('list.share')}
                            </MyButton>
                            <DropdownMenu>
                                <DropdownMenuTrigger
                                    aria-label={t('list.more')}
                                    className="grid size-8 place-items-center rounded-md text-neutral-600 hover:bg-neutral-100"
                                >
                                    <DotsThree size={20} weight="bold" />
                                </DropdownMenuTrigger>
                                <DropdownMenuContent align="end">
                                    {r.allow_public && r.public_slug ? (
                                        <DropdownMenuItem onClick={() => void copyLink(r)}>
                                            <LinkSimple className="me-2 size-4" />
                                            {t('list.copyLink')}
                                        </DropdownMenuItem>
                                    ) : null}
                                    {r.status !== 'PUBLISHED' ? (
                                        <DropdownMenuItem onClick={() => changeStatus(r, 'PUBLISHED')}>
                                            {r.status === 'CLOSED'
                                                ? t('list.reopen')
                                                : t('list.publish')}
                                        </DropdownMenuItem>
                                    ) : (
                                        <DropdownMenuItem onClick={() => changeStatus(r, 'CLOSED')}>
                                            {t('list.close')}
                                        </DropdownMenuItem>
                                    )}
                                    <DropdownMenuItem
                                        className="text-danger-600"
                                        onClick={() => setToDelete(r)}
                                    >
                                        {t('list.delete')}
                                    </DropdownMenuItem>
                                </DropdownMenuContent>
                            </DropdownMenu>
                        </div>
                    );
                },
            },
        ],
        // eslint-disable-next-line react-hooks/exhaustive-deps
        [t, i18n.language, navigate, instituteDetails?.learner_portal_base_url]
    );

    return (
        <LayoutContainer>
            <div className="flex flex-col gap-4">
                <div className="flex flex-wrap items-center justify-between gap-3">
                    <div>
                        <h2 className="text-h3 font-semibold text-neutral-900">
                            {t('list.title')}
                        </h2>
                        <p className="text-body text-neutral-500">{t('list.subtitle')}</p>
                    </div>
                    <MyButton
                        buttonType="primary"
                        scale="medium"
                        onClick={() => void navigate({ to: '/surveys/new' })}
                    >
                        <Plus className="me-1 size-4" />
                        {t('list.new')}
                    </MyButton>
                </div>

                <Tabs value={filter} onValueChange={(v) => setFilter(v as Filter)}>
                    <TabsList>
                        {(['ALL', 'DRAFT', 'PUBLISHED', 'CLOSED'] as Filter[]).map((f) => (
                            <TabsTrigger key={f} value={f}>
                                {f === 'ALL' ? t('list.all') : t(`status.${f}`)} ({counts[f]})
                            </TabsTrigger>
                        ))}
                    </TabsList>
                </Tabs>

                {query.isLoading ? (
                    <div className="flex flex-col gap-2" aria-busy="true">
                        {[0, 1, 2].map((i) => (
                            <Skeleton key={i} className="h-14 w-full" />
                        ))}
                    </div>
                ) : query.isError ? (
                    <Alert variant="destructive">
                        <WarningCircle className="size-4" />
                        <AlertTitle>{t('list.errorTitle')}</AlertTitle>
                        <AlertDescription className="flex flex-wrap items-center gap-3">
                            {surveyErrorMessage(query.error, t('list.errorBody'))}
                            <MyButton
                                buttonType="secondary"
                                scale="small"
                                onClick={() => void query.refetch()}
                            >
                                {t('common.retry')}
                            </MyButton>
                        </AlertDescription>
                    </Alert>
                ) : shown.length === 0 ? (
                    <div className="flex flex-col items-center gap-3 rounded-lg border border-dashed border-neutral-300 bg-white px-6 py-12 text-center">
                        <ClipboardText size={40} className="text-neutral-400" />
                        <p className="text-subtitle font-semibold text-neutral-900">
                            {rows.length === 0 ? t('list.emptyTitle') : t('list.emptyFilteredTitle')}
                        </p>
                        <p className="max-w-md text-body text-neutral-500">
                            {rows.length === 0 ? t('list.emptyBody') : t('list.emptyFilteredBody')}
                        </p>
                        {rows.length === 0 ? (
                            <MyButton
                                buttonType="primary"
                                scale="medium"
                                onClick={() => void navigate({ to: '/surveys/new' })}
                            >
                                <Plus className="me-1 size-4" />
                                {t('list.new')}
                            </MyButton>
                        ) : null}
                    </div>
                ) : (
                    <MyTable<SurveyRow>
                        fillContainer
                        enableColumnResizing={false}
                        data={asTableData(shown)}
                        columns={columns}
                        isLoading={false}
                        error={null}
                        currentPage={0}
                        scrollable
                    />
                )}
            </div>

            <SurveyShareDialog
                survey={rows.find((r) => r.id === shareId) ?? null}
                onClose={() => setShareId(null)}
            />

            <AlertDialog open={!!toDelete} onOpenChange={(open) => !open && setToDelete(null)}>
                <AlertDialogContent>
                    <AlertDialogHeader>
                        <AlertDialogTitle>{t('list.deleteTitle')}</AlertDialogTitle>
                        <AlertDialogDescription>
                            {t('list.deleteBody', { title: toDelete?.title ?? '' })}
                        </AlertDialogDescription>
                    </AlertDialogHeader>
                    <AlertDialogFooter>
                        <AlertDialogCancel>{t('common.cancel')}</AlertDialogCancel>
                        <AlertDialogAction onClick={confirmDelete}>
                            {t('list.delete')}
                        </AlertDialogAction>
                    </AlertDialogFooter>
                </AlertDialogContent>
            </AlertDialog>
        </LayoutContainer>
    );
}
