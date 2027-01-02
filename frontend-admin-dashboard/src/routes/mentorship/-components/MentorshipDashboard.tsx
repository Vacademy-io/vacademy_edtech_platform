import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { Link } from '@tanstack/react-router';
import { Skeleton } from '@/components/ui/skeleton';
import { MyButton } from '@/components/design-system/button';
import { BarRow } from '@/components/design-system/bar-row';
import { CardLink } from '@/components/design-system/card-link';
import { CHART, ChartKey } from '@/components/design-system/charts/chart-kit';
import { EmptyState, ErrorState } from '@/components/design-system/empty-state';
import { Highlights, type Highlight } from '@/components/design-system/highlights';
import { SectionCard as HouseSectionCard } from '@/components/design-system/section-card';
import { SplitBar } from '@/components/design-system/split-bar';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { StatusPill } from '@/components/design-system/status-chips';
import { instituteTerms } from '@/components/shared/crm-enhance/institute-terms';
import { formatCount } from '@/lib/formatters';
import { useMentorDashboard, useMentorSessions } from '../-hooks/use-mentorship';
import { relativeDay, timeOfDay } from '../-utils/format-session-time';
import type { MentorDTO, MentorSessionDTO } from '../-types/mentorship-types';
import { MentorAvatar } from './MentorAvatar';

const isActive = (m: MentorDTO) => (m.status || 'ACTIVE').toUpperCase() === 'ACTIVE';
/** The server's flag wins; without it, a capped mentor at or over the cap is full. */
const isFull = (m: MentorDTO) =>
    m.at_capacity ??
    (m.max_mentees != null &&
        m.max_mentees > 0 &&
        (m.assigned_student_count ?? 0) >= m.max_mentees);
const mentorName = (m: MentorDTO, fallback: string) => m.display_name || m.name || fallback;

/**
 * Admin overview of mentorship: the numbers, what waits for someone, what is coming up and how
 * the load is spread.
 *
 * Reads the mentorship dashboard endpoint and the sessions list, nothing else: every figure
 * here is computed from one of those two.
 */
