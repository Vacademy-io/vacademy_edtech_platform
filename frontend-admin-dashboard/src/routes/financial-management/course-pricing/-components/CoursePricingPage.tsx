import { Fragment, useMemo, useState } from 'react';
import { Link } from '@tanstack/react-router';
import { useQuery } from '@tanstack/react-query';
import type { ColumnDef } from '@tanstack/react-table';
import { useTranslation } from 'react-i18next';
import { EmptyState, ErrorState } from '@/components/design-system/empty-state';
import { MyButton } from '@/components/design-system/button';
import { MyPagination } from '@/components/design-system/pagination';
import { MyTable } from '@/components/design-system/table';
import { PageHeader } from '@/components/design-system/page-header';
import { SearchField } from '@/components/design-system/search-field';
import { Segmented } from '@/components/design-system/segmented';
import { StatusPill } from '@/components/design-system/status-chips';
import {
    getTerminology,
    getTerminologyPlural,
} from '@/components/common/layout-container/sidebar/utils';
import { ContentTerms, RoleTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { formatNumber } from '@/lib/formatters';
import {
    paymentTypeLabel,
    priceRangeText,
} from '@/routes/study-library/courses/course-details/-components/invite-links/invite-payment-summary';
import { fetchCoursePricing, type CoursePricing } from '../-services/course-pricing';
import { countViews, filterCourses, type PricingView } from '../-utils/course-pricing';

const PAGE_SIZE = 20;
const VIEWS: PricingView[] = ['all', 'paid', 'free', 'check'];

/** Every course in one list: what it costs, how people join, and what looks wrong. */
export function CoursePricingPage() {
    const { t } = useTranslation('coursePricing');
    const { t: tInvite } = useTranslation('studyLibraryCourseDetailsInviteDetailsComponent');
    const [view, setView] = useState<PricingView>('all');
    const [search, setSearch] = useState('');
    const [page, setPage] = useState(0);

    // Always read again on opening: prices are changed on the course page, one click away.
    const query = useQuery({
        queryKey: ['COURSE_PRICING'],
        queryFn: fetchCoursePricing,
        staleTime: 0,
    });

    const courses = useMemo(() => query.data ?? [], [query.data]);
    const counts = useMemo(() => countViews(courses), [courses]);
    const shown = useMemo(() => filterCourses(courses, view, search), [courses, view, search]);
    const totalPages = Math.ceil(shown.length / PAGE_SIZE);
    const pageNo = Math.min(page, Math.max(totalPages - 1, 0));

    const columns = useMemo<ColumnDef<CoursePricing>[]>(() => {
        const priceOf = ({ types, prices }: CoursePricing) => {
            const free = types.includes('FREE') ? tInvite('payment.type.free') : '';
            if (!free && prices.length === 0) return '—';
            return (
                <>
                    {free}
                    {prices.map((p, i) => (
                        <Fragment key={p.currency}>
                            {(free || i > 0) && ' · '}
                            {/* A range reads low to high in Arabic too. */}
                            <bdi dir="ltr">{priceRangeText(p.min, p.max, p.currency)}</bdi>
                        </Fragment>
                    ))}
                </>
            );
        };
        return [
            {
                id: 'course',
                header: getTerminology(ContentTerms.Course, SystemTerms.Course),
                size: 260,
                cell: ({ row: { original: course } }) => (
                    <div className="min-w-0">
                        <Link
                            to="/study-library/courses/course-details"
                            search={{ courseId: course.course_id }}
                            className="line-clamp-2 font-medium text-neutral-900 hover:text-primary-600 hover:underline"
                            title={course.course_name ?? undefined}
                        >
                            {course.course_name || '—'}
                        </Link>
                        {course.batch_count > 1 && (
                            <p className="text-caption text-neutral-600">
                                {t('batches', { count: course.batch_count })}
                            </p>
                        )}
                    </div>
                ),
            },
            {
                id: 'price',
                header: t('columns.price'),
                size: 180,
                cell: ({ row }) => <span className="font-medium">{priceOf(row.original)}</span>,
            },
            {
                id: 'ways',
                header: t('columns.ways'),
                size: 220,
                cell: ({ row: { original: course } }) => (
                    <div>
                        <p>
                            {course.types
                                .map((type) => paymentTypeLabel(tInvite, type))
                                .join(', ') || '—'}
                        </p>
                        {course.total_links > 0 && (
                            <p className="text-caption text-neutral-600">
                                {course.open_links < course.total_links
                                    ? t('openOf', {
                                          open: course.open_links,
                                          total: course.total_links,
                                      })
                                    : t('links', { count: course.total_links })}
                            </p>
                        )}
                    </div>
                ),
            },
            {
                id: 'learners',
                header: () => (
                    <div className="text-end">
                        {getTerminologyPlural(RoleTerms.Learner, SystemTerms.Learner)}
                    </div>
                ),
                size: 100,
                cell: ({ row }) => (
                    <div className="text-end tabular-nums">
                        {formatNumber(row.original.learner_count)}
                    </div>
                ),
            },
            {
                id: 'check',
                header: t('columns.check'),
                size: 190,
                cell: ({ row }) =>
                    row.original.checks.length > 0 ? (
                        <div className="flex flex-col gap-1">
                            {row.original.checks.map((check) => (
                                <StatusPill key={check} tone="warning">
                                    {t(`checks.${check}`)}
                                </StatusPill>
                            ))}
                        </div>
                    ) : (
                        <span className="text-neutral-500">—</span>
                    ),
            },
        ];
    }, [t, tInvite]);

    const isNarrowed = view !== 'all' || search.trim() !== '';

    return (
        <div className="flex flex-col gap-5">
            <PageHeader title={t('title')} description={t('description')} />

            {query.isError && !query.data ? (
                <ErrorState
                    title={t('loadError')}
                    onRetry={() => query.refetch()}
                    retrying={query.isFetching}
                />
            ) : !query.isPending && courses.length === 0 ? (
                <EmptyState title={t('empty.title')} description={t('empty.description')} />
            ) : (
                <>
                    <div className="flex flex-wrap items-center gap-2">
                        <SearchField
                            value={search}
                            onChange={(e) => {
                                setSearch(e.target.value);
                                setPage(0);
                            }}
                            onClear={() => setSearch('')}
                            placeholder={t('search')}
                            aria-label={t('search')}
                        />
                        <Segmented
                            label={t('viewLabel')}
                            value={view}
                            onChange={(next) => {
                                setView(next);
                                setPage(0);
                            }}
                            options={VIEWS.map((value) => ({
                                value,
                                label: t(`views.${value}`),
                                count: query.isPending ? null : counts[value],
                            }))}
                        />
                    </div>

                    {!query.isPending && shown.length === 0 ? (
                        <EmptyState
                            title={t('noMatch')}
                            action={
                                isNarrowed && (
                                    <MyButton
                                        type="button"
                                        buttonType="secondary"
                                        onClick={() => {
                                            setSearch('');
                                            setView('all');
                                        }}
                                    >
                                        {t('clear')}
                                    </MyButton>
                                )
                            }
                        />
                    ) : (
                        <>
                            <MyTable<CoursePricing>
                                data={{
                                    content: shown.slice(
                                        pageNo * PAGE_SIZE,
                                        (pageNo + 1) * PAGE_SIZE
                                    ),
                                    total_pages: totalPages,
                                    page_no: pageNo,
                                    page_size: PAGE_SIZE,
                                    total_elements: shown.length,
                                    last: pageNo >= totalPages - 1,
                                }}
                                columns={columns}
                                isLoading={query.isPending}
                                error={null}
                                currentPage={pageNo}
                                scrollable
                            />
                            {totalPages > 1 && (
                                <MyPagination
                                    currentPage={pageNo}
                                    totalPages={totalPages}
                                    onPageChange={setPage}
                                    totalElements={shown.length}
                                    pageSize={PAGE_SIZE}
                                />
                            )}
                        </>
                    )}
                </>
            )}
        </div>
    );
}
