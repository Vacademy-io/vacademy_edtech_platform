import { useEffect, useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useQuery } from '@tanstack/react-query';
import { toast } from 'sonner';
import { DownloadSimple, UsersThree } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { Skeleton } from '@/components/ui/skeleton';
import { getTerminology } from '@/components/common/layout-container/sidebar/utils';
import { OtherTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { DueLearnerDetailSheet } from '@/routes/manage-payments/-components/DueLearnerDetailSheet';
import { NO_CENTRE_FILTER_VALUE } from '@/routes/financial-management/manage-finances/-hooks/useInstituteCentres';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { resolveInstituteCurrency } from '@/utils/institute-currency';
import { isUserAdmin } from '@/utils/userDetails';
import { serverErrorMessage, type OutstandingLearner } from '@/services/payment-logs';
import {
    EXPORT_LIMIT,
    FEE_SORTS,
    FEE_STATUSES,
    fetchAllFeeLearners,
    fetchFeeGroups,
    fetchFeeLearners,
    fetchFeeSummary,
    fetchStudentFeesAccess,
    type FeeGroup,
    type FeeLearner,
    type FeeSort,
    type FeeStatus,
    type StudentFeesFilter,
} from '../-services/student-fees';
import { feesCsv } from '../-utils/fees';
import { FeeAccessDialog } from './FeeAccessDialog';
import { FeeGroupsTable } from './FeeGroupsTable';
import { FeeLearnersTable } from './FeeLearnersTable';
import { AGE_BANDS, FeeSummaryCards, type AgeBand } from './FeeSummaryCards';
import { EmptyState, ErrorState } from '@/components/design-system/empty-state';
import { Segmented } from '@/components/design-system/segmented';
import {
    MultiSelectFilter,
    type MultiSelectOption,
} from '@/components/shared/leads/multi-select-filter';
import { PageHeader } from '@/components/design-system/page-header';
import { SearchField } from '@/components/design-system/search-field';
import { formatNumber } from '@/lib/formatters';

const PAGE_SIZE = 20;
const STALE = 60_000;

type View = 'STUDENTS' | 'BATCH' | 'CENTRE';

/** What the balance sheet needs to show a learner; the rest it fetches itself. */
const asBalanceLearner = (l: FeeLearner): OutstandingLearner => ({
    user_id: l.user_id,
    full_name: l.full_name,
    email: l.email,
    mobile_number: l.mobile_number,
    course_name: l.course_name,
    payment_type: l.payment_type,
    plan_status: null,
    billed: l.total,
    paid: l.paid,
    due: l.overdue,
    upcoming: l.due_soon,
    plan_count: l.plan_count,
    pending_installments: l.pending_installments,
    next_due_date: l.next_due_date,
    outstanding: l.pending,
    next_due_amount: l.next_due_amount,
    currency: l.currency,
});

export function StudentFeesPage({
    linkBatch,
    linkCentre,
}: {
    linkBatch?: string;
    linkCentre?: string;
}) {
    const { t } = useTranslation('studentFees');
    const instituteDetails = useInstituteDetailsStore((s) => s.instituteDetails);
    const currency = resolveInstituteCurrency(instituteDetails) || '';
    const centreTerm = getTerminology(OtherTerms.SubOrg, SystemTerms.SubOrg);
    const isAdmin = isUserAdmin();

    const access = useQuery({
        queryKey: ['student-fees-access', instituteDetails?.id],
        queryFn: fetchStudentFeesAccess,
        staleTime: STALE,
        retry: 1,
    });

    const [view, setView] = useState<View>('STUDENTS');
    const [centreIds, setCentreIds] = useState<string[]>(linkCentre ? [linkCentre] : []);
    const [batchIds, setBatchIds] = useState<string[]>(linkBatch ? [linkBatch] : []);
    const [status, setStatus] = useState<FeeStatus | null>(null);
    const [band, setBand] = useState<AgeBand['key'] | null>(null);
    const [sort, setSort] = useState<FeeSort>('PRIORITY');
    const [searchText, setSearchText] = useState('');
    const [search, setSearch] = useState('');
    const [page, setPage] = useState(0);
    const [selected, setSelected] = useState<FeeLearner | null>(null);
    const [accessOpen, setAccessOpen] = useState(false);
    const [exporting, setExporting] = useState(false);

    useEffect(() => {
        const timer = setTimeout(() => setSearch(searchText.trim()), 400);
        return () => clearTimeout(timer);
    }, [searchText]);

    const centres = useMemo(() => access.data?.centres ?? [], [access.data]);
    const hasCentres = centres.length > 0;
    const limited = access.data?.limited_to_centres === true;

    const centreOptions = useMemo<MultiSelectOption[]>(
        () => [
            ...centres.map((c) => ({ value: c.id, label: c.name || c.id })),
            ...(hasCentres && !limited
                ? [{ value: NO_CENTRE_FILTER_VALUE, label: t('noCentreGroup') }]
                : []),
        ],
        [centres, hasCentres, limited, t]
    );
    const batchOptions = useMemo<MultiSelectOption[]>(
        () =>
            (instituteDetails?.batches_for_sessions ?? [])
                .filter((b) => b?.id)
                .map((b) => ({
                    value: b.id,
                    label: [b.package_dto?.package_name, b.level?.level_name, b.session?.session_name]
                        .filter((part) => part && part.toUpperCase() !== 'DEFAULT')
                        .join(' - '),
                }))
                .sort((a, b) => a.label.localeCompare(b.label)),
        [instituteDetails]
    );

    // The cards and the by-batch / by-centre tables describe the chosen centres and batches; the
    // search box, status and age only narrow the list of students under them.
    const scope = useMemo<StudentFeesFilter>(
        () => ({
            sub_org_ids: centreIds.length ? centreIds : undefined,
            package_session_ids: batchIds.length ? batchIds : undefined,
        }),
        [centreIds, batchIds]
    );
    const listFilter = useMemo<StudentFeesFilter>(() => {
        const age = AGE_BANDS.find((b) => b.key === band);
        return {
            ...scope,
            search: search || undefined,
            statuses: status ? [status] : undefined,
            min_days_overdue: age?.min,
            max_days_overdue: age?.max,
            sort,
        };
    }, [scope, search, status, band, sort]);
    useEffect(() => setPage(0), [listFilter]);

    const allowed = access.data?.allowed === true;
    const summary = useQuery({
        queryKey: ['student-fees-summary', instituteDetails?.id, scope],
        queryFn: () => fetchFeeSummary(scope),
        enabled: allowed,
        staleTime: STALE,
        retry: 1,
    });
    const learners = useQuery({
        queryKey: ['student-fees-learners', instituteDetails?.id, listFilter, page],
        queryFn: () => fetchFeeLearners(listFilter, page, PAGE_SIZE),
        enabled: allowed && view === 'STUDENTS',
        staleTime: STALE,
        placeholderData: (previous) => previous,
        retry: 1,
    });
    const groups = useQuery({
        queryKey: ['student-fees-groups', instituteDetails?.id, scope, view],
        queryFn: () => fetchFeeGroups(scope, view === 'CENTRE' ? 'CENTRE' : 'BATCH'),
        enabled: allowed && view !== 'STUDENTS',
        staleTime: STALE,
        retry: 1,
    });

    const openGroup = (group: FeeGroup) => {
        if (view === 'CENTRE') setCentreIds([group.id ?? NO_CENTRE_FILTER_VALUE]);
        else if (group.id) setBatchIds([group.id]);
        setView('STUDENTS');
    };

    const exportCsv = async () => {
        setExporting(true);
        try {
            const { rows, truncated } = await fetchAllFeeLearners(listFilter);
            if (rows.length === 0) {
                toast.info(t('export.none'));
                return;
            }
            const url = URL.createObjectURL(
                new Blob([`﻿${feesCsv(t, rows, hasCentres)}`], {
                    type: 'text/csv;charset=utf-8',
                })
            );
            const link = document.createElement('a');
            link.href = url;
            link.download = 'student-fees.csv';
            link.click();
            URL.revokeObjectURL(url);
            if (truncated) toast.warning(t('export.truncated', { count: EXPORT_LIMIT }));
            else toast.success(t('export.done', { count: rows.length }));
        } catch (error) {
            toast.error(serverErrorMessage(error) || t('export.failed'));
        } finally {
            setExporting(false);
        }
    };

    if (access.isLoading) return <Skeleton className="h-64 rounded-xl" />;
    if (access.isError || !access.data) {
        return (
            <ErrorState
                message={t('loadFailed')}
                onRetry={() => void access.refetch()}
                retrying={access.isFetching}
            />
        );
    }
    if (!allowed) {
        return (
            <EmptyState
                title={t('noAccess.title')}
                description={t('noAccess.text')}
            />
        );
    }

    const countOf = (key: FeeStatus) =>
        summary.data?.statuses.find((s) => s.status === key)?.learners ?? 0;
    const views: { key: View; label: string }[] = [
        { key: 'STUDENTS', label: t('view.students') },
        { key: 'BATCH', label: t('view.batch') },
        ...(centres.length > 1
            ? [{ key: 'CENTRE' as const, label: t('view.centre', { centre: centreTerm.toLowerCase() }) }]
            : []),
    ];

    return (
        <div className="space-y-4 pb-6">
            <PageHeader
                title={t('title')}
                description={
                    limited
                        ? t('limitedTo', { names: centres.map((c) => c.name).join(', ') })
                        : undefined
                }
                actions={
                    <>
                        {isAdmin && (
                            <MyButton
                                buttonType="secondary"
                                scale="medium"
                                onClick={() => setAccessOpen(true)}
                            >
                                <UsersThree size={16} />
                                {t('access.button')}
                            </MyButton>
                        )}
                        <MyButton
                            buttonType="secondary"
                            scale="medium"
                            disable={exporting}
                            onClick={() => void exportCsv()}
                        >
                            <DownloadSimple size={16} />
                            {exporting ? t('export.busy') : t('export.button')}
                        </MyButton>
                    </>
                }
            />
            <div className="flex flex-wrap items-center gap-2">
                {centreOptions.length > 1 && (
                    <MultiSelectFilter
                        label={t('allCentres', { centre: centreTerm.toLowerCase() })}
                        options={centreOptions}
                        selected={centreIds}
                        onChange={setCentreIds}
                    />
                )}
                <MultiSelectFilter
                    label={t('allBatches')}
                    options={batchOptions}
                    selected={batchIds}
                    onChange={setBatchIds}
                />
            </div>

            {summary.isError ? (
                <ErrorState
                    message={serverErrorMessage(summary.error) || t('loadFailed')}
                    onRetry={() => void summary.refetch()}
                    retrying={summary.isFetching}
                />
            ) : (
                <FeeSummaryCards
                    summary={summary.data}
                    isLoading={summary.isLoading}
                    currency={currency}
                    activeBand={band}
                    onBand={(next) => {
                        setBand(next?.key ?? null);
                        setStatus(null);
                        setView('STUDENTS');
                    }}
                />
            )}

            <div className="flex flex-wrap items-center justify-between gap-3">
                <Segmented
                    asTabs
                    options={views.map((v) => ({ value: v.key, label: v.label }))}
                    value={view}
                    onChange={setView}
                />
                {view === 'STUDENTS' && (
                    <div className="flex flex-wrap items-center gap-2">
                        <SearchField
                            value={searchText}
                            onChange={(e) => setSearchText(e.target.value)}
                            placeholder={t('search')}
                            aria-label={t('search')}
                        />
                        <Select value={sort} onValueChange={(value) => setSort(value as FeeSort)}>
                            <SelectTrigger className="w-52" aria-label={t('sort.label')}>
                                <SelectValue />
                            </SelectTrigger>
                            <SelectContent>
                                {FEE_SORTS.map((key) => (
                                    <SelectItem key={key} value={key}>
                                        {t(`sort.${key}`)}
                                    </SelectItem>
                                ))}
                            </SelectContent>
                        </Select>
                    </div>
                )}
            </div>

            {view === 'STUDENTS' ? (
                <>
                    <Segmented
                        label={t('statusFilter')}
                        value={band ? undefined : status}
                        onChange={(key) => {
                            setStatus(key ?? null);
                            setBand(null);
                        }}
                        options={[
                            null,
                            ...FEE_STATUSES.filter((s) => countOf(s) > 0 || s === status),
                        ].map((key) => ({
                            value: key,
                            label: t(`status.${key ?? 'ALL'}`),
                            title: key ? t(`statusHelp.${key}`) : undefined,
                            count: summary.data
                                ? formatNumber(key ? countOf(key) : summary.data.learners)
                                : '–',
                        }))}
                    />
                    <FeeLearnersTable
                        data={learners.data}
                        isLoading={learners.isLoading}
                        error={learners.error}
                        currentPage={page}
                        onPageChange={setPage}
                        onOpen={setSelected}
                        showCentre={hasCentres}
                        institute={instituteDetails?.institute_name ?? ''}
                        currency={currency}
                    />
                </>
            ) : groups.isError ? (
                <p className="rounded-lg border border-danger-200 bg-danger-50 p-4 text-body text-danger-600">
                    {serverErrorMessage(groups.error) || t('loadFailed')}
                </p>
            ) : (
                <FeeGroupsTable
                    key={view}
                    by={view}
                    groups={groups.data}
                    isLoading={groups.isLoading}
                    currency={currency}
                    nameHeader={view === 'CENTRE' ? centreTerm : t('col.batch')}
                    onOpen={openGroup}
                />
            )}

            <DueLearnerDetailSheet
                learner={selected && asBalanceLearner(selected)}
                open={!!selected}
                onOpenChange={(open) => !open && setSelected(null)}
            />
            {isAdmin && (
                <FeeAccessDialog
                    open={accessOpen}
                    onOpenChange={setAccessOpen}
                    hasCentres={hasCentres}
                    centreTerm={centreTerm}
                />
            )}
        </div>
    );
}
