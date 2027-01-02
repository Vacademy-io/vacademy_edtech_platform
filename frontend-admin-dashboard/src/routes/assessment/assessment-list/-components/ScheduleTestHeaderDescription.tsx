import { MyButton } from '@/components/design-system/button';
import { CalendarBlank, ListChecks } from '@phosphor-icons/react';
import { useNavigate } from '@tanstack/react-router';
import { MyDialog } from '@/components/design-system/dialog';
import { SettingsQuickAccessButton } from '@/components/settings/quick-access/SettingsQuickAccessButton';
import { SettingsTabs } from '@/routes/settings/-constants/terms';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { useAssessmentActionVisibility } from '@/lib/display-settings/assessment-actions';
import { useTranslation } from 'react-i18next';
import { useState } from 'react';
import { QuickOfflineTestDialog } from '@/routes/assessment/-components/offline-test/QuickOfflineTestDialog';
import { AssessmentTypePicker, type AssessmentTypeKey } from './AssessmentTypePicker';
import { PageHeader } from '@/components/design-system/page-header';

export const ScheduleTestHeaderDescription = ({
    isCourseOutline = false,
}: {
    isCourseOutline?: boolean;
}) => {
    const { t } = useTranslation('assessmentScheduleTestHeaderDescription');
    const navigate = useNavigate();
    const { getCourseFromPackage } = useInstituteDetailsStore();
    const { canCreate } = useAssessmentActionVisibility();
    const [typeDialogOpen, setTypeDialogOpen] = useState(false);
    // Written paper (copy check) opens the one-screen form, not the wizard.
    const [offlineOpen, setOfflineOpen] = useState(false);

    const handleRedirectRoute = (type: string) => {
        navigate({
            to: '/assessment/create-assessment/$assessmentId/$examtype',
            params: {
                assessmentId: 'defaultId',
                examtype: type,
            },
            search: {
                currentStep: 0,
            },
        });
    };

    const noCourses = getCourseFromPackage().length === 0;

    const handlePick = (type: AssessmentTypeKey) => {
        setTypeDialogOpen(false);
        // Written paper (copy check) opens the one-screen form, not the wizard.
        if (type === 'MANUAL_UPLOAD_EXAM') {
            setOfflineOpen(true);
            return;
        }
        // Surveys have their own builder (questions, share link, anonymous results).
        if (type === 'SURVEY') {
            navigate({ to: '/surveys/new' });
            return;
        }
        handleRedirectRoute(type);
    };

    return (
        <PageHeader
            className="mb-5"
            title={t('page.title')}
            description={t('page.description')}
            actions={
                <>
                    <SettingsQuickAccessButton
                        settingsKey={SettingsTabs.Assessment}
                        label={t('assessmentSettingsLabel')}
                    />
                    {/* Surveys built in the survey builder: list, share link and results. */}
                    <MyButton
                        buttonType="secondary"
                        id="open-surveys"
                        onClick={() => navigate({ to: '/surveys' })}
                    >
                        <ListChecks size={18} />
                        {t('surveysButton')}
                    </MyButton>
                    {canCreate && (
                        <MyDialog
                            open={typeDialogOpen}
                            onOpenChange={setTypeDialogOpen}
                            heading={t('createAssessmentDialogTitle')}
                            dialogWidth="max-w-4xl"
                            dialogId="create-assessment-type"
                            trigger={
                                <MyButton
                                    buttonType="primary"
                                    id="create-assessment"
                                    disable={noCourses}
                                >
                                    <CalendarBlank size={18} />
                                    {t('createAssessmentButton')}
                                </MyButton>
                            }
                        >
                            <AssessmentTypePicker onPick={handlePick} />
                        </MyDialog>
                    )}
                    {canCreate && (
                        <QuickOfflineTestDialog open={offlineOpen} onOpenChange={setOfflineOpen} />
                    )}
                </>
            }
        />
    );
};
