import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { MyButton } from '@/components/design-system/button';
import { BASE_URL_LEARNER_DASHBOARD } from '@/constants/urls';
import { useTranslation } from 'react-i18next';

interface LearnerTabProps {
    onClose: () => void;
}

export function LearnerTab({ onClose }: LearnerTabProps) {
    const { t } = useTranslation('dashboardLearnerTab');

    const handleSwitchToLearner = () => {
        // Navigate to learner platform
        window.location.href = BASE_URL_LEARNER_DASHBOARD;
    };

    const handleContinueAsAdmin = () => {
        // Remove the learner tab parameter and continue as admin
        const url = new URL(window.location.href);
        url.searchParams.delete('showLearnerTab');
        window.history.replaceState({}, document.title, url.toString());
        onClose();
    };

    return (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/50">
            <Card className="w-full max-w-md">
                <CardHeader className="text-center">
                    <CardTitle className="text-h3 text-neutral-900">{t('header.title')}</CardTitle>
                    <CardDescription>{t('header.description')}</CardDescription>
                </CardHeader>
                <CardContent className="space-y-4">
                    <div className="space-y-3">
                        <div>
                            <h3 className="text-body font-semibold text-neutral-900">
                                {t('options.learner.title')}
                            </h3>
                            <p className="text-body text-neutral-600">
                                {t('options.learner.description')}
                            </p>
                        </div>

                        <div>
                            <h3 className="text-body font-semibold text-neutral-900">
                                {t('options.admin.title')}
                            </h3>
                            <p className="text-body text-neutral-600">
                                {t('options.admin.description')}
                            </p>
                        </div>
                    </div>

                    <div className="flex space-x-3">
                        <MyButton
                            type="button"
                            scale="large"
                            buttonType="primary"
                            layoutVariant="default"
                            onClick={handleSwitchToLearner}
                            className="flex-1"
                        >
                            {t('actions.goToLearnerPortal')}
                        </MyButton>

                        <MyButton
                            type="button"
                            scale="large"
                            buttonType="secondary"
                            layoutVariant="default"
                            onClick={handleContinueAsAdmin}
                            className="flex-1"
                        >
                            {t('actions.stayAsAdmin')}
                        </MyButton>
                    </div>

                    <div className="text-center">
                        <button
                            type="button"
                            onClick={handleContinueAsAdmin}
                            className="text-body text-neutral-600 hover:text-neutral-900"
                        >
                            {t('actions.dontShowAgain')}
                        </button>
                    </div>
                </CardContent>
            </Card>
        </div>
    );
}
