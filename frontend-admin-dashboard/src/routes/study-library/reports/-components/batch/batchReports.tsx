import { useTranslation } from 'react-i18next';
import { Tabs, TabsList, TabsTrigger, TabsContent } from '@/components/ui/tabs';
import TimelineReports from './timelineReports';
import ProgressReports from './progressReports';
import BatchAiAnalysis from './batchAiAnalysis';
import LearnerProgressReports from './learnerProgressReports';
import BatchOverviewReport from './batchOverviewReport';
import { getTerminology } from '@/components/common/layout-container/sidebar/utils';
import { RoleTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { useLearnerProgressReportEnabled } from './useLearnerProgressReportEnabled';

interface BatchReportsProps {
    /**
     * Scopes all report tabs to a single batch and hides the
     * course/session/level pickers. Used by Course Details → Reports, where the
     * batch is already implied by the page.
     */
    packageSessionId?: string;
    /** Course id backing `packageSessionId`, used only to title the reports. */
    courseId?: string;
}

export default function BatchReports({ packageSessionId, courseId }: BatchReportsProps = {}) {
    const { t } = useTranslation('studyLibraryBatchReports');
    // Per-role Display Setting (Settings → Display → Course Page Settings).
    // Defaults to on, so existing institutes keep the tab without touching config.
    // Learning Reports (no batch from the page) shows only Overview and AI Analysis; Course
    // Details → Reports keeps the per-batch progress and timeline tabs.
    const coursePage = !!packageSessionId;
    const showLearnerProgress = useLearnerProgressReportEnabled() && coursePage;

    return (
        <div className="w-full">
            <Tabs defaultValue="overview" className="w-full">
                {/* Modern Tab Navigation with Institute Theme */}
                <TabsList>
                        <TabsTrigger
                            value="overview"
                        >
                            Overview
                        </TabsTrigger>
                        {showLearnerProgress && (
                            <TabsTrigger
                                value="learners"
                            >
                                {t('progressTabLabel', {
                                    term: getTerminology(RoleTerms.Learner, SystemTerms.Learner),
                                })}
                            </TabsTrigger>
                        )}
                        {coursePage && (
                        <TabsTrigger
                            value="timeline"
                        >
                            {t('learningTimeline')}
                        </TabsTrigger>
                        )}
                        {coursePage && (
                        <TabsTrigger
                            value="progress"
                        >
                            {t('learningProgress')}
                        </TabsTrigger>
                        )}
                        <TabsTrigger
                            value="ai-analysis"
                        >
                            {t('aiAnalysis')}
                        </TabsTrigger>
                    </TabsList>
                
                {/* Tab Content */}
                <TabsContent value="overview" className="mt-5 focus-visible:outline-none">
                        <BatchOverviewReport fixedPackageSessionId={packageSessionId} />
                    </TabsContent>

                    {showLearnerProgress && (
                        <TabsContent
                            value="learners"
                            className="mt-5 focus-visible:outline-none"
                        >
                            {/* No packageSessionId (Learning Reports page) → the
                                component shows its own multi-batch picker. */}
                            <LearnerProgressReports
                                packageSessionId={packageSessionId}
                                courseId={courseId}
                            />
                        </TabsContent>
                    )}

                    {coursePage && (
                    <TabsContent value="timeline" className="mt-5 focus-visible:outline-none">
                        <TimelineReports
                            fixedPackageSessionId={packageSessionId}
                            fixedCourseId={courseId}
                        />
                    </TabsContent>
                    
                    )}

                    {coursePage && (
                    <TabsContent value="progress" className="mt-5 focus-visible:outline-none">
                        <ProgressReports
                            fixedPackageSessionId={packageSessionId}
                            fixedCourseId={courseId}
                        />
                    </TabsContent>

                    )}

                    <TabsContent value="ai-analysis" className="mt-5 focus-visible:outline-none">
                        <BatchAiAnalysis fixedPackageSessionId={packageSessionId} />
                    </TabsContent>
            </Tabs>
        </div>
    );
}