export function MentorshipDashboard({ instituteId }: { instituteId: string | undefined }) {
    const { t } = useTranslation('mentorshipDashboard');
    const { data, isLoading, isError, refetch } = useMentorDashboard(instituteId);
    const upcoming = useMentorSessions(instituteId, { lifecycle: 'UPCOMING' });

    if (isError) return <ErrorState title={t('loadError')} onRetry={() => void refetch()} />;

    const terms = instituteTerms();
    const learners = terms.learners.toLowerCase();
    const mentors = data?.mentors ?? [];

    if (!isLoading && (data?.total_mentors ?? 0) === 0 && mentors.length === 0) {
        return (
            <EmptyState
                title={t('none.title')}
                description={t('none.text', { learners })}
                action={
                    <MyButton asChild buttonType="secondary" scale="medium">
                        <Link to="/mentorship/mentors">{t('none.action')}</Link>
                    </MyButton>
                }
            />
        );
    }

    const rated = mentors.filter((m) => (m.rating_count ?? 0) > 0);
    // Weighted by number of ratings, so one 5-star mentor doesn't outweigh a busy one.
    const ratingCount = rated.reduce((sum, m) => sum + (m.rating_count ?? 0), 0);
    const avgRating =
        rated.length > 0
            ? rated.reduce((sum, m) => sum + (m.average_rating ?? 0) * (m.rating_count ?? 0), 0) /
              ratingCount
            : null;

    const completed = data?.completed_sessions ?? 0;
    const noShows = data?.no_show_sessions ?? 0;
    // Attendance only over sessions whose outcome is known — cancelled and unrecorded
    // sessions say nothing about whether the learner turned up.
    const reviewed = completed + noShows;
    const attendance = reviewed > 0 ? Math.round((completed / reviewed) * 100) : null;
    const today = data?.today_sessions ?? 0;

    const requests = data?.pending_requests ?? 0;
    const awaiting = data?.sessions_awaiting_review ?? 0;
    const full = mentors.filter(isFull).length;
    const noBooking = mentors.filter((m) => isActive(m) && !m.booking_page_slug).length;
    const waiting: Highlight[] = [
        requests > 0 && {
            key: 'requests',
            tone: 'danger' as const,
            title: t('attention.requestsTitle'),
            text: t('attention.requestsDetail', { count: requests }),
            href: '/mentorship/requests',
        },
        awaiting > 0 && {
            key: 'awaiting',
            tone: 'danger' as const,
            title: t('attention.awaitingTitle'),
            text: t('attention.awaitingDetail', { count: awaiting }),
            href: '/mentorship/sessions',
        },
        full > 0 && {
            key: 'full',
            tone: 'warning' as const,
            title: t('insights.full.title', { count: full }),
            text: t('insights.full.text'),
            href: '/mentorship/mentors',
        },
        noBooking > 0 && {
            key: 'noBooking',
            tone: 'warning' as const,
            title: t('insights.noBooking.title', { count: noBooking }),
            text: t('insights.noBooking.text', { learners }),
            href: '/mentorship/mentors',
        },
        noShows > 0 && {
            key: 'noShow',
            tone: 'warning' as const,
            title: t('insights.noShow.title', { rate: Math.round((noShows / reviewed) * 100) }),
            text: t('insights.noShow.text', { count: noShows, learners }),
            href: '/mentorship/sessions',
        },
    ].filter((item) => item !== false);

    return (
        <div className="flex flex-col gap-5">
            <StatStrip>
                <Stat
                    label={t('kpi.held.label')}
                    value={completed}
                    hint={
                        attendance == null
                            ? t('kpi.held.allTime')
                            : t('kpi.held.attendance', { rate: attendance })
                    }
                    href="/mentorship/sessions"
                    loading={isLoading}
                />
                <Stat
                    label={t('kpi.sessionsAhead.label')}
                    value={data?.upcoming_sessions}
                    hint={
                        today > 0
                            ? t('kpi.sessionsAhead.today', { today })
                            : t('kpi.sessionsAhead.hint')
                    }
                    href="/mentorship/sessions"
                    loading={isLoading}
                />
                <Stat
                    label={t('kpi.studentsMentored.label')}
                    value={data?.distinct_mentees}
                    hint={t('kpi.studentsMentored.detail', {
                        count: data?.total_active_assignments ?? 0,
                        mentors: data?.total_mentors ?? 0,
                    })}
                    href="/mentorship/mentors"
                    loading={isLoading}
                />
                <Stat
                    label={t('kpi.averageRating.label')}
                    value={avgRating == null ? '—' : avgRating.toFixed(1)}
                    hint={
                        rated.length > 0
                            ? t('kpi.averageRating.detailRated', {
                                  count: rated.length,
                                  ratings: ratingCount,
                              })
                            : t('kpi.averageRating.hintNone')
                    }
                    loading={isLoading}
                />
            </StatStrip>

            {!isLoading && <Highlights items={waiting} />}

            <div className="grid gap-4 xl:grid-cols-2">
                <UpcomingCard sessions={upcoming.data ?? []} loading={upcoming.isLoading} />
                <OutcomesCard data={data} loading={isLoading} />
                <WorkloadCard
                    mentors={mentors}
                    sessions={upcoming.data ?? []}
                    listed={data?.discoverable_mentors ?? null}
                    total={data?.total_mentors ?? mentors.length}
                    loading={isLoading}
                />
                <TopMentorsCard mentors={rated} loading={isLoading} />
            </div>
        </div>
    );
}

/** How sessions ended. Every part is named and counted under the bar. */
const buildOutcomes = (t: TFunction) =>
    [
        { key: 'completed', label: t('outcomes.completed'), color: CHART.good },
        { key: 'noShow', label: t('outcomes.noShows'), color: CHART.bad },
        { key: 'cancelled', label: t('outcomes.cancelled'), color: CHART.other },
        { key: 'awaiting', label: t('outcomes.awaitingReview'), color: CHART.warning },
    ] as const;

