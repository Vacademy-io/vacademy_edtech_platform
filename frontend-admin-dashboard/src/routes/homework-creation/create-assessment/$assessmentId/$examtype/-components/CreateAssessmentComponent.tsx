import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { useEffect, useState } from 'react';
import { MainStepComponent } from './StepComponents/MainStepComponent';
import { Steps, type StepItem } from '@/components/design-system/steps';
import { PageHeader } from '@/components/design-system/page-header';
import { Helmet } from 'react-helmet';
import { useSidebar } from '@/components/ui/sidebar';
import { Route } from '..';
import { useNavigate } from '@tanstack/react-router';
import { useFilterDataForAssesment } from '@/routes/assessment/assessment-list/-utils.ts/useFiltersData';
import { useSuspenseQuery } from '@tanstack/react-query';
import { useInstituteQuery } from '@/services/student-list-section/getInstituteDetails';
import { NoCourseDialog } from '@/components/common/students/no-course-dialog';
import { useTranslation } from 'react-i18next';
// Define interfaces for props
interface CreateAssessmentSidebarProps {
    steps: {
        label: string;
        id: string;
    }[];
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
            state: currentStep === index ? 'current' : completedSteps[index] ? 'done' : 'todo',
            onSelect: isReachable ? () => onStepClick(index) : undefined,
        };
    });

    return <Steps vertical steps={items} className="px-2 py-3" />;
};

const CreateAssessmentComponent = () => {
    const { t } = useTranslation('homeworkCreationCreateAssessmentComponent');
    const { t: tStep } = useTranslation('homeworkCreationStep1BasicInfo');
    const navigate = useNavigate();
    const [isOpen, setIsOpen] = useState(false);
    const { assessmentId, examtype } = Route.useParams();
    const { currentStep: presentStep } = Route.useSearch();
    const { data: instituteDetails } = useSuspenseQuery(useInstituteQuery());
    const { SubjectFilterData } = useFilterDataForAssesment(instituteDetails);

    const steps = [
        {
            label: t('steps.basicInfo'),
            id: 'basic-info',
        },
        {
            label: t('steps.addQuestion'),
            id: 'add-question',
        },
        {
            label: t('steps.addParticipants'),
            id: 'add-participants',
        },
        {
            label: t('steps.accessControl'),
            id: 'access-control',
        },
    ];
    const [currentStep, setCurrentStep] = useState(presentStep);
    const [completedSteps, setCompletedSteps] = useState([false, false, false, false]);
    const completeCurrentStep = () => {
        setCompletedSteps((prev) => {
            const updated = [...prev];
            updated[currentStep] = true;
            return updated;
        });
        if (currentStep < steps.length - 1) {
            setCurrentStep((prev) => prev + 1);
            // Update URL `currentStep` without reloading
            navigate({
                to: '/homework-creation/create-assessment/$assessmentId/$examtype',
                params: {
                    assessmentId: assessmentId,
                    examtype: examtype,
                },
                search: {
                    currentStep: currentStep,
                },
            });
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
        }
    };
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
                <title>{t('page.title')}</title>
                <meta name="description" content={t('page.metaDescription')} />
            </Helmet>
            <PageHeader
                className="mb-6"
                title={tStep(
                    assessmentId === 'defaultId' ? 'heading.createHomework' : 'heading.updateHomework'
                )}
            />
            <MainStepComponent
                currentStep={currentStep}
                handleCompleteCurrentStep={completeCurrentStep}
                completedSteps={completedSteps}
            />
            <NoCourseDialog
                isOpen={isOpen}
                setIsOpen={setIsOpen}
                type={t('noCourseDialog.type')}
            />
        </LayoutContainer>
    );
};

export default CreateAssessmentComponent;
