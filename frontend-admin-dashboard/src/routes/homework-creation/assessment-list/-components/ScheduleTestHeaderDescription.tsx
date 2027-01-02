import { MyButton } from '@/components/design-system/button';
import { CalendarBlank } from '@phosphor-icons/react';
import { useNavigate } from '@tanstack/react-router';
import { useAssessmentActionVisibility } from '@/lib/display-settings/assessment-actions';
import { useTranslation } from 'react-i18next';
import { PageHeader } from '@/components/design-system/page-header';

export const ScheduleTestHeaderDescription = () => {
    const navigate = useNavigate();
    const { canCreate } = useAssessmentActionVisibility();
    const { t } = useTranslation('homeworkCreationScheduleTestHeaderDescription');

    const handleRedirectRoute = (type: string) => {
        navigate({
            to: '/homework-creation/create-assessment/$assessmentId/$examtype',
            params: {
                assessmentId: 'defaultId',
                examtype: type,
            },
            search: {
                currentStep: 0,
            },
        });
    };

    return (
        <PageHeader
            className="mb-5"
            title={t('page.title')}
            description={t('page.description')}
            actions={canCreate && (
                <MyButton
                    buttonType="primary"
                    id="create-assessment"
                    onClick={() => handleRedirectRoute('EXAM')}
                >
                    <CalendarBlank size={18} />
                    {t('createHomeworkButton')}
                </MyButton>
            )}
        />
    );
};
