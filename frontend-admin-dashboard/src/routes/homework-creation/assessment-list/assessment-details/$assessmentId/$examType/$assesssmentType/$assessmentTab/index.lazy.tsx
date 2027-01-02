import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import { MyButton } from '@/components/design-system/button';
import { Dialog, DialogContent, DialogTrigger } from '@/components/ui/dialog';
import { Separator } from '@/components/ui/separator';
import {
    getAssessmentDetails,
    getQuestionDataForSection,
} from '@/routes/assessment/create-assessment/$assessmentId/$examtype/-services/assessment-services';
import { useInstituteQuery } from '@/services/student-list-section/getInstituteDetails';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { useSuspenseQuery } from '@tanstack/react-query';
import { createLazyFileRoute, useNavigate } from '@tanstack/react-router';
import { CaretLeft, PencilSimpleLine } from '@phosphor-icons/react';
import { useEffect, useState } from 'react';
import { Helmet } from 'react-helmet';
import { toast } from 'sonner';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import AssessmentPreview from './-components/AssessmentPreview';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import AssessmentOverviewTab from './-components/AssessmentOverviewTab';
import { AssessmentBasicInfoTab } from './-components/AssessmentBasicInfoTab';
import { AssessmentQuestionsTab } from './-components/AssessmentQuestionsTab';
import AssessmentSubmissionsTab from './-components/AssessmentSubmissionsTab';
import AssessmentParticipantsTab from './-components/AssessmentParticipantsTab';
import AssessmentAccessControlTab from './-components/AssessmentAccessControlTab';
import { PageHeader } from '@/components/design-system/page-header';
import { StatusPill } from '@/components/design-system/status-chips';
import { actionName } from '@/lib/action-names';

export const Route = createLazyFileRoute(
    '/homework-creation/assessment-list/assessment-details/$assessmentId/$examType/$assesssmentType/$assessmentTab/'
)({
    component: () => (
        <LayoutContainer>
            <AssessmentDetailsComponent />
        </LayoutContainer>
    ),
});

const buildHeading = (t: TFunction) => (
    <div className="flex items-center gap-4">
        <CaretLeft onClick={() => window.history.back()} className="cursor-pointer" />
        <h2 className="text-lg">{t('heading.title')}</h2>
    </div>
);

