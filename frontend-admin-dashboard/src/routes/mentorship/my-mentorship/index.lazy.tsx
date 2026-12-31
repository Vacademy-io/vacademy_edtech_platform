import { useEffect, useMemo, useState } from 'react';
import { createLazyFileRoute, useNavigate } from '@tanstack/react-router';
import { isAxiosError } from 'axios';
import {
    CalendarPlus,
    ChatCircle,
    Clock,
    Copy,
    GoogleLogo,
    NotePencil,
} from '@phosphor-icons/react';
import { toast } from 'sonner';
import { useTranslation } from 'react-i18next';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { MyButton } from '@/components/design-system/button';
import { Skeleton } from '@/components/ui/skeleton';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { getInstituteId } from '@/constants/helper';
import { BASE_URL_LEARNER_DASHBOARD } from '@/constants/urls';
import { createDirectConversation, describeDirectChatError } from '@/services/chat/chatApi';
import { useMyMenteesPaged, useMyMentorProfile } from '../-hooks/use-mentorship';
import { MyPagination } from '@/components/design-system/pagination';
import { MyTable } from '@/components/design-system/table';
import type { ColumnDef } from '@tanstack/react-table';
import { StatStrip } from '@/components/shared/crm-enhance';
import { relativeDay, timeOfDay } from '../-utils/format-session-time';

const MENTEES_PAGE_SIZE = 20;
import { initiateMyGoogle } from '../-services/mentorship-service';
import type { MenteeDTO } from '../-types/mentorship-types';
import { MenteeDetailSheet } from '../-components/MenteeDetailSheet';
import { ScheduleSessionDialog } from '../-components/ScheduleSessionDialog';
import { AvailabilityDialog } from '../-components/AvailabilityDialog';
import { MyScheduleCard } from '../-components/MyScheduleCard';
import { MentorshipPageHeader } from '../-components/MentorshipPageHeader';
import { MentorAvatar } from '../-components/MentorAvatar';
import { RecordSessionDialog } from '../-components/RecordSessionDialog';
import { useMyAwaitingReview } from '../-hooks/use-mentorship';
import type { MentorSessionDTO } from '../-types/mentorship-types';
import { reportApiError } from '@/lib/report-api-error';
import { useChatEnabled } from '@/hooks/use-chat-enabled';
import { messageActionTitle } from '../-utils/chat-availability';
import { EmptyState, ErrorState } from '@/components/design-system/empty-state';
import { StatusPill } from '@/components/design-system/status-chips';
import { SectionCard } from '@/components/design-system/section-card';
import { SearchField } from '@/components/design-system/search-field';

export const Route = createLazyFileRoute('/mentorship/my-mentorship/')({
    component: MyMentorshipRoute,
});

function MyMentorshipRoute() {
    return (
        <LayoutContainer>
            <MyMentorshipPage />
        </LayoutContainer>
    );
}

/** The server answers 4xx to someone who is not a mentor here; no answer at all is a lost connection. */
const refusedAsNonMentor = (error: unknown) => {
    const status = isAxiosError(error) ? error.response?.status : undefined;
    return status !== undefined && status >= 400 && status < 500;
};

