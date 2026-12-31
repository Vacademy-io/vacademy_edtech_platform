import { OverviewSummary } from '@/routes/assessment/-components/overview-summary';
import { Warning } from '@phosphor-icons/react';
import { Card, CardContent } from '@/components/ui/card';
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
import { getTerminology } from '@/components/common/layout-container/sidebar/utils';
import { ContentTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { useTranslation } from 'react-i18next';

export function QuestionsPieChart() {
    const { t } = useTranslation('homeworkCreationQuestionsPieChart');
    const instituteId = getInstituteId();
    const { assessmentId } = Route.useParams();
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
    // Null overview = the selected institute has no mapping to this homework
    // (the selection lives in localStorage shared across tabs). Same guard as
    // the assessment twin: explain, don't crash the app.
    if (!data.assessment_overview_dto) {
        return (
            <Card className="mt-8 border-warning-200 bg-warning-50 shadow-sm">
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
    const overview = data.assessment_overview_dto;
    // These labels were written to stand before a value on one line.
    const label = (text: string) => text.replace(/\s*[:：]\s*$/, '');
    const facts = [
        { label: label(t('labels.createdOn')), value: convertToLocalDateTime(overview.created_on) },
        {
            label: label(t('labels.startDateAndTime')),
            value: convertToLocalDateTime(overview.start_date_and_time),
        },
        {
            label: label(t('labels.endDateAndTime')),
            value: convertToLocalDateTime(overview.end_date_and_time),
        },
        {
            label: getTerminology(ContentTerms.Subjects, SystemTerms.Subjects),
            value:
                resolveSubjectName(
                    instituteDetails?.subjects,
                    subjectNamesById,
                    overviewSubjectId
                ) || '—',
        },
        {
            label: label(t('labels.duration')),
            value: t('stats.minutesValue', { value: overview.duration_in_min }),
        },
    ];

    return (
        <div className="mt-6 flex w-full flex-col gap-6 lg:flex-row lg:gap-8">
            <div className="w-full lg:w-1/2">
                <OverviewSummary overview={overview} facts={facts} />
            </div>
            {/* Assessment Student Leaderboard */}
            <AssessmentStudentLeaderboard />
        </div>
    );
}
