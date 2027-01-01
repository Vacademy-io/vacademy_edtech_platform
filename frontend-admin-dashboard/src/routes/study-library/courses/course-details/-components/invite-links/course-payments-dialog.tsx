import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { MyDialog } from '@/components/design-system/dialog';
import { MyPagination } from '@/components/design-system/pagination';
import { SearchField } from '@/components/design-system/search-field';
import { ErrorState } from '@/components/design-system/empty-state';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { Skeleton } from '@/components/ui/skeleton';
import { cn } from '@/lib/utils';
import { formatNumber } from '@/lib/formatters';
import { resolveInstituteCurrency } from '@/utils/institute-currency';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { useDebouncedValue } from '@/routes/erp/people/-hooks/use-debounced-value';
import { DueLearnerDetailSheet } from '@/routes/manage-payments/-components/DueLearnerDetailSheet';
import { StudentSidebarProvider } from '@/routes/manage-students/students-list/-providers/student-sidebar-provider';
import {
    FEE_STATUSES,
    fetchFeeLearners,
    fetchFeeSummary,
    type FeeLearner,
    type FeeStatus,
} from '@/routes/financial-management/student-fees/-services/student-fees';
import {
    asBalanceLearner,
    formatDay,
    money,
    moneyAcross,
} from '@/routes/financial-management/student-fees/-utils/fees';

const PAGE_SIZE = 10;
const STALE = 60_000;
const ALL = 'ALL';

/** Keeps an amount, date or name in its own order inside a right-to-left sentence. */
const isolate = (text: string) => `\u2068${text}\u2069`;

const NEXT_TONE: Record<FeeStatus, string> = {
    OVERDUE: 'text-danger-600',
    DUE_SOON: 'text-warning-700',
    PENDING: 'text-neutral-600',
    UNRECORDED: 'text-warning-700',
    PAID: 'text-success-700',
    NOTHING_DUE: 'text-neutral-600',
    NO_PLAN: 'text-neutral-600',
};

/** Only these two say more than the link's own name does. */
const PLAN_TYPE_KEY: Record<string, string> = {
    'Custom Installment': 'payment.type.feeStructure',
    Subscription: 'payment.type.subscription',
};

/**
 * Every learner of the course: the link they joined by, what they have paid and what is next.
 * The figures come from the Student Fees service, so they match that page.
 */
