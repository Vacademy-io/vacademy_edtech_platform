import { useEffect, useMemo } from 'react';
import { createLazyFileRoute, Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { InsightStrip, StatStrip, type Insight } from '@/components/shared/crm-enhance';
import { BarRow } from '@/components/design-system/bar-row';
import { MyButton } from '@/components/design-system/button';
import { EmptyState } from '@/components/design-system/empty-state';
import { SectionCard } from '@/components/design-system/section-card';
import { formatDateTime } from '@/lib/formatters';
import { formatNumber, isoDay } from '@/routes/dashboard/-utils/crm-dashboard';
import { useTeamCalendar } from '../-hooks/use-meetings';
import type { BookingInstanceDTO } from '../-types/meetings-types';
import { PageHeader } from '@/components/design-system/page-header';

export const Route = createLazyFileRoute('/meetings/dashboard/')({
    component: MeetingsDashboardPage,
});

const shift = (d: Date, n: number) => {
    const x = new Date(d);
    x.setDate(x.getDate() + n);
    return x;
};

function countBy(
    rows: BookingInstanceDTO[],
    key: (b: BookingInstanceDTO) => string | null | undefined
) {
    const m = new Map<string, number>();
    rows.forEach((b) => {
        const k = key(b);
        if (k) m.set(k, (m.get(k) ?? 0) + 1);
    });
    return [...m.entries()].map(([label, n]) => ({ label, n })).sort((a, b) => b.n - a.n);
}

/**
 * Meetings Dashboard: booked, upcoming, cancelled and rescheduled meetings, by host
 * and by booking page. One Team Meetings request (last 30 days + next 14), so it is
 * scoped exactly like Team Meetings: admins see the institute, others their team.
 */
function MeetingsDashboardPage() {
    const { t } = useTranslation('crmPages');
    const { setNavHeading } = useNavHeadingStore();
    useEffect(() => {
        setNavHeading(t('meetings.title'));
    }, [setNavHeading, t]);

    const instituteId = getCurrentInstituteId();
    const { start, end, now, weekAhead, monthAgo } = useMemo(() => {
        const today = new Date();
        return {
            start: isoDay(shift(today, -29)),
            end: isoDay(shift(today, 14)),
            now: today.getTime(),
            weekAhead: shift(today, 7).getTime(),
            monthAgo: shift(today, -29).setHours(0, 0, 0, 0),
        };
    }, []);
    const { data, isLoading } = useTeamCalendar(instituteId, start, end);
    const all = data ?? [];
    const ts = (b: BookingInstanceDTO) => Date.parse(b.scheduled_start_utc);
    const past = all.filter((b) => ts(b) >= monthAgo && ts(b) <= now);
    const booked = past.filter((b) => b.status !== 'CANCELLED');
    const cancelled = past.filter((b) => b.status === 'CANCELLED');
    const rescheduled = past.filter((b) => b.status === 'RESCHEDULED');
    const upcoming = all
        .filter(
            (b) =>
                ts(b) > now &&
                ts(b) <= weekAhead &&
                b.status !== 'CANCELLED' &&
                b.status !== 'RESCHEDULED'
        )
        .sort((a, b) => ts(a) - ts(b));
    const byHost = countBy(booked, (b) => b.host_name);
    const byPage = countBy(booked, (b) => b.booking_page_title);
    const maxHost = Math.max(1, ...byHost.map((x) => x.n));
    const maxPage = Math.max(1, ...byPage.map((x) => x.n));
    const fmtWhen = (iso: string) => formatDateTime(iso, { weekday: 'short', year: undefined });
    // Nothing booked in the last month or the next week: one message, not three empty cards.
    const quiet = !!data && past.length === 0 && upcoming.length === 0;

    const insights: Insight[] = [];
    if (upcoming[0]) {
        insights.push({
            key: 'next',
            tone: 'info',
            title: t('meetings.insights.next.title', {
                when: fmtWhen(upcoming[0].scheduled_start_utc),
            }),
            text: t('meetings.insights.next.text', {
                name: upcoming[0].invitee_name || '—',
                host: upcoming[0].host_name || '—',
            }),
        });
    }
    if (byHost[0]) {
        insights.push({
            key: 'host',
            tone: 'success',
            title: t('meetings.insights.host.title', { name: byHost[0].label }),
            text: t('meetings.insights.host.text', { total: byHost[0].n }),
        });
    }
    if (byPage[0]) {
        insights.push({
            key: 'page',
            tone: 'success',
            title: t('meetings.insights.page.title', { name: byPage[0].label }),
            text: t('meetings.insights.page.text', { total: byPage[0].n }),
        });
    }
    if (past.length > 0 && cancelled.length / past.length >= 0.2) {
        insights.push({
            key: 'cancel',
            tone: 'warning',
            title: t('meetings.insights.cancel.title', {
                share: `${Math.round((cancelled.length / past.length) * 100)}%`,
            }),
            text: t('meetings.insights.cancel.text'),
        });
    }

    const bars = (rows: Array<{ label: string; n: number }>, max: number) =>
        rows.length === 0 ? (
            <EmptyState compact title={t('meetings.empty')} />
        ) : (
            rows
                .slice(0, 8)
                .map((r) => <BarRow key={r.label} label={r.label} value={r.n} max={max} />)
        );

    return (
        <LayoutContainer>
            <div className="flex flex-col gap-5">
                <PageHeader title={t('meetings.title')} description={t('meetings.subtitle')} />
                <StatStrip
                    items={[
                        {
                            key: 'booked',
                            label: t('meetings.stats.booked'),
                            value: booked.length,
                            detail: t('meetings.stats.bookedDetail'),
                            href: '/meetings/team',
                            loading: isLoading,
                        },
                        {
                            key: 'upcoming',
                            label: t('meetings.stats.upcoming'),
                            value: upcoming.length,
                            detail: t('meetings.stats.upcomingDetail'),
                            href: '/meetings/team',
                            loading: isLoading,
                        },
                        {
                            key: 'cancelled',
                            label: t('meetings.stats.cancelled'),
                            value: cancelled.length,
                            detail: t('meetings.stats.bookedDetail'),
                            loading: isLoading,
                        },
                        {
                            key: 'rescheduled',
                            label: t('meetings.stats.rescheduled'),
                            value: rescheduled.length,
                            detail: t('meetings.stats.bookedDetail'),
                            loading: isLoading,
                        },
                    ]}
                />
                <InsightStrip insights={insights} />
                {quiet ? (
                    <EmptyState
                        title={t('meetings.none.title')}
                        description={t('meetings.none.text')}
                        action={
                            <MyButton asChild buttonType="secondary" scale="medium">
                                <Link to="/meetings/my-schedule">{t('meetings.none.action')}</Link>
                            </MyButton>
                        }
                    />
                ) : (
                    <>
                        <SectionCard
                            title={t('meetings.next7')}
                            description={
                                upcoming.length > 0
                                    ? t('meetings.next7Subtitle', {
                                          total: formatNumber(upcoming.length),
                                      })
                                    : undefined
                            }
                        >
                            {upcoming.length === 0 ? (
                                <p className="text-body text-neutral-600">
                                    {t('meetings.noneUpcoming')}
                                </p>
                            ) : (
                                <ul className="-my-1 divide-y divide-neutral-100 text-body">
                                    {upcoming.slice(0, 10).map((b) => (
                                        <li
                                            key={b.id}
                                            className="flex flex-wrap items-baseline gap-x-4 gap-y-0.5 py-2.5"
                                        >
                                            <span className="w-44 shrink-0 tabular-nums text-neutral-900">
                                                {fmtWhen(b.scheduled_start_utc)}
                                            </span>
                                            <span className="min-w-0 flex-1">
                                                <span className="font-medium text-neutral-900">
                                                    {b.invitee_name || b.invitee_email || '—'}
                                                </span>
                                                {b.booking_page_title && (
                                                    <span className="text-neutral-600">
                                                        {' · '}
                                                        {b.booking_page_title}
                                                    </span>
                                                )}
                                            </span>
                                            <span className="shrink-0 text-neutral-600">
                                                {b.host_name || '—'}
                                            </span>
                                        </li>
                                    ))}
                                </ul>
                            )}
                        </SectionCard>
                        <div className="grid gap-4 xl:grid-cols-2">
                            <SectionCard
                                title={t('meetings.byHost')}
                                description={t('meetings.stats.bookedDetail')}
                            >
                                {bars(byHost, maxHost)}
                            </SectionCard>
                            <SectionCard
                                title={t('meetings.byPage')}
                                description={t('meetings.stats.bookedDetail')}
                            >
                                {bars(byPage, maxPage)}
                            </SectionCard>
                        </div>
                    </>
                )}
            </div>
        </LayoutContainer>
    );
}
