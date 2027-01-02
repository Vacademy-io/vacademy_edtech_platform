import { useTranslation } from 'react-i18next';
import { CardLink } from '@/components/design-system/card-link';
import { SectionCard } from '@/components/design-system/section-card';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { getInstituteId } from '@/constants/helper';
import { useTabSettings } from '@/hooks/use-tab-settings';
import { useMentorDashboard } from '@/routes/mentorship/-hooks/use-mentorship';

/**
 * Admin dashboard KPI card: mentors, mentees, today's and upcoming mentor
 * sessions. Learners waiting on a mentor appear as a link beside "Manage" rather
 * than replacing a tile — the four metrics stay put so the card reads the same way
 * every time. Data from the mentorship dashboard endpoint. Self-hides when the
 * institute has no mentors, so it only surfaces where mentorship is in use.
 */
export default function MentorshipStatsWidget() {
    const { t } = useTranslation('dashboardMentorshipStatsWidget');
    const instituteId = getInstituteId();
    // The card self-hides when the institute has no mentors, but it has to ask the server to find
    // that out. Skip the call entirely where Mentorship is switched off for this institute — the
    // home page is the one screen every admin loads, so a pointless request there is the worst place
    // for one. Every tile below links into Mentorship, so a hidden module has nothing to show anyway.
    const mentorshipVisible = useTabSettings().isTabVisible('mentorship');
    const { data, isLoading, isError } = useMentorDashboard(instituteId, mentorshipVisible);

    if (!instituteId || isError || !mentorshipVisible) return null;
    if (!isLoading && (data?.total_mentors ?? 0) === 0) return null;

    const pendingRequests = data?.pending_requests ?? 0;

    return (
        <SectionCard
            flush
            title={t('header.title')}
            actions={
                <span className="flex items-center gap-4">
                    {pendingRequests > 0 && (
                        <CardLink href="/mentorship/requests" className="text-danger-600">
                            {t('actions.pendingReview', { count: pendingRequests })}
                        </CardLink>
                    )}
                    <CardLink href="/mentorship/mentors">{t('actions.manage')}</CardLink>
                </span>
            }
        >
            <StatStrip>
                <Stat
                    label={t('tiles.mentors.label')}
                    value={data?.total_mentors ?? 0}
                    hint={t('tiles.mentors.subtitle')}
                    href="/mentorship/mentors"
                    loading={isLoading}
                />
                <Stat
                    label={t('tiles.mentees.label')}
                    value={data?.distinct_mentees ?? 0}
                    hint={t('tiles.mentees.subtitle')}
                    href="/mentorship/mentors"
                    loading={isLoading}
                />
                <Stat
                    label={t('tiles.today.label')}
                    value={data?.today_sessions ?? 0}
                    hint={t('tiles.today.subtitle')}
                    href="/mentorship/sessions"
                    loading={isLoading}
                />
                <Stat
                    label={t('tiles.upcoming.label')}
                    value={data?.upcoming_sessions ?? 0}
                    hint={t('tiles.upcoming.subtitle')}
                    href="/mentorship/sessions"
                    loading={isLoading}
                />
            </StatStrip>
        </SectionCard>
    );
}
