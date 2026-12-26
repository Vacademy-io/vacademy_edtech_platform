import { useEffect, useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useQuery } from '@tanstack/react-query';
import { toast } from 'sonner';
import { DownloadSimple, LockKey, MagnifyingGlass, UsersThree } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import SelectChips, { type SelectOption } from '@/components/design-system/SelectChips';
import { Input } from '@/components/ui/input';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { Skeleton } from '@/components/ui/skeleton';
import { cn } from '@/lib/utils';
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

    const centreOptions = useMemo<SelectOption[]>(
        () => [
            ...centres.map((c) => ({ value: c.id, label: c.name || c.id })),
            ...(hasCentres && !limited
                ? [{ value: NO_CENTRE_FILTER_VALUE, label: t('noCentreGroup') }]
                : []),
        ],
        [centres, hasCentres, limited, t]
    );
    const batchOptions = useMemo<SelectOption[]>(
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

    if (access.isLoading) return <Skeleton className="m-6 h-64 rounded-lg" />;
    if (access.isError || !access.data) {
        return (
            <div className="flex flex-col items-center gap-3 py-20 text-center">
                <p className="text-body text-neutral-600">{t('loadFailed')}</p>
                <MyButton buttonType="secondary" onClick={() => void access.refetch()}>
                    {t('retry')}
                </MyButton>
            </div>
        );
    }
    if (!allowed) {
        return (
            <div className="flex flex-col items-center gap-3 py-20 text-center">
                <LockKey size={32} className="text-neutral-400" />
                <p className="text-body font-medium text-neutral-700">{t('noAccess.title')}</p>
                <p className="text-caption text-neutral-500">{t('noAccess.text')}</p>
            </div>
        );
    }

    const pick = (options: SelectOption[], ids: string[]) =>
        ids.map((id) => options.find((o) => o.value === id) ?? { value: id, label: t('selected') });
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
        <div className="space-y-4 px-2 pb-6 pt-2 sm:px-6">
            <div className="flex flex-wrap items-center justify-between gap-3">
                <div className="flex flex-wrap items-center gap-2">
                    {centreOptions.length > 1 && (
                        <SelectChips
                            options={centreOptions}
                            selected={pick(centreOptions, centreIds)}
                            onChange={(next) => setCentreIds(next.map((o) => o.value))}
                            placeholder={t('allCentres', { centre: centreTerm.toLowerCase() })}
                            multiSelect
                            className="w-56"
                        />
                    )}
                    <SelectChips
                        options={batchOptions}
                        selected={pick(batchOptions, batchIds)}
                        onChange={(next) => setBatchIds(next.map((o) => o.value))}
                        placeholder={t('allBatches')}
                        multiSelect
                        className="w-72"
                    />
                    {limited && (
                        <span className="text-caption text-neutral-500">
                            {t('limitedTo', { names: centres.map((c) => c.name).join(', ') })}
                        </span>
                    )}
                </div>
                <div className="flex flex-wrap items-center gap-2">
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
                </div>
            </div>

            {summary.isError ? (
                <p className="rounded-lg border border-danger-200 bg-danger-50 p-4 text-body text-danger-600">
                    {serverErrorMessage(summary.error) || t('loadFailed')}
                </p>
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
                <div className="flex gap-1 rounded-lg bg-neutral-100 p-1" role="tablist">
                    {views.map((v) => (
                        <button
                            key={v.key}
                            type="button"
                            role="tab"
                            aria-selected={view === v.key}
                            onClick={() => setView(v.key)}
                            className={cn(
                                'rounded-md px-3 py-1.5',
                                view === v.key
                                    ? 'bg-white font-medium text-neutral-700 shadow-sm'
                                    : 'text-neutral-500 hover:text-neutral-700'
                            )}
                        >
                            <span className="text-body">{v.label}</span>
                        </button>
                    ))}
                </div>
                {view === 'STUDENTS' && (
                    <div className="flex flex-wrap items-center gap-2">
                        <div className="relative">
                            <MagnifyingGlass
                                size={16}
                                className="absolute start-3 top-1/2 -translate-y-1/2 text-neutral-400"
                            />
                            <Input
                                value={searchText}
                                onChange={(e) => setSearchText(e.target.value)}
                                placeholder={t('search')}
                                aria-label={t('search')}
                                className="w-72 ps-9"
                            />
                        </div>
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
                    <div className="flex flex-wrap gap-2">
                        {[null, ...FEE_STATUSES.filter((s) => countOf(s) > 0 || s === status)].map(
                            (key) => {
                                const active = key === status && !band;
                                return (
                                    <button
                                        key={key ?? 'ALL'}
                                        type="button"
                                        aria-pressed={active}
                                        title={key ? t(`statusHelp.${key}`) : undefined}
                                        onClick={() => {
                                            setStatus(key);
                                            setBand(null);
                                        }}
                                        className={cn(
                                            'rounded-full border px-3 py-1',
                                            active
                                                ? 'border-primary-500 bg-primary-50 font-semibold text-primary-600'
                                                : 'border-neutral-200 bg-white text-neutral-600 hover:bg-neutral-50'
                                        )}
                                    >
                                        <span className="text-caption">
                                            {t(`status.${key ?? 'ALL'}`)}{' '}
                                            {summary.data
                                                ? (key
                                                      ? countOf(key)
                                                      : summary.data.learners
                                                  ).toLocaleString()
                                                : '–'}
                                        </span>
                                    </button>
                                );
                            }
                        )}
                    </div>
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
