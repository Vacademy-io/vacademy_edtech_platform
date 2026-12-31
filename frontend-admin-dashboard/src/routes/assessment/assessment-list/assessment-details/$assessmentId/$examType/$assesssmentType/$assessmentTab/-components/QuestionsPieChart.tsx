import { OverviewSummary } from '@/routes/assessment/-components/overview-summary';
import { useSuspenseQuery } from '@tanstack/react-query';
import { handleGetOverviewData } from '../-services/assessment-details-services';
import { Route } from '..';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import { convertToLocalDateTime, getInstituteId } from '@/constants/helper';
import { useInstituteQuery } from '@/services/student-list-section/getInstituteDetails';
import {
    resolveSubjectName,
    unresolvedSubjectIds,
    useSubjectNamesByIds,
} from '@/services/subject-names';
import AssessmentStudentLeaderboard from './AssessmentStudentLeaderboard';
import { ContentTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { getTerminology } from '@/components/common/layout-container/sidebar/utils';
import { Card, CardContent } from '@/components/ui/card';
import { Warning } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';

export function QuestionsPieChart() {
    const { t } = useTranslation('assessmentQuestionsPieChart');
    const instituteId = getInstituteId();
    const { assessmentId, examType } = Route.useParams();
    const { data: instituteDetails } = useSuspenseQuery(useInstituteQuery());
    const { data, isLoading } = useSuspenseQuery(
        handleGetOverviewData({ assessmentId, instituteId })
    );

    // Before the early return. The institute list keeps one subject per distinct name and
    // drops subjects whose course was deleted, so most stored ids need the direct lookup.
    const overviewSubjectId = data.assessment_overview_dto?.subject_id;
    const subjectNamesById = useSubjectNamesByIds(
        unresolvedSubjectIds(instituteDetails?.subjects, [overviewSubjectId])
    );
    if (isLoading) return <DashboardLoader />;

    const overview = data.assessment_overview_dto;
    // The backend answers with a null overview when the institute it was asked
    // for has no mapping to this assessment. That happens in practice: the
    // selected institute lives in localStorage shared by every tab, so a
    // switch in another tab sends this page's queries out under the wrong
    // institute. Say so instead of crashing the whole app on
    // `null.total_participants`.
    if (!overview) {
        return (
            <Card className="mt-6 border-warning-200 bg-warning-50 shadow-sm">
                <CardContent className="flex items-start gap-3 p-5">
                    <Warning className="mt-0.5 size-5 shrink-0 text-warning-600" />
                    <div className="flex flex-col gap-1">
                        <p className="text-sm font-semibold text-neutral-700">
                            {t('unavailable.title')}
                        </p>
                        <p className="text-sm text-neutral-600">{t('unavailable.body')}</p>
                    </div>
                </CardContent>
            </Card>
        );
    }
    const subjectLabel = getTerminology(ContentTerms.Subjects, SystemTerms.Subjects);
    const subjectName =
        resolveSubjectName(instituteDetails?.subjects, subjectNamesById, overviewSubjectId) ||
        t('info.subjectFallback');
    const durationHours = Math.floor(overview.duration_in_min / 60);
    const durationMinutesRemainder = overview.duration_in_min % 60;
    const durationLabel =
        overview.duration_in_min >= 60
            ? durationMinutesRemainder > 0
                ? t('durationLabel.hoursMinutes', {
                      hours: durationHours,
                      minutes: durationMinutesRemainder,
                  })
                : t('durationLabel.hoursOnly', { hours: durationHours })
            : t('durationLabel.minutesOnly', { minutes: overview.duration_in_min });

    const infoItems = [
        {
            label: t('info.createdOn'),
            value: convertToLocalDateTime(overview.created_on),
            show: true,
        },
        {
            label: t('info.startDateTime'),
            value: convertToLocalDateTime(overview.start_date_and_time),
            show: examType === 'EXAM' || examType === 'SURVEY',
        },
        {
            label: t('info.endDateTime'),
            value: convertToLocalDateTime(overview.end_date_and_time),
            show: examType === 'EXAM' || examType === 'SURVEY',
        },
        {
            label: subjectLabel,
            value: subjectName,
            show: true,
        },
        {
            label: t('info.duration'),
            value: durationLabel,
            show: examType === 'EXAM' || examType === 'MOCK',
        },
    ].filter((item) => item.show);

    return (
        <div className="mt-6 flex w-full flex-col gap-6 lg:flex-row lg:gap-8">
            <div className="w-full lg:w-1/2">
                <OverviewSummary overview={overview} facts={infoItems} />
            </div>
            {/* Assessment Student Leaderboard */}
            <AssessmentStudentLeaderboard />
        </div>
    );
}