const AssessmentDetailsComponent = () => {
    const { t } = useTranslation('homeworkCreationAssessmentTabIndex');
    const { assessmentId, examType, assesssmentType, assessmentTab } = Route.useParams();
    const { data: instituteDetails } = useSuspenseQuery(useInstituteQuery());
    const { data: assessmentDetails, isLoading } = useSuspenseQuery(
        getAssessmentDetails({
            assessmentId: assessmentId,
            instituteId: instituteDetails?.id,
            type: examType,
        })
    );

    const { data: questionsDataSectionWise, isLoading: isQuestionsLoading } = useSuspenseQuery(
        getQuestionDataForSection({
            assessmentId,
            sectionIds: assessmentDetails[1]?.saved_data.sections
                ?.map((section) => section.id)
                .join(','),
        })
    );

    const navigate = useNavigate();
    const [selectedTab, setSelectedTab] = useState('overview');
    const { setNavHeading } = useNavHeadingStore();

    const handleNavigateToSteps = () => {
        const tabMapping: Record<string, number> = {
            basicInfo: 0,
            questions: 1,
            participants: 2,
            accessControl: 3,
        };

        navigate({
            to: '/homework-creation/create-assessment/$assessmentId/$examtype',
            params: {
                assessmentId: assessmentId,
                examtype: examType,
            },
            search: {
                currentStep: tabMapping[selectedTab] ?? 0, // Default to 0 if tab is not found
            },
        });
    };

    const [isPreviewAssessmentDialogOpen, setIsPreviewAssessmentDialogOpen] = useState(false);

    const handleOpenDialog = () => {
        if (Object.keys(questionsDataSectionWise).length === 0) {
            toast.error(t('actions.noSectionsError'));
        } else {
            setIsPreviewAssessmentDialogOpen(true);
        }
    };
    const handleCloseDialog = () => setIsPreviewAssessmentDialogOpen(false);
    const handleExportAssessment = () => {
        if (Object.keys(questionsDataSectionWise).length === 0) {
            toast.error(t('actions.noSectionsError'));
        } else {
            navigate({
                to: '/assessment/export/$assessmentId',
                params: {
                    assessmentId: assessmentId,
                },
            });
        }
    };
    useEffect(() => {
        setNavHeading(buildHeading(t));
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, []);

    if (isLoading || isQuestionsLoading) return <DashboardLoader />;

    return (
        <>
            <Helmet>
                <title>{t('helmet.title')}</title>
                <meta name="description" content={t('helmet.description')} />
            </Helmet>
            <div>
                <PageHeader title={assessmentDetails[0]?.saved_data.name} description={t(
                    `badge.visibility.${assessmentDetails[0]?.saved_data.assessment_visibility}`,
                    { defaultValue: assessmentDetails[0]?.saved_data.assessment_visibility }
                )} meta={
                    <StatusPill
                        tone={assessmentDetails?.[0]?.status === 'COMPLETED' ? 'success' : 'neutral'}
                        dot
                    >
                        {t(`badge.status.${assessmentDetails?.[0]?.status}`, {
                            defaultValue: assessmentDetails?.[0]?.status,
                        })}
                    </StatusPill>
                } actions={<><Dialog
                            open={isPreviewAssessmentDialogOpen}
                            onOpenChange={setIsPreviewAssessmentDialogOpen}
                        >
                            <DialogTrigger>
                                <MyButton
                                    type="button"
                                    scale="large"
                                    buttonType="secondary"
                                    onClick={handleOpenDialog}
                                >
                                    {t('actions.previewHomework')}
                                </MyButton>
                            </DialogTrigger>
                            {Object.keys(questionsDataSectionWise).length > 0 && (
                                <DialogContent className="no-scrollbar !m-0 max-h-dialog-tall !w-dialog-xl !max-w-full !gap-0 overflow-y-auto !p-0 [&>button]:hidden">
                                    <AssessmentPreview handleCloseDialog={handleCloseDialog} />
                                </DialogContent>
                            )}
                        </Dialog>
                        <MyButton scale="large" onClick={handleExportAssessment} className="py-4">
                            {t('actions.exportOffline')}
                        </MyButton></>} />
                <Separator className="mt-4" />
                <Tabs value={selectedTab} onValueChange={setSelectedTab}>
                    <div className="flex items-center justify-between gap-2">
                        <TabsList variant="line" className="mb-2 mt-6">
                            <TabsTrigger
                                value="overview"
                            >
                                <span
                                >
                                    {t('tabs.overview')}
                                </span>
                            </TabsTrigger>
                            {assessmentTab !== 'upcomingTests' && (
                                <TabsTrigger
                                    value="submissions"
                                >
                                    <span
                                    >
                                        {t('tabs.submissions')}
                                    </span>
                                </TabsTrigger>
                            )}
                            <TabsTrigger
                                value="basicInfo"
                            >
                                <span
                                >
                                    {t('tabs.basicInfo')}
                                </span>
                            </TabsTrigger>
                            <TabsTrigger
                                value="questions"
                            >
                                <span
                                >
                                    {t('tabs.questions')}
                                </span>
                            </TabsTrigger>
                            <TabsTrigger
                                value="participants"
                            >
                                <span
                                >
                                    {t('tabs.participants')}
                                </span>
                            </TabsTrigger>
                            <TabsTrigger
                                value="accessControl"
                            >
                                <span
                                >
                                    {t('tabs.accessControl')}
                                </span>
                            </TabsTrigger>
                        </TabsList>
                        {selectedTab !== 'overview' && selectedTab !== 'submissions' && (
                            <MyButton title={actionName('edit')}
                                type="button"
                                scale="large"
                                buttonType="secondary"
                                className="mt-4 w-10 min-w-10 font-medium"
                                onClick={handleNavigateToSteps}
                            >
                                <PencilSimpleLine size={32} />
                            </MyButton>
                        )}
                    </div>
                    <div className="max-h-dialog-tall overflow-y-auto pe-8">
                        <TabsContent value="overview">
                            <AssessmentOverviewTab />
                        </TabsContent>
                        <TabsContent value="submissions">
                            <AssessmentSubmissionsTab type={assesssmentType} />
                        </TabsContent>
                        <TabsContent value="basicInfo">
                            <AssessmentBasicInfoTab />
                        </TabsContent>
                        <TabsContent value="questions">
                            <AssessmentQuestionsTab />
                        </TabsContent>
                        <TabsContent value="participants">
                            <AssessmentParticipantsTab />
                        </TabsContent>
                        <TabsContent value="accessControl">
                            <AssessmentAccessControlTab />
                        </TabsContent>
                    </div>
                </Tabs>
            </div>
        </>
    );
};
