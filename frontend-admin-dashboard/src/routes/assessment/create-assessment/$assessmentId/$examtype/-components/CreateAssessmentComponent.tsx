import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { useEffect, useState } from 'react';
import { MainStepComponent } from './StepComponents/MainStepComponent';
import { Helmet } from 'react-helmet';
import { useTranslation } from 'react-i18next';
import { useSidebar } from '@/components/ui/sidebar';
import { Steps, type StepItem } from '@/components/design-system/steps';
import { PageHeader } from '@/components/design-system/page-header';
import { Route } from '..';
import { useNavigate } from '@tanstack/react-router';
import { useFilterDataForAssesment } from '@/routes/assessment/assessment-list/-utils.ts/useFiltersData';
import { useSuspenseQuery } from '@tanstack/react-query';
import { useInstituteQuery } from '@/services/student-list-section/getInstituteDetails';
import { NoCourseDialog } from '@/components/common/students/no-course-dialog';

interface StepDef {
    label: string;
    description: string;
    id: string;
}

interface CreateAssessmentSidebarProps {
    steps: StepDef[];
    currentStep: number;
    completedSteps: boolean[];
    onStepClick: (index: number) => void;
}

const CreateAssessmentSidebar: React.FC<CreateAssessmentSidebarProps> = ({
    steps,
    currentStep,
    completedSteps,
    onStepClick,
}) => {
    const { open } = useSidebar();

    const items: StepItem[] = steps.map((step, index) => {
        const isReachable = index <= currentStep || completedSteps[index - 1];
        return {
            key: step.id,
            // The id is what the first-run tour points at.
            label: <span id={step.id}>{open ? step.label : index + 1}</span>,
            hint: open ? step.description : undefined,
            state: currentStep === index ? 'current' : completedSteps[index] ? 'done' : 'todo',
            onSelect: isReachable ? () => onStepClick(index) : undefined,
        };
    });

    return <Steps vertical steps={items} className="px-2 py-3" />;
};

const CreateAssessmentComponent = () => {
    const navigate = useNavigate();
    const { t } = useTranslation('assessmentCreateAssessmentComponent');
    const { t: tStep } = useTranslation('assessmentStep1BasicInfo');
    const [isOpen, setIsOpen] = useState(false);
    const { assessmentId, examtype } = Route.useParams();
    const { currentStep: presentStep } = Route.useSearch();
    const { data: instituteDetails } = useSuspenseQuery(useInstituteQuery());
    const { SubjectFilterData } = useFilterDataForAssesment(instituteDetails);

    const examTypeLabel: Record<string, string> = {
        EXAM: t('examTypeLabel.exam'),
        MOCK: t('examTypeLabel.mock'),
        PRACTICE: t('examTypeLabel.practice'),
        SURVEY: t('examTypeLabel.survey'),
        MANUAL_UPLOAD_EXAM: t('examTypeLabel.manualUploadExam'),
    };

    const steps: StepDef[] = [
        {
            label: t('steps.basicInfo.label'),
            description: t('steps.basicInfo.description'),
            id: 'basic-info',
        },
        {
            label: t('steps.addQuestions.label'),
            description: t('steps.addQuestions.description'),
            id: 'add-question',
        },
        {
            label: t('steps.addParticipants.label'),
            description: t('steps.addParticipants.description'),
            id: 'add-participants',
        },
        {
            label: t('steps.accessControl.label'),
            description: t('steps.accessControl.description'),
            id: 'access-control',
        },
    ];
    const [currentStep, setCurrentStep] = useState(presentStep);
    const [completedSteps, setCompletedSteps] = useState([false, false, false, false]);
    /** Keep ?currentStep in step with the wizard, so a refresh lands where the user was. */
    const syncStepToUrl = (step: number) => {
        navigate({
            to: '/assessment/create-assessment/$assessmentId/$examtype',
            params: {
                assessmentId: assessmentId,
                examtype: examtype,
            },
            search: {
                currentStep: step,
            },
        });
    };

    const completeCurrentStep = () => {
        setCompletedSteps((prev) => {
            const updated = [...prev];
            updated[currentStep] = true;
            return updated;
        });
        if (currentStep < steps.length - 1) {
            const nextStep = currentStep + 1;
            setCurrentStep(nextStep);
            // The URL used to be written with the PRE-increment value, inside a setter
            // that had already advanced — so ?currentStep was permanently one behind, and
            // since it is only read at mount, a refresh landed on the wrong step.
            syncStepToUrl(nextStep);
        }
    };

    useEffect(() => {
        if (SubjectFilterData.length === 0) {
            setIsOpen(true);
        }
    }, []);

    const goToStep = (index: number) => {
        if (index <= currentStep || completedSteps[index - 1]) {
            setCurrentStep(index);
            // Sidebar navigation never touched the URL at all.
            syncStepToUrl(index);
        }
    };

    const createLabel =
        examtype === 'SURVEY' ? t('helmet.titleSurvey') : t('helmet.titleAssessment');
    const isUpdate = assessmentId !== 'defaultId';
    const pageTitle = tStep(
        `navigation.${isUpdate ? 'update' : 'create'}${examtype === 'SURVEY' ? 'Survey' : 'Assessment'}`
    );
    const metaDescription =
        examtype === 'SURVEY' ? t('helmet.descriptionSurvey') : t('helmet.descriptionAssessment');

    /*
     * Warn before the browser discards unsaved work.
     *
     * Each step keeps its edits in its own react-hook-form and only writes them to the
     * zustand store inside the mutation's onSuccess — so anything not yet submitted is
     * lost on a refresh or a back-navigation, silently. The wizard also holds
     * savedAssessmentId in memory, so a refresh mid-flow would leave steps 2-4 posting
     * against an empty assessment id.
     *
     * This is the browser-level guard only; in-app step switching keeps the forms mounted.
     */
    useEffect(() => {
        const warnOnUnload = (event: BeforeUnloadEvent) => {
            // Nothing to lose before the assessment exists or once it is fully done.
            if (currentStep === 0 && !completedSteps[0]) return;
            event.preventDefault();
            event.returnValue = '';
        };
        window.addEventListener('beforeunload', warnOnUnload);
        return () => window.removeEventListener('beforeunload', warnOnUnload);
    }, [currentStep, completedSteps]);
    return (
        <LayoutContainer
            sidebarComponent={
                <CreateAssessmentSidebar
                    steps={steps}
                    currentStep={currentStep}
                    completedSteps={completedSteps}
                    onStepClick={goToStep}
                />
            }
        >
            <Helmet>
                <title>{createLabel}</title>
                <meta name="description" content={metaDescription} />
            </Helmet>
            <PageHeader
                className="mb-6"
                title={pageTitle}
                meta={
                    <span className="text-body text-neutral-600">
                        {examTypeLabel[examtype] || examtype}
                    </span>
                }
                description={t('header.stepOf', { current: currentStep + 1, total: steps.length })}
            />
            <MainStepComponent
                currentStep={currentStep}
                handleCompleteCurrentStep={completeCurrentStep}
                completedSteps={completedSteps}
            />
            <NoCourseDialog isOpen={isOpen} setIsOpen={setIsOpen} type={createLabel} />
        </LayoutContainer>
    );
};

export default CreateAssessmentComponent;