const CoursePaymentsDialog = ({
    packageSessionIds,
    onClose,
}: {
    packageSessionIds: string[];
    onClose: () => void;
}) => {
    const { t } = useTranslation('studyLibraryCourseDetailsInviteDetailsComponent');
    const instituteDetails = useInstituteDetailsStore((s) => s.instituteDetails);
    const currency = resolveInstituteCurrency(instituteDetails) || '';
    const [status, setStatus] = useState<FeeStatus | null>(null);
    const [searchText, setSearchText] = useState('');
    const [page, setPage] = useState(0);
    const [selected, setSelected] = useState<FeeLearner | null>(null);
    const search = useDebouncedValue(searchText.trim(), 400);

    const scope = { package_session_ids: packageSessionIds };
    const filter = {
        ...scope,
        search: search || undefined,
        statuses: status ? [status] : undefined,
    };
    const summary = useQuery({
        queryKey: ['student-fees-summary', instituteDetails?.id, scope],
        queryFn: () => fetchFeeSummary(scope),
        staleTime: STALE,
        retry: 1,
    });
    const learners = useQuery({
        queryKey: ['student-fees-learners', instituteDetails?.id, filter, page, PAGE_SIZE],
        queryFn: () => fetchFeeLearners(filter, page, PAGE_SIZE),
        staleTime: STALE,
        placeholderData: (previous) => previous,
        retry: 1,
    });

    const countOf = (key: FeeStatus) =>
        summary.data?.statuses.find((s) => s.status === key)?.learners ?? 0;
    const totals = summary.data?.money ?? [];
    const figures = [
        { key: 'paid', value: moneyAcross(totals, (m) => m.paid, currency), tone: '' },
        {
            key: 'overdue',
            value: moneyAcross(totals, (m) => m.overdue, currency),
            tone: totals.some((m) => m.overdue > 0) ? 'text-danger-600' : '',
        },
        { key: 'pending', value: moneyAcross(totals, (m) => m.pending, currency), tone: '' },
    ];

    const joinedBy = (l: FeeLearner) => {
        if (!l.course_name) return null;
        const typeKey = PLAN_TYPE_KEY[l.payment_type ?? ''];
        return [
            t('payments.via', { name: isolate(l.course_name) }),
            typeKey && t(typeKey),
            l.plan_count > 1 && t('price.more', { count: l.plan_count - 1 }),
        ]
            .filter(Boolean)
            .join(' · ');
    };

    const amountOf = (value: number, l: FeeLearner) => isolate(money(value, l.currency, currency));

    const next = (l: FeeLearner) => {
        if (l.status === 'OVERDUE') {
            const amount = amountOf(l.overdue, l);
            return l.overdue_since
                ? t('payments.overdueSince', { amount, date: isolate(formatDay(l.overdue_since)) })
                : t('payments.overdueNow', { amount });
        }
        if (l.next_due_date && l.next_due_amount) {
            return t('payments.due', {
                amount: amountOf(l.next_due_amount, l),
                date: isolate(formatDay(l.next_due_date)),
            });
        }
        return t(`payments.status.${l.status}`);
    };

    const rows = learners.data?.content ?? [];

    return (
        <StudentSidebarProvider>
            <MyDialog
                open
                onOpenChange={(open) => !open && onClose()}
                heading={t('payments.button')}
                dialogWidth="max-w-2xl"
            >
                <div className="space-y-3">
                    {summary.data && (
                        <dl className="flex flex-wrap gap-x-5 gap-y-1 text-body">
                            {figures.map(({ key, value, tone }) => (
                                <div key={key} className="flex gap-1.5">
                                    <dt className="text-neutral-600">{t(`payments.${key}`)}</dt>
                                    <dd
                                        className={cn(
                                            'font-semibold tabular-nums text-neutral-800',
                                            tone
                                        )}
                                    >
                                        <bdi>{value}</bdi>
                                    </dd>
                                </div>
                            ))}
                        </dl>
                    )}
                    <div className="flex flex-wrap gap-2">
                        <div className="min-w-40 flex-1">
                            <SearchField
                                value={searchText}
                                onChange={(e) => {
                                    setSearchText(e.target.value);
                                    setPage(0);
                                }}
                                placeholder={t('payments.search')}
                                aria-label={t('payments.search')}
                            />
                        </div>
                        {summary.data && (
                            <Select
                                value={status ?? ALL}
                                onValueChange={(key) => {
                                    setStatus(key === ALL ? null : (key as FeeStatus));
                                    setPage(0);
                                }}
                            >
                                <SelectTrigger
                                    className="w-full sm:w-56"
                                    aria-label={t('payments.filter')}
                                >
                                    <SelectValue />
                                </SelectTrigger>
                                <SelectContent>
                                    {[
                                        ALL,
                                        ...FEE_STATUSES.filter(
                                            (s) => countOf(s) > 0 || s === status
                                        ),
                                    ].map((key) => (
                                        <SelectItem key={key} value={key}>
                                            {t(`payments.status.${key}`)} (
                                            {formatNumber(
                                                key === ALL
                                                    ? summary.data.learners
                                                    : countOf(key as FeeStatus)
                                            )}
                                            )
                                        </SelectItem>
                                    ))}
                                </SelectContent>
                            </Select>
                        )}
                    </div>

                    {learners.isPending ? (
                        <div aria-busy="true" className="space-y-2">
                            {[0, 1, 2].map((i) => (
                                <Skeleton key={i} className="h-11 rounded-md" />
                            ))}
                        </div>
                    ) : learners.isError ? (
                        <ErrorState
                            message={t('payments.loadError')}
                            onRetry={() => void learners.refetch()}
                            retrying={learners.isFetching}
                        />
                    ) : rows.length === 0 ? (
                        <p className="py-6 text-center text-body text-neutral-600">
                            {t(search || status ? 'payments.noMatch' : 'payments.empty')}
                        </p>
                    ) : (
                        <ul className="divide-y divide-neutral-100 border-y border-neutral-200">
                            {rows.map((l) => (
                                <li key={l.user_id}>
                                    <button
                                        type="button"
                                        className="flex w-full flex-wrap items-center gap-x-4 gap-y-0.5 px-1 py-2 text-start hover:bg-neutral-50 focus:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                                        onClick={() => setSelected(l)}
                                    >
                                        <span className="min-w-40 flex-1">
                                            <span className="block truncate text-body font-medium text-neutral-800">
                                                {l.full_name || l.email || l.mobile_number || '—'}
                                            </span>
                                            {joinedBy(l) && (
                                                <span
                                                    className="block truncate text-caption text-neutral-600"
                                                    title={joinedBy(l) ?? undefined}
                                                >
                                                    {joinedBy(l)}
                                                </span>
                                            )}
                                        </span>
                                        <span className="sm:text-end">
                                            {l.total > 0 && (
                                                <span className="block text-body tabular-nums text-neutral-800">
                                                    {l.pending > 0
                                                        ? t('payments.paidOf', {
                                                              paid: amountOf(l.paid, l),
                                                              total: amountOf(l.total, l),
                                                          })
                                                        : t('payments.paidAmount', {
                                                              amount: amountOf(l.paid, l),
                                                          })}
                                                </span>
                                            )}
                                            {!(l.status === 'PAID' && l.total > 0) && (
                                                <span
                                                    className={cn(
                                                        'block text-caption',
                                                        NEXT_TONE[l.status]
                                                    )}
                                                >
                                                    {next(l)}
                                                </span>
                                            )}
                                        </span>
                                    </button>
                                </li>
                            ))}
                        </ul>
                    )}
                    {!!learners.data && learners.data.total_pages > 1 && (
                        <MyPagination
                            currentPage={page}
                            totalPages={learners.data.total_pages}
                            onPageChange={setPage}
                            totalElements={learners.data.total_elements}
                            pageSize={learners.data.size}
                        />
                    )}
                </div>
            </MyDialog>
            <DueLearnerDetailSheet
                learner={selected && asBalanceLearner(selected)}
                open={!!selected}
                onOpenChange={(open) => !open && setSelected(null)}
            />
        </StudentSidebarProvider>
    );
};

export default CoursePaymentsDialog;
