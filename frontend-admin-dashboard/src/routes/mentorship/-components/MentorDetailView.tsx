import { useMemo, useState } from 'react';
import { CalendarPlus, CaretRight, ChatCircle, Eye, Star, UserPlus } from '@phosphor-icons/react';
import { Link, useNavigate } from '@tanstack/react-router';
import type { ColumnDef } from '@tanstack/react-table';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { MyButton } from '@/components/design-system/button';
import { MyTable } from '@/components/design-system/table';
import { StatusChips } from '@/components/design-system/chips';
import { TabCount, Tabs, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { Skeleton } from '@/components/ui/skeleton';
import { instituteTerms } from '@/components/shared/crm-enhance/institute-terms';
import {
    useMentorAvailability,
    useMentorDashboard,
    useMentorFeedback,
    useMentorMentees,
} from '../-hooks/use-mentorship';
import { MentorAvatar } from './MentorAvatar';
import { MentorSessionsPanel } from './MentorSessionsPanel';
import { MenteeDetailSheet } from './MenteeDetailSheet';
import { ScheduleSessionDialog } from './ScheduleSessionDialog';
import { AssignMenteesDialog } from './AssignMenteesDialog';
import { AvailabilitySummary, DAY_ORDER } from './MentorAvailabilitySummary';
import { createDirectConversation, describeDirectChatError } from '@/services/chat/chatApi';
import { reportApiError } from '@/lib/report-api-error';
import { useChatEnabled } from '@/hooks/use-chat-enabled';
import { messageActionTitle } from '../-utils/chat-availability';
import type { MenteeDTO, MentorDTO, MentorFeedbackDTO } from '../-types/mentorship-types';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { EmptyState, ErrorState } from '@/components/design-system/empty-state';
import { SectionCard } from '@/components/design-system/section-card';
import { BarRow } from '@/components/design-system/bar-row';
import { PageTitle } from '@/components/design-system/page-header';
import { SearchField } from '@/components/design-system/search-field';

export type MentorDetailTab = 'overview' | 'students' | 'availability' | 'sessions' | 'feedback';

const buildTabs = (t: TFunction): { key: MentorDetailTab; label: string }[] => [
    { key: 'overview', label: t('tabs.overview') },
    { key: 'students', label: t('tabs.students') },
    { key: 'availability', label: t('tabs.availability') },
    { key: 'sessions', label: t('tabs.sessions') },
    { key: 'feedback', label: t('tabs.feedback') },
];

/**
 * Everything an admin needs about one mentor, assembled from data that already
 * exists: the mentor row itself (profile, email, capacity, rating), their assigned
 * students, their availability, and their sessions — the last of which reuses the
 * very same sessions panel as the standalone screen, scoped to this mentor.
 *
 * The mentor comes out of the dashboard query the list screen already loaded, so
 * arriving here costs no extra request and this stays a view, not a data path.
 */
export function MentorDetailView({
    mentorId,
    instituteId,
    tab,
    onTabChange,
}: {
    mentorId: string;
    instituteId: string | undefined;
    tab: MentorDetailTab;
    onTabChange: (tab: MentorDetailTab) => void;
}) {
    const { t } = useTranslation('mentorshipMentorDetailView');
    const { data, isLoading, isError, refetch } = useMentorDashboard(instituteId);
    const mentor = (data?.mentors ?? []).find((m) => m.id === mentorId) ?? null;

    const mentees = useMentorMentees(mentor?.id, instituteId);
    const availability = useMentorAvailability(mentor?.id, instituteId);
    const feedback = useMentorFeedback(tab === 'feedback' ? mentor?.id : undefined, instituteId);

    // Header actions open the same dialogs the mentor list and the Students tab use.
    const [assignOpen, setAssignOpen] = useState(false);
    const [scheduleOpen, setScheduleOpen] = useState(false);

    const setTab = onTabChange;
    const TABS = useMemo(() => buildTabs(t), [t]);

    if (isLoading) {
        return (
            <div className="flex flex-col gap-4">
                <Skeleton className="h-6 w-48" />
                <Skeleton className="h-20 w-full rounded-lg" />
                <Skeleton className="h-64 w-full rounded-lg" />
            </div>
        );
    }

    if (isError || !mentor) {
        return (
            <div className="flex flex-col gap-4">
                <Breadcrumb name={null} t={t} />
                {isError ? (
                    <ErrorState title={t('errorLoad')} onRetry={() => refetch()} />
                ) : (
                    <EmptyState
                        title={t('errorGone')}
                        action={
                            <MyButton asChild buttonType="secondary" scale="medium">
                                <Link to="/mentorship/mentors">{t('backToMentors')}</Link>
                            </MyButton>
                        }
                    />
                )}
            </div>
        );
    }

    const assigned = mentor.assigned_student_count ?? 0;
    const cap = mentor.max_mentees ?? null;
    const name = mentor.display_name || mentor.name || t('mentorFallback');
    const menteeCount = mentees.data?.length ?? assigned;
    const feedbackCount = mentor.rating_count ?? 0;
    const rated = mentor.average_rating != null && feedbackCount > 0;
    const full = cap != null && cap > 0 && assigned >= cap;

    return (
        <div className="flex flex-col gap-5">
            <Breadcrumb name={name} t={t} />

            <div className="flex flex-wrap items-start justify-between gap-4">
                <div className="flex min-w-0 items-center gap-4">
                    <MentorAvatar
                        fileId={mentor.profile_image_file_id || mentor.profile_pic_file_id}
                        name={name}
                        className="size-16 text-title"
                    />
                    <div className="flex min-w-0 flex-col gap-0.5">
                        <span className="flex flex-wrap items-center gap-2">
                            <PageTitle>{name}</PageTitle>
                            <StatusChips
                                status={
                                    (mentor.status || 'ACTIVE').toUpperCase() === 'ACTIVE'
                                        ? 'ACTIVE'
                                        : 'INACTIVE'
                                }
                            />
                        </span>
                        <span className="text-body text-neutral-600">
                            {[
                                mentor.title || t('roleFallback'),
                                mentor.email,
                                t(mentor.is_discoverable ? 'headerListed' : 'headerHidden', {
                                    learners: instituteTerms().learners.toLowerCase(),
                                }),
                            ]
                                .filter(Boolean)
                                .join(' · ')}
                        </span>
                    </div>
                </div>
                <div className="flex flex-wrap items-center gap-2">
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="medium"
                        onClick={() => setAssignOpen(true)}
                        disable={!instituteId}
                    >
                        <UserPlus size={18} /> {t('assignStudentsButton')}
                    </MyButton>
                    <MyButton
                        type="button"
                        buttonType="primary"
                        scale="medium"
                        onClick={() => setScheduleOpen(true)}
                        title={t('scheduleSessionTitle')}
                    >
                        <CalendarPlus size={18} /> {t('headerScheduleButton')}
                    </MyButton>
                </div>
            </div>

            <Tabs value={tab} onValueChange={(next) => setTab(next as MentorDetailTab)}>
                <TabsList variant="line" aria-label={t('navAriaLabel')}>
                    {TABS.map((item) => {
                        const count =
                            item.key === 'students'
                                ? menteeCount
                                : item.key === 'feedback'
                                  ? feedbackCount
                                  : null;
                        return (
                            <TabsTrigger key={item.key} value={item.key}>
                                {item.label}
                                {count ? <TabCount>{count}</TabCount> : null}
                            </TabsTrigger>
                        );
                    })}
                </TabsList>
            </Tabs>

            {tab === 'overview' && (
                <div className="flex flex-col gap-5">
                    <StatStrip>
                        <Stat
                            tone={full ? 'danger' : 'neutral'}
                            label={t('statAssignedStudents')}
                            value={cap ? `${assigned}/${cap}` : assigned}
                            hint={
                                cap
                                    ? full
                                        ? t('statAtCapacity')
                                        : t('statPlacesOpen', {
                                              count: Math.max(0, cap - assigned),
                                          })
                                    : t('statNoLimit')
                            }
                            onClick={() => setTab('students')}
                        />
                        <Stat
                            label={t('statAverageRating')}
                            value={rated ? (mentor.average_rating as number).toFixed(1) : '—'}
                            onClick={() => setTab('feedback')}
                        />
                        <Stat
                            label={t('statRatedSessions')}
                            value={feedbackCount}
                            onClick={() => setTab('feedback')}
                        />
                    </StatStrip>

                    <div className="grid grid-cols-1 items-start gap-4 lg:grid-cols-5">
                        <SectionCard
                            className="h-full lg:col-span-3"
                            title={t('mentorInformationHeading')}
                        >
                            <dl className="flex flex-col divide-y divide-neutral-100">
                                <Fact
                                    label={t('factExpertise')}
                                    value={
                                        (mentor.expertise_tags?.length ?? 0) > 0
                                            ? (mentor.expertise_tags ?? []).join(', ')
                                            : null
                                    }
                                />
                                <Fact
                                    label={t('factSessionDuration')}
                                    value={
                                        availability.data?.duration_minutes
                                            ? t('sessionMinutes', {
                                                  count: availability.data.duration_minutes,
                                              })
                                            : null
                                    }
                                />
                                <Fact
                                    label={t('factMaximumCapacity')}
                                    value={cap ? `${cap}` : t('unlimited')}
                                />
                                <Fact
                                    label={t('factDiscoverable')}
                                    value={
                                        mentor.is_discoverable
                                            ? t('discoverableYes')
                                            : t('discoverableNo')
                                    }
                                />
                                <Fact
                                    label={t('factBookingPage')}
                                    value={
                                        mentor.booking_page_slug ? (
                                            t('bookingPageReady')
                                        ) : (
                                            <span className="text-warning-700">
                                                {t('bookingPageMissing')}
                                            </span>
                                        )
                                    }
                                />
                                <Fact
                                    label={t('factGoogleCalendar')}
                                    value={
                                        mentor.google_connected
                                            ? t('googleConnected')
                                            : t('googleNotConnected')
                                    }
                                />
                            </dl>
                            {mentor.bio && (
                                <p className="border-t border-neutral-100 pt-3 text-body text-neutral-700">
                                    {mentor.bio}
                                </p>
                            )}
                        </SectionCard>

                        <SectionCard
                            className="h-full lg:col-span-2"
                            title={t('availabilityThisWeekHeading')}
                            actions={
                                <MyButton
                                    type="button"
                                    buttonType="text"
                                    scale="small"
                                    onClick={() => setTab('availability')}
                                >
                                    {t('viewFullAvailability')}
                                </MyButton>
                            }
                        >
                            {availability.isLoading ? (
                                <Skeleton className="h-16 w-full rounded-md" />
                            ) : availability.isError ? (
                                <p className="text-body text-neutral-600">{t('noBookingSetup')}</p>
                            ) : (
                                <AvailabilitySummary page={availability.data} />
                            )}
                        </SectionCard>
                    </div>
                </div>
            )}

            {tab === 'students' && (
                <MentorStudentsTab
                    instituteId={instituteId}
                    mentor={mentor}
                    mentees={mentees.data ?? []}
                    isLoading={mentees.isLoading}
                />
            )}

            {tab === 'availability' && (
                <SectionCard title={t('weeklyHoursHeading')}>
                    {availability.isLoading ? (
                        <Skeleton className="h-24 w-full rounded-md" />
                    ) : availability.isError ? (
                        <p className="text-body text-neutral-600">{t('noBookingSetup')}</p>
                    ) : (
                        <FullAvailability page={availability.data} t={t} />
                    )}
                </SectionCard>
            )}

            {tab === 'sessions' && (
                // The same panel as the Sessions screen, scoped to this mentor — upcoming,
                // completed, cancelled and no-shows all filterable, with full history.
                <MentorSessionsPanel instituteId={instituteId} mentorId={mentor.id} />
            )}

            {tab === 'feedback' && (
                <FeedbackTab
                    loading={feedback.isLoading}
                    items={feedback.data ?? []}
                    average={rated ? (mentor.average_rating as number) : null}
                    count={feedbackCount}
                />
            )}

            {instituteId && (
                <AssignMenteesDialog
                    instituteId={instituteId}
                    mentor={mentor}
                    open={assignOpen}
                    onOpenChange={setAssignOpen}
                />
            )}
            <ScheduleSessionDialog
                instituteId={instituteId}
                open={scheduleOpen}
                onOpenChange={setScheduleOpen}
                mentor={mentor}
            />
        </div>
    );
}

/**
 * Learner ratings: a summary built from the ratings already fetched for this tab,
 * then every comment. Nothing extra is requested.
 */
function FeedbackTab({
    loading,
    items,
    average,
    count,
}: {
    loading: boolean;
    items: MentorFeedbackDTO[];
    average: number | null;
    count: number;
}) {
    const { t } = useTranslation('mentorshipMentorDetailView');
    if (loading) return <Skeleton className="h-24 w-full rounded-md" />;
    if (items.length === 0) {
        return <EmptyState compact title={t('noFeedbackYet')} />;
    }
    const stars = [5, 4, 3, 2, 1].map((n) => ({
        n,
        count: items.filter((f) => Math.round(f.rating) === n).length,
    }));
    const peak = Math.max(1, ...stars.map((s) => s.count));
    return (
        <div className="grid grid-cols-1 items-start gap-4 lg:grid-cols-5">
            <SectionCard
                className="lg:col-span-2"
                bodyClassName="flex flex-col gap-4"
                title={t('ratingSummaryHeading')}
            >
                <div className="flex items-center gap-3">
                    <span className="text-h1 font-semibold tabular-nums text-neutral-900">
                        {average == null ? '—' : average.toFixed(1)}
                    </span>
                    <span className="flex flex-col">
                        <span className="flex items-center gap-0.5">
                            {[1, 2, 3, 4, 5].map((n) => (
                                <Star
                                    key={n}
                                    size={16}
                                    weight="fill"
                                    className={
                                        average != null && n <= Math.round(average)
                                            ? 'text-warning-500'
                                            : 'text-neutral-300'
                                    }
                                />
                            ))}
                        </span>
                        <span className="text-caption text-neutral-500">
                            {t('ratingSummaryFrom', { count })}
                        </span>
                    </span>
                </div>
                <div className="-my-1.5">
                    {stars.map((s) => (
                        <BarRow
                            key={s.n}
                            label={
                                <span className="flex items-center gap-1 tabular-nums">
                                    {s.n}
                                    <Star size={13} className="text-warning-500" />
                                </span>
                            }
                            value={s.count}
                            max={peak}
                        />
                    ))}
                </div>
            </SectionCard>
            <SectionCard
                className="lg:col-span-3"
                title={t('whatLearnersSaidHeading', {
                    learners: instituteTerms().learners.toLowerCase(),
                })}
            >
                <ul className="-my-2.5 flex flex-col divide-y divide-neutral-100">
                    {items.map((f) => (
                        <li key={f.id} className="flex flex-col gap-1 py-2.5">
                            <div className="flex items-center justify-between gap-2">
                                <span className="truncate text-body font-medium text-neutral-900">
                                    {f.student_name || ''}
                                </span>
                                <span className="flex shrink-0 items-center gap-1 text-caption tabular-nums text-neutral-700">
                                    <Star size={12} weight="fill" className="text-warning-500" />
                                    {f.rating}/5
                                </span>
                            </div>
                            {f.comment && <p className="text-body text-neutral-700">{f.comment}</p>}
                        </li>
                    ))}
                </ul>
            </SectionCard>
        </div>
    );
}

/**
 * A mentor's assigned students, as a table.
 *
 * Its own component so the search box and the open-student state can use hooks: the
 * parent returns early while the mentor is still loading, and hooks declared after
 * those returns would run in a different order on the next render.
 *
 * Clicking a student opens the side sheet rather than navigating away — an admin
 * reviewing a mentor's roster is comparing students, and losing the table each time
 * turned that into a back-button loop.
 */
function MentorStudentsTab({
    instituteId,
    mentor,
    mentees,
    isLoading,
}: {
    instituteId: string | undefined;
    mentor: MentorDTO;
    mentees: MenteeDTO[];
    isLoading: boolean;
}) {
    const { t } = useTranslation('mentorshipMentorDetailView');
    const [search, setSearch] = useState('');
    const [assignOpen, setAssignOpen] = useState(false);
    const [openMentee, setOpenMentee] = useState<MenteeDTO | null>(null);
    const [scheduleFor, setScheduleFor] = useState<MenteeDTO | null>(null);
    const [messagingId, setMessagingId] = useState<string | null>(null);
    const navigate = useNavigate();
    // In-App Messages is off until an institute switches it on. Staff see the action
    // disabled-and-explained rather than hidden — they're who can turn it on.
    const chat = useChatEnabled();

    const query = search.trim().toLowerCase();
    const visible = useMemo(
        () =>
            query
                ? mentees.filter((m) =>
                      [m.name, m.email, m.mobile_number].some((f) =>
                          (f ?? '').toLowerCase().includes(query)
                      )
                  )
                : mentees,
        [mentees, query]
    );

    const message = async (mentee: MenteeDTO) => {
        setMessagingId(mentee.student_user_id);
        try {
            const conv = await createDirectConversation({
                targetUserId: mentee.student_user_id,
                targetUserName: mentee.name ?? undefined,
                targetUserRole: 'STUDENT',
            });
            navigate({ to: '/chat', search: { conversationId: conv.id } });
        } catch (error) {
            reportApiError(error, {
                feature: 'mentorship',
                tags: { 'mentorship.action': 'open-mentee-chat' },
                extra: { studentUserId: mentee.student_user_id },
                // A 403 here is permanent (chat off, or a role pair the institute
                // forbids) — "try again" would be a lie.
                fallbackMessage: describeDirectChatError(error, t('chatErrorFallback')),
            });
        } finally {
            setMessagingId(null);
        }
    };

    const columns = useMemo<ColumnDef<MenteeDTO>[]>(
        () => [
            {
                id: 'student',
                header: t('columnStudent'),
                size: 250,
                cell: ({ row }) => {
                    const m = row.original;
                    return (
                        <div className="flex min-w-0 items-center gap-3">
                            <MentorAvatar
                                fileId={m.profile_pic_file_id}
                                name={m.name}
                                className="size-9 shrink-0 text-caption"
                            />
                            <div className="flex min-w-0 flex-col">
                                <button
                                    type="button"
                                    onClick={() => setOpenMentee(m)}
                                    className="truncate text-start text-body font-medium text-neutral-900 hover:text-primary-600 hover:underline"
                                    title={t('openStudentProfileTitle')}
                                >
                                    {m.name || m.student_user_id}
                                </button>
                                {m.email && (
                                    <span className="truncate text-caption text-neutral-600">
                                        {m.email}
                                    </span>
                                )}
                            </div>
                        </div>
                    );
                },
            },
            {
                id: 'phone',
                header: t('columnPhone'),
                size: 140,
                cell: ({ row }) => (
                    <span className="text-body tabular-nums text-neutral-700">
                        {row.original.mobile_number || '—'}
                    </span>
                ),
            },
            {
                id: 'method',
                header: t('columnAssigned'),
                size: 130,
                cell: ({ row }) => (
                    <span className="text-body text-neutral-700">
                        {row.original.assignment_method === 'ROUND_ROBIN'
                            ? t('assignmentAutoAssigned')
                            : t('assignmentAssigned')}
                    </span>
                ),
            },
            {
                id: 'actions',
                header: t('columnActions'),
                size: 150,
                cell: ({ row }) => {
                    const m = row.original;
                    const label = m.name || t('defaultStudentLabel');
                    return (
                        <div className="flex items-center gap-1">
                            <MyButton
                                type="button"
                                buttonType="text"
                                scale="small"
                                layoutVariant="icon"
                                onClick={() => setOpenMentee(m)}
                                aria-label={t('viewStudentAriaLabel', { name: label })}
                                title={t('viewStudentTitle')}
                            >
                                <Eye size={18} />
                            </MyButton>
                            <MyButton
                                type="button"
                                buttonType="text"
                                scale="small"
                                layoutVariant="icon"
                                onClick={() => setScheduleFor(m)}
                                aria-label={t('scheduleSessionAriaLabel', { name: label })}
                                title={t('scheduleSessionTitle')}
                            >
                                <CalendarPlus size={18} />
                            </MyButton>
                            <MyButton
                                type="button"
                                buttonType="text"
                                scale="small"
                                layoutVariant="icon"
                                onClick={() => message(m)}
                                disable={!chat.enabled || messagingId === m.student_user_id}
                                aria-label={t('messageStudentAriaLabel', { name: label })}
                                title={messageActionTitle(chat.enabled)}
                            >
                                <ChatCircle size={18} />
                            </MyButton>
                        </div>
                    );
                },
            },
        ],
        // eslint-disable-next-line react-hooks/exhaustive-deps
        [messagingId, chat.enabled, t]
    );

    if (isLoading) return <Skeleton className="h-24 w-full rounded-md" />;

    // The assign dialog lives outside the early return so it is reachable from
    // the empty state too — which used to just tell the admin to go somewhere
    // else ("assign students from the mentor list") with no way to get there.
    const assignDialog = instituteId ? (
        <AssignMenteesDialog
            instituteId={instituteId}
            mentor={mentor}
            open={assignOpen}
            onOpenChange={setAssignOpen}
        />
    ) : null;

    if (mentees.length === 0) {
        return (
            <>
                <EmptyState
                    title={t('emptyStudentsHeading')}
                    description={t('emptyStudentsSubheading')}
                    action={
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="medium"
                            onClick={() => setAssignOpen(true)}
                            disable={!instituteId}
                        >
                            <UserPlus size={18} /> {t('assignStudentsButton')}
                        </MyButton>
                    }
                />
                {assignDialog}
            </>
        );
    }

    return (
        <div className="flex flex-col gap-3">
            <div className="flex flex-wrap items-center justify-between gap-3">
                <SearchField
                    value={search}
                    onChange={(e: React.ChangeEvent<HTMLInputElement>) => setSearch(e.target.value)}
                    placeholder={t('searchPlaceholder')}
                />
                <div className="flex items-center gap-3">
                    <span className="text-body text-neutral-600">
                        {query
                            ? t('matchCount', { visible: visible.length, count: mentees.length })
                            : t('studentCount', { count: mentees.length })}
                    </span>
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="small"
                        onClick={() => setAssignOpen(true)}
                        disable={!instituteId}
                    >
                        <UserPlus size={16} /> {t('assignStudentsButton')}
                    </MyButton>
                </div>
            </div>

            {visible.length === 0 ? (
                <EmptyState
                    compact
                    title={t('noSearchMatch', { search: search.trim() })}
                    action={
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="small"
                            onClick={() => setSearch('')}
                        >
                            {t('clearSearchButton')}
                        </MyButton>
                    }
                />
            ) : (
                <div>
                    <MyTable<MenteeDTO>
                        data={{
                            content: visible,
                            total_pages: 1,
                            page_no: 0,
                            page_size: visible.length,
                            total_elements: visible.length,
                            last: true,
                        }}
                        columns={columns}
                        isLoading={false}
                        error={null}
                        currentPage={0}
                        scrollable
                    />
                </div>
            )}

            <MenteeDetailSheet
                mentee={openMentee}
                instituteId={instituteId}
                open={!!openMentee}
                onOpenChange={(o) => {
                    if (!o) setOpenMentee(null);
                }}
                mentor={mentor}
            />

            <ScheduleSessionDialog
                instituteId={instituteId}
                open={!!scheduleFor}
                onOpenChange={(o) => {
                    if (!o) setScheduleFor(null);
                }}
                mentor={mentor}
                student={
                    scheduleFor
                        ? { user_id: scheduleFor.student_user_id, name: scheduleFor.name }
                        : null
                }
            />

            {assignDialog}
        </div>
    );
}

function Breadcrumb({ name, t }: { name: string | null; t: TFunction }) {
    return (
        <nav className="flex items-center gap-1.5 text-caption text-neutral-600">
            <Link to="/mentorship/mentors" className="hover:text-neutral-900 hover:underline">
                {t('breadcrumbMentorsLink')}
            </Link>
            <CaretRight size={11} weight="bold" className="text-neutral-400 rtl:rotate-180" />
            <span className="text-neutral-900">{name ?? t('breadcrumbDefaultLabel')}</span>
        </nav>
    );
}

function Fact({ label, value }: { label: string; value?: React.ReactNode }) {
    return (
        <div className="flex items-start justify-between gap-3 py-2">
            <dt className="shrink-0 text-body text-neutral-600">{label}</dt>
            <dd className="min-w-0 text-end text-body text-neutral-900">
                {value || <span className="text-neutral-500">—</span>}
            </dd>
        </div>
    );
}

const DAY_LABEL_KEYS: Record<string, string> = {
    MONDAY: 'dayMonday',
    TUESDAY: 'dayTuesday',
    WEDNESDAY: 'dayWednesday',
    THURSDAY: 'dayThursday',
    FRIDAY: 'dayFriday',
    SATURDAY: 'daySaturday',
    SUNDAY: 'daySunday',
};

/** Every configured day, including the ones with no hours — the gaps are the point. */
function FullAvailability({
    page,
    t,
}: {
    page?: {
        availability?: {
            weekly_windows?: { day_of_week: string; start_time: string; end_time: string }[];
        } | null;
        duration_minutes?: number | null;
        timezone?: string | null;
    } | null;
    t: TFunction;
}) {
    const windows = page?.availability?.weekly_windows ?? [];

    return (
        <div className="flex flex-col gap-2">
            {DAY_ORDER.map((day) => {
                const ranges = windows.filter((w) => w.day_of_week === day);
                return (
                    <div
                        key={day}
                        className="flex items-baseline gap-3 border-b border-neutral-100 pb-2 text-body"
                    >
                        <span className="w-28 shrink-0 capitalize text-neutral-900">
                            {t(DAY_LABEL_KEYS[day] ?? day)}
                        </span>
                        <span
                            className={
                                ranges.length === 0
                                    ? 'text-neutral-500'
                                    : 'tabular-nums text-neutral-700'
                            }
                        >
                            {ranges.length === 0
                                ? t('unavailableLabel')
                                : ranges.map((r) => `${r.start_time} – ${r.end_time}`).join(', ')}
                        </span>
                    </div>
                );
            })}
            <span className="pt-1 text-caption text-neutral-600">
                {page?.duration_minutes
                    ? t('sessionsLengthMinutes', { count: page.duration_minutes })
                    : t('defaultLength')}
                {page?.timezone ? ` · ${page.timezone}` : ''}
            </span>
        </div>
    );
}