function OutcomesCard({
    data,
    loading,
}: {
    data?: {
        completed_sessions?: number;
        no_show_sessions?: number;
        cancelled_sessions?: number;
        sessions_awaiting_review?: number;
    } | null;
    loading: boolean;
}) {
    const { t } = useTranslation('mentorshipDashboard');
    const OUTCOMES = buildOutcomes(t);
    const counts: Record<string, number> = {
        completed: data?.completed_sessions ?? 0,
        noShow: data?.no_show_sessions ?? 0,
        cancelled: data?.cancelled_sessions ?? 0,
        awaiting: data?.sessions_awaiting_review ?? 0,
    };
    const total = Object.values(counts).reduce((a, b) => a + b, 0);

    return (
        <SectionCard
            title={t('outcomes.cardTitle')}
            subtitle={t('outcomes.cardSubtitle')}
            to="/mentorship/sessions"
            linkLabel={t('viewAllSessions')}
        >
            {loading ? (
                <Skeleton className="h-24 w-full" />
            ) : total === 0 ? (
                <p className="text-body text-neutral-600">{t('outcomes.empty')}</p>
            ) : (
                <>
                    <div className="flex items-baseline gap-2">
                        <span className="text-h2 font-semibold tabular-nums text-neutral-900">
                            {formatCount(total)}
                        </span>
                        <span className="text-body text-neutral-600">
                            {t('outcomes.totalLabel')}
                        </span>
                    </div>
                    <SplitBar
                        parts={OUTCOMES.map((o) => ({ ...o, value: counts[o.key] ?? 0 }))}
                        label={t('outcomes.cardTitle')}
                    />
                    <ul className="flex flex-col gap-1.5">
                        {OUTCOMES.map((o) => {
                            const count = counts[o.key] ?? 0;
                            return (
                                <li key={o.key} className="flex items-center gap-2 text-body">
                                    <ChartKey color={o.color} />
                                    <span className="min-w-0 flex-1 text-neutral-700">
                                        {o.label}
                                    </span>
                                    <span className="font-semibold tabular-nums text-neutral-900">
                                        {formatCount(count)}
                                    </span>
                                    <span className="w-10 text-end text-caption tabular-nums text-neutral-500">
                                        {Math.round((count / total) * 100)}%
                                    </span>
                                </li>
                            );
                        })}
                    </ul>
                </>
            )}
        </SectionCard>
    );
}

/** Who is carrying the load: the busiest mentors, each against their own limit when they have one. */
function WorkloadCard({
    mentors,
    sessions,
    listed,
    total,
    loading,
}: {
    mentors: MentorDTO[];
    sessions: MentorSessionDTO[];
    listed: number | null;
    total: number;
    loading: boolean;
}) {
    const { t } = useTranslation('mentorshipDashboard');
    // Upcoming load per mentor, straight off the sessions already fetched for "Upcoming
    // sessions": no extra request, and it's what "busy" actually means.
    const upcomingByMentor = sessions.reduce<Record<string, number>>((acc, s) => {
        if (s.mentor_id) acc[s.mentor_id] = (acc[s.mentor_id] ?? 0) + 1;
        return acc;
    }, {});

    const busiest = [...mentors]
        .sort((a, b) => (b.assigned_student_count ?? 0) - (a.assigned_student_count ?? 0))
        .slice(0, 5);
    const peak = Math.max(1, ...busiest.map((m) => m.assigned_student_count ?? 0));

    return (
        <SectionCard
            title={t('workload.cardTitle')}
            subtitle={t('workload.cardSubtitle')}
            to="/mentorship/mentors"
            linkLabel={t('viewAllMentors')}
            footer={listed == null ? undefined : `${t('hero.listed')}: ${listed} / ${total}`}
        >
            {loading ? (
                <Skeleton className="h-24 w-full" />
            ) : busiest.length === 0 ? (
                <p className="text-body text-neutral-600">{t('workload.empty')}</p>
            ) : (
                <div className="-my-1.5">
                    {busiest.map((m) => {
                        const count = m.assigned_student_count ?? 0;
                        const cap = m.max_mentees || null;
                        const atLimit = cap != null && count >= cap;
                        const near = !atLimit && cap != null && count / cap >= 0.8;
                        return (
                            <BarRow
                                key={m.id}
                                stacked
                                href={`/mentorship/mentors/${m.id}`}
                                label={<MentorLabel mentor={m} />}
                                value={count}
                                // Without a limit the bar only compares mentors, so it stops
                                // short of the end: a full bar would mean "no room left".
                                max={cap ?? peak * 1.25}
                                tone={atLimit ? 'danger' : near ? 'warning' : 'brand'}
                                display={
                                    cap == null
                                        ? formatCount(count)
                                        : `${t('workload.countOfCap', { count, cap })}${atLimit ? t('workload.fullSuffix') : ''}`
                                }
                                hint={
                                    upcomingByMentor[m.id]
                                        ? t('workload.upcomingCount', {
                                              count: upcomingByMentor[m.id],
                                          })
                                        : undefined
                                }
                            />
                        );
                    })}
                </div>
            )}
        </SectionCard>
    );
}