function MyMentorshipPage() {
    const { t, i18n } = useTranslation('mentorshipMyMentorshipIndex');
    const { t: tFormat } = useTranslation('mentorshipFormatSessionTimeUtils');
    const { setNavHeading } = useNavHeadingStore();
    useEffect(() => {
        setNavHeading(t('navHeading'));
    }, [setNavHeading, t]);

    const navigate = useNavigate();
    const instituteId = getInstituteId();
    const [menteePage, setMenteePage] = useState(0);
    const { data, isLoading, isError, refetch } = useMyMenteesPaged(
        instituteId,
        menteePage,
        MENTEES_PAGE_SIZE
    );
    const profileQuery = useMyMentorProfile(instituteId);
    const [messagingId, setMessagingId] = useState<string | null>(null);
    const [detailMentee, setDetailMentee] = useState<MenteeDTO | null>(null);
    const [connecting, setConnecting] = useState(false);
    const [availabilityOpen, setAvailabilityOpen] = useState(false);
    const [recordSession, setRecordSession] = useState<MentorSessionDTO | null>(null);
    const [menteeSearch, setMenteeSearch] = useState('');
    const [scheduleFor, setScheduleFor] = useState<MenteeDTO | null>(null);
    // The header's "Schedule 1:1" opens the same dialog without a learner picked.
    const [scheduleAny, setScheduleAny] = useState(false);
    const awaitingReview = useMyAwaitingReview(instituteId);
    // In-App Messages is off until an institute switches it on. A mentor sees the
    // action disabled-and-explained rather than hidden, so they can ask for it.
    const chat = useChatEnabled();

    const profile = profileQuery.data;

    // Search filters the loaded page rather than asking the server: the mentee endpoint
    // takes no query, and a mentor's list is small enough that the page in hand is the
    // list. The count below always says which of the two the numbers refer to.
    const allMentees = useMemo(() => data?.content ?? [], [data?.content]);
    const menteeQuery = menteeSearch.trim().toLowerCase();
    const mentees = useMemo(
        () =>
            menteeQuery
                ? allMentees.filter((m) =>
                      [m.name, m.email, m.mobile_number].some((f) =>
                          (f ?? '').toLowerCase().includes(menteeQuery)
                      )
                  )
                : allMentees,
        [allMentees, menteeQuery]
    );

    const connectGoogle = async () => {
        if (!instituteId) return;
        setConnecting(true);
        try {
            const { oauth_url } = await initiateMyGoogle(instituteId);
            window.location.href = oauth_url;
        } catch (error) {
            reportApiError(error, {
                feature: 'mentorship',
                tags: { 'mentorship.action': 'connect-google' },
                fallbackMessage: t('connectGoogleError'),
            });
            setConnecting(false);
        }
    };

    const myBookingUrl = profile?.booking_page_slug
        ? `${BASE_URL_LEARNER_DASHBOARD}/booking-response?instituteId=${instituteId}&slug=${profile.booking_page_slug}`
        : null;

    const copyMyBookingLink = async () => {
        if (!myBookingUrl) return;
        try {
            await navigator.clipboard.writeText(myBookingUrl);
            toast.success(t('bookingLink.copiedToast'));
        } catch {
            toast.error(t('bookingLink.copyFailedToast'));
        }
    };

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
                fallbackMessage: describeDirectChatError(error, t('chatError')),
            });
        } finally {
            setMessagingId(null);
        }
    };

    const menteeColumns = useMemo<ColumnDef<MenteeDTO>[]>(
        () => [
            {
                id: 'student',
                header: t('table.student'),
                size: 240,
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
                                    onClick={() => setDetailMentee(m)}
                                    className="truncate text-start text-body font-medium text-neutral-900 hover:text-primary-600 hover:underline"
                                    title={t('table.openProfileTitle')}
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
                id: 'contact',
                header: t('table.phone'),
                size: 140,
                cell: ({ row }) => (
                    <span className="text-body tabular-nums text-neutral-700">
                        {row.original.mobile_number || '—'}
                    </span>
                ),
            },
            {
                id: 'assigned',
                header: t('table.assigned'),
                size: 120,
                cell: ({ row }) => (
                    <span className="text-body text-neutral-700">
                        {row.original.assignment_method === 'ROUND_ROBIN'
                            ? t('table.autoAssigned')
                            : t('table.assigned')}
                    </span>
                ),
            },
            {
                id: 'actions',
                header: t('table.actions'),
                size: 150,
                cell: ({ row }) => {
                    const m = row.original;
                    const label = m.name || t('table.defaultStudentLabel');
                    return (
                        <div className="flex items-center gap-1">
                            <MyButton
                                type="button"
                                buttonType="text"
                                scale="small"
                                layoutVariant="icon"
                                onClick={() => setScheduleFor(m)}
                                aria-label={t('table.scheduleAriaLabel', { name: label })}
                                title={t('table.scheduleTitle')}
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
                                aria-label={t('table.messageAriaLabel', { name: label })}
                                title={messageActionTitle(chat.enabled)}
                            >
                                <ChatCircle size={18} />
                            </MyButton>
                            <MyButton
                                type="button"
                                buttonType="text"
                                scale="small"
                                layoutVariant="icon"
                                onClick={() => setDetailMentee(m)}
                                aria-label={t('table.openAriaLabel', { name: label })}
                                title={t('table.openRowTitle')}
                            >
                                <NotePencil size={18} />
                            </MyButton>
                        </div>
                    );
                },
            },
        ],
        // `message` and the setters are stable for the row's purposes; only the
        // in-flight message id changes what a cell renders.
        // eslint-disable-next-line react-hooks/exhaustive-deps
        [messagingId, chat.enabled, t]
    );

    // The backend refuses every /my-* mentorship endpoint for someone who isn't a mentor
    // here, so an error means "wrong screen for you" far more often than "something
    // broke". Rendering the rest of the page anyway left a trail of empty cards and a red
    // alert; this says the one useful thing and points at the admin views instead.
    if (!profileQuery.isLoading && profileQuery.isError) {
        return (
            <div className="flex flex-col gap-5">
                <MentorshipPageHeader title={t('pageTitle')} subtitle={t('pageSubtitle')} />
                {refusedAsNonMentor(profileQuery.error) ? (
                    <EmptyState
                        title={t('notMentor.title')}
                        description={t('notMentor.description')}
                    />
                ) : (
                    <ErrorState onRetry={() => profileQuery.refetch()} />
                )}
            </div>
        );
    }

    const awaitingCount = awaitingReview.data?.length ?? 0;
    const myCap = profile?.max_mentees ?? null;
    const myAssigned = profile?.assigned_student_count ?? 0;
    const myRated = (profile?.rating_count ?? 0) > 0 && profile?.average_rating != null;

    return (
        <div className="flex flex-col gap-5">
            <MentorshipPageHeader title={t('pageTitle')} subtitle={t('pageSubtitle')}>
                {profile && (
                    <>
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="medium"
                            onClick={() => setAvailabilityOpen(true)}
                            title={t('bookingLink.editAvailabilityTitle')}
                        >
                            <Clock size={18} /> {t('bookingLink.editAvailability')}
                        </MyButton>
                        <MyButton
                            type="button"
                            buttonType="primary"
                            scale="medium"
                            onClick={() => setScheduleAny(true)}
                            title={t('table.scheduleTitle')}
                        >
                            <CalendarPlus size={18} /> {t('header.schedule')}
                        </MyButton>
                    </>
                )}
            </MentorshipPageHeader>

            {profileQuery.isLoading && (
                <div className="flex flex-col gap-3">
                    <Skeleton className="h-16 w-full rounded-lg" />
                    <Skeleton className="h-16 w-full rounded-lg" />
                </div>
            )}

            {profile && (
                <StatStrip
                    items={[
                        {
                            key: 'mentees',
                            label: t('kpi.mentees'),
                            value: myAssigned,
                            detail: myCap
                                ? t('kpi.menteesLeft', {
                                      count: Math.max(0, myCap - myAssigned),
                                      cap: myCap,
                                  })
                                : t('kpi.menteesNoLimit'),
                        },
                        {
                            key: 'rating',
                            label: t('kpi.rating'),
                            value: myRated ? (profile.average_rating ?? 0).toFixed(1) : '—',
                            detail: myRated
                                ? t('kpi.ratingDetail', { count: profile.rating_count ?? 0 })
                                : t('kpi.ratingNone'),
                        },
                        {
                            key: 'record',
                            tint: awaitingCount > 0 ? 'danger' : undefined,
                            label: t('kpi.toRecord'),
                            value: awaitingCount,
                            detail: t('kpi.toRecordDetail'),
                            loading: awaitingReview.isLoading,
                        },
                    ]}
                />
            )}

            <div className="grid grid-cols-1 items-start gap-5 lg:grid-cols-2 lg:[&>*:only-child]:col-span-2">
                {awaitingCount > 0 && (
                    <SectionCard
                        title={t('awaitingReview.heading', { count: awaitingCount })}
                        description={t('awaitingReview.description')}
                    >
                        <div className="-my-2.5 flex flex-col divide-y divide-neutral-100">
                            {(awaitingReview.data ?? []).slice(0, 5).map((session) => (
                                <div
                                    key={session.booking_instance_id}
                                    className="flex flex-wrap items-center justify-between gap-2 py-2.5"
                                >
                                    <div className="flex min-w-0 items-center gap-3">
                                        <div className="flex min-w-0 flex-col">
                                            <span className="truncate text-body font-medium text-neutral-900">
                                                {session.student_name ||
                                                    t('awaitingReview.menteeFallback')}
                                            </span>
                                            <span className="truncate text-caption tabular-nums text-neutral-600">
                                                {session.scheduled_start_utc
                                                    ? `${relativeDay(session.scheduled_start_utc, tFormat, i18n.language)} · ${timeOfDay(session.scheduled_start_utc, i18n.language)}`
                                                    : ''}
                                            </span>
                                        </div>
                                    </div>
                                    <MyButton
                                        type="button"
                                        buttonType="secondary"
                                        scale="small"
                                        onClick={() => setRecordSession(session)}
                                    >
                                        {t('awaitingReview.record')}
                                    </MyButton>
                                </div>
                            ))}
                        </div>
                    </SectionCard>
                )}

                <MyScheduleCard instituteId={instituteId} />
            </div>

            {profile && (
                <div className="grid grid-cols-1 items-stretch gap-5 lg:grid-cols-2">
                    {/* Who learners see, and the link that brings them here. */}
                    <SectionCard
                        className="h-full"
                        bodyClassName="flex flex-col gap-3"
                        leading={
                            <MentorAvatar
                                fileId={profile.profile_image_file_id}
                                name={profile.display_name || profile.name}
                                className="size-11 shrink-0 text-body"
                            />
                        }
                        title={profile.display_name || profile.name || t('profile.youFallback')}
                        description={[
                            profile.title || t('profile.mentorFallback'),
                            (profile.expertise_tags ?? []).join(', '),
                        ]
                            .filter(Boolean)
                            .join(' · ')}
                    >
                        <p className="text-body text-neutral-600">
                            {myBookingUrl
                                ? t('bookingLink.shareDescription')
                                : t('bookingLink.notSetUpDescription')}
                        </p>
                        {myBookingUrl && (
                            <div className="mt-auto flex flex-wrap items-center gap-2">
                                <span
                                    className="min-w-0 flex-1 basis-56 truncate rounded-md border border-input bg-neutral-50 px-3 py-2 text-body text-neutral-700"
                                    title={myBookingUrl}
                                >
                                    {myBookingUrl}
                                </span>
                                <MyButton
                                    type="button"
                                    buttonType="secondary"
                                    scale="medium"
                                    onClick={copyMyBookingLink}
                                    title={t('bookingLink.copyLinkTitle')}
                                >
                                    <Copy size={16} /> {t('bookingLink.copyLink')}
                                </MyButton>
                                <MyButton asChild buttonType="text" scale="medium">
                                    <a
                                        href={myBookingUrl}
                                        target="_blank"
                                        rel="noopener noreferrer"
                                        title={t('bookingLink.openTitle')}
                                    >
                                        {t('bookingLink.open')}
                                    </a>
                                </MyButton>
                            </div>
                        )}
                    </SectionCard>

                    <SectionCard
                        className="h-full"
                        bodyClassName="flex flex-col gap-3"
                        title={t('googleCalendar.title')}
                        description={
                            profile.google_connected
                                ? t('googleCalendar.connectedDescription')
                                : t('googleCalendar.disconnectedDescription')
                        }
                        actions={
                            profile.google_connected && (
                                <StatusPill tone="success">
                                    {t('googleCalendar.connected')}
                                </StatusPill>
                            )
                        }
                    >
                        {profile.google_connected ? (
                            profile.google_email && (
                                <span className="truncate text-body text-neutral-900">
                                    {profile.google_email}
                                </span>
                            )
                        ) : (
                            <MyButton
                                type="button"
                                buttonType="secondary"
                                scale="medium"
                                className="w-fit"
                                onClick={connectGoogle}
                                disable={connecting}
                            >
                                <GoogleLogo size={16} />
                                {connecting
                                    ? t('googleCalendar.redirecting')
                                    : t('googleCalendar.connect')}
                            </MyButton>
                        )}
                    </SectionCard>
                </div>
            )}

            <section className="flex flex-col gap-3">
                <div className="flex flex-wrap items-end justify-between gap-3">
                    <div>
                        <h2 className="flex items-baseline gap-2 text-title text-neutral-900">
                            {t('mentees.heading')}
                            {!isLoading && !isError && (
                                <span className="text-body font-normal tabular-nums text-neutral-600">
                                    {menteeQuery
                                        ? t('mentees.filteredCount', {
                                              count: mentees.length,
                                              total: allMentees.length,
                                          })
                                        : data?.total_elements ?? allMentees.length}
                                </span>
                            )}
                        </h2>
                        <p className="text-body text-neutral-600">{t('mentees.subtitle')}</p>
                    </div>
                    <SearchField
                        value={menteeSearch}
                        onChange={(e) => setMenteeSearch(e.target.value)}
                        onClear={() => setMenteeSearch('')}
                        clearLabel={t('mentees.clearSearch')}
                        placeholder={t('mentees.searchPlaceholder')}
                    />
                </div>

                {isLoading ? (
                    <Skeleton className="h-40 w-full rounded-xl" />
                ) : isError ? (
                    <ErrorState title={t('mentees.loadError')} onRetry={() => refetch()} />
                ) : allMentees.length === 0 ? (
                    <EmptyState
                        compact
                        title={t('mentees.emptyTitle')}
                        description={t('mentees.emptyDescription')}
                    />
                ) : mentees.length === 0 ? (
                    <EmptyState
                        compact
                        title={t('mentees.noSearchMatch', { query: menteeSearch.trim() })}
                        action={
                            <MyButton
                                type="button"
                                buttonType="secondary"
                                scale="small"
                                onClick={() => setMenteeSearch('')}
                            >
                                {t('mentees.clearSearch')}
                            </MyButton>
                        }
                    />
                ) : (
                    <div className="flex flex-col gap-3">
                        <div>
                            <MyTable<MenteeDTO>
                                data={{
                                    content: mentees,
                                    total_pages: data?.total_pages ?? 1,
                                    page_no: menteePage,
                                    page_size: MENTEES_PAGE_SIZE,
                                    total_elements: data?.total_elements ?? mentees.length,
                                    last: data?.last ?? true,
                                }}
                                columns={menteeColumns}
                                isLoading={false}
                                error={null}
                                currentPage={menteePage}
                                scrollable
                            />
                        </div>
                        {!menteeQuery && (data?.total_pages ?? 0) > 1 && (
                            <MyPagination
                                currentPage={menteePage}
                                totalPages={data?.total_pages ?? 1}
                                onPageChange={setMenteePage}
                            />
                        )}
                    </div>
                )}
            </section>

            <MenteeDetailSheet
                mentee={detailMentee}
                instituteId={instituteId}
                open={!!detailMentee}
                onOpenChange={(o) => {
                    if (!o) setDetailMentee(null);
                }}
                asMentor
                mentorSlug={profile?.booking_page_slug}
            />

            <ScheduleSessionDialog
                instituteId={instituteId}
                open={!!scheduleFor || scheduleAny}
                onOpenChange={(o) => {
                    if (!o) {
                        setScheduleFor(null);
                        setScheduleAny(false);
                    }
                }}
                asMentor
                mentorSlug={profile?.booking_page_slug}
                student={
                    scheduleFor
                        ? { user_id: scheduleFor.student_user_id, name: scheduleFor.name }
                        : null
                }
            />

            <RecordSessionDialog
                session={recordSession}
                instituteId={instituteId}
                open={!!recordSession}
                onOpenChange={(o) => {
                    if (!o) setRecordSession(null);
                }}
            />

            <AvailabilityDialog
                instituteId={instituteId}
                open={availabilityOpen}
                onOpenChange={setAvailabilityOpen}
            />
        </div>
    );
}
