import { MyButton } from '@/components/design-system/button';
import { Badge } from '@/components/ui/badge';
import { FileText, Plus, Eye, ChartBar } from '@phosphor-icons/react';
import { useNavigate } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { SectionCard } from '@/components/design-system/section-card';

interface AssessmentCenterWidgetProps {
    assessmentCount?: number;
    questionPaperCount?: number;
    isLoading?: boolean;
}

export default function AssessmentCenterWidget({
    assessmentCount = 0,
    questionPaperCount = 0,
    isLoading = false,
}: AssessmentCenterWidgetProps) {
    const navigate = useNavigate();
    const { t } = useTranslation('dashboardAssessmentCenterWidget');

    const handleCreateAssessment = () => {
        navigate({ to: '/assessment' });
    };

    const handleViewAssessments = () => {
        navigate({ to: '/assessment/assessment-list' });
    };

    const handleQuestionPapers = () => {
        navigate({ to: '/assessment/question-papers' });
    };

    const handleEvaluationCenter = () => {
        navigate({ to: '/evaluation/evaluations' });
    };

    const assessmentFeatures = [
        {
            id: 'createAssessment',
            icon: Plus,
            title: t('features.createAssessment'),
            action: handleCreateAssessment,
            primary: true,
        },
        {
            id: 'viewAssessments',
            icon: Eye,
            title: t('features.viewAssessments'),
            action: handleViewAssessments,
        },
        {
            id: 'questionPapers',
            icon: FileText,
            title: t('features.questionPapers'),
            action: handleQuestionPapers,
        },
        {
            id: 'evaluationCenter',
            icon: ChartBar,
            title: t('features.evaluationCenter'),
            action: handleEvaluationCenter,
        },
    ];

    return (
        <SectionCard
            title={t('heading.title')}
            description={t('heading.description')}
            actions={
                <div className="flex gap-2">
                    <Badge variant="secondary" className="text-xs">
                        {isLoading ? (
                            <span className="inline-block h-3 w-6 animate-pulse rounded bg-neutral-200"></span>
                        ) : (
                            assessmentCount
                        )}{' '}
                        {t('badges.tests')}
                    </Badge>
                    <Badge variant="secondary" className="text-xs">
                        {isLoading ? (
                            <span className="inline-block h-3 w-6 animate-pulse rounded bg-neutral-200"></span>
                        ) : (
                            questionPaperCount
                        )}{' '}
                        {t('badges.papers')}
                    </Badge>
                </div>
            }
            className="h-full grow"
        >
            <div className="grid grid-cols-1 gap-3">
                {assessmentFeatures.map((feature) => (
                    <MyButton
                        key={feature.id}
                        type="button"
                        scale="medium"
                        buttonType={feature.primary ? 'primary' : 'secondary'}
                        layoutVariant="default"
                        className="w-full justify-start gap-2 text-sm"
                        onClick={feature.action}
                    >
                        <feature.icon size={16} />
                        {feature.title}
                    </MyButton>
                ))}
            </div>
        </SectionCard>
    );
}