const MentorLabel = ({ mentor }: { mentor: MentorDTO }) => {
    const { t } = useTranslation('mentorshipDashboard');
    const name = mentorName(mentor, t('mentorFallback'));
    return (
        <span className="flex min-w-0 items-center gap-2">
            <MentorAvatar
                fileId={mentor.profile_image_file_id}
                name={name}
                className="size-6 text-2xs"
            />
            <span className="truncate">{name}</span>
        </span>
    );
};

function UpcomingCard({ sessions, loading }: { sessions: MentorSessionDTO[]; loading: boolean }) {
    const { t: tFormat, i18n } = useTranslation('mentorshipFormatSessionTimeUtils');
    const { t } = useTranslation('mentorshipDashboard');
    return (
        <SectionCard
            title={t('upcoming.cardTitle')}
            subtitle={t('upcoming.cardSubtitle')}
            to="/mentorship/sessions"
            linkLabel={t('viewAllSessions')}
        >
            {loading ? (
                <Skeleton className="h-24 w-full" />
            ) : sessions.length === 0 ? (
                <p className="text-body text-neutral-600">{t('upcoming.empty')}</p>
            ) : (
                <ul className="-my-2.5 divide-y divide-neutral-100">
                    {sessions.slice(0, 5).map((s) => (
                        <li
                            key={s.booking_instance_id}
                            className="flex items-start justify-between gap-3 py-2.5"
                        >
                            <span className="min-w-0">
                                <span className="block truncate text-body font-medium text-neutral-900">
                                    {s.mentor_name || t('mentorFallback')} &rarr;{' '}
                                    {s.student_name || t('learnerFallback')}
                                </span>
                                <span className="block text-caption text-neutral-600">
                                    {[
                                        relativeDay(s.scheduled_start_utc, tFormat, i18n.language),
                                        timeOfDay(s.scheduled_start_utc, i18n.language),
                                        s.duration_minutes &&
                                            t('upcoming.durationMinutes', {
                                                count: s.duration_minutes,
                                            }),
                                    ]
                                        .filter(Boolean)
                                        .join(' · ')}
                                </span>
                            </span>
                            {!s.meet_link && (
                                <StatusPill tone="warning" className="shrink-0">
                                    {t('upcoming.linkPending')}
                                </StatusPill>
                            )}
                        </li>
                    ))}
                </ul>
            )}
        </SectionCard>
    );
}

/** Best-rated mentors, from the ratings the dashboard already returns. */
function TopMentorsCard({ mentors, loading }: { mentors: MentorDTO[]; loading: boolean }) {
    const { t } = useTranslation('mentorshipDashboard');
    const terms = instituteTerms();
    const top = [...mentors]
        .sort(
            (a, b) =>
                (b.average_rating ?? 0) * (b.rating_count ?? 0) -
                (a.average_rating ?? 0) * (a.rating_count ?? 0)
        )
        .slice(0, 5);
    return (
        <SectionCard
            title={t('top.cardTitle')}
            subtitle={t('top.cardSubtitle')}
            to="/mentorship/mentors"
            linkLabel={t('viewAllMentors')}
        >
            {loading ? (
                <Skeleton className="h-24 w-full" />
            ) : top.length === 0 ? (
                <p className="text-body text-neutral-600">{t('top.empty')}</p>
            ) : (
                <div className="-my-1.5">
                    {top.map((m) => (
                        <BarRow
                            key={m.id}
                            stacked
                            href={`/mentorship/mentors/${m.id}`}
                            label={<MentorLabel mentor={m} />}
                            value={m.average_rating ?? 0}
                            max={5}
                            display={t('top.rating', {
                                rating: (m.average_rating ?? 0).toFixed(1),
                            })}
                            hint={t('top.detail', {
                                count: m.rating_count ?? 0,
                                students: m.assigned_student_count ?? 0,
                                learners: terms.learners.toLowerCase(),
                            })}
                        />
                    ))}
                </div>
            )}
        </SectionCard>
    );
}

/** A block of this page: title, one line about it, the link to the full list. */
function SectionCard({
    title,
    subtitle,
    to,
    linkLabel,
    footer,
    children,
}: {
    title: string;
    subtitle: string;
    to: string;
    linkLabel: string;
    footer?: string;
    children: React.ReactNode;
}) {
    return (
        <HouseSectionCard
            title={title}
            description={subtitle}
            actions={<CardLink href={to}>{linkLabel}</CardLink>}
            footer={footer}
            bodyClassName="flex flex-col gap-3"
        >
            {children}
        </HouseSectionCard>
    );
}
