import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { LinkSimple } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { useSaveSurvey } from '../-hooks/use-surveys';
import { getSurvey } from '../-services/survey-service';
import type { SurveyRow } from '../-types/survey-types';
import { withPublicLink } from '../-utils/survey-draft';
import { surveyErrorMessage } from '../-utils/survey-errors';
import { SurveyShareLink } from './survey-share-card';

/**
 * Sharing from the survey list: the public link and QR, or one button to switch the public
 * link on when it is off, so nobody has to know it lives under the survey's settings.
 */
export function SurveyShareDialog({
    survey,
    onClose,
}: {
    survey: SurveyRow | null;
    onClose: () => void;
}) {
    const { t } = useTranslation('survey');
    const save = useSaveSurvey();
    const [loading, setLoading] = useState(false);

    const turnOn = async () => {
        if (!survey) return;
        setLoading(true);
        try {
            // The list row has no audience or schedule, so save over a fresh copy.
            const current = await getSurvey(getCurrentInstituteId() || '', survey.id);
            await save.mutateAsync({ surveyId: survey.id, body: withPublicLink(current) });
        } catch (e) {
            toast.error(surveyErrorMessage(e, t('share.turnOnFailed')));
        } finally {
            setLoading(false);
        }
    };

    return (
        <MyDialog
            heading={t('share.title')}
            open={!!survey}
            onOpenChange={(open) => !open && onClose()}
            dialogWidth="max-w-2xl"
        >
            {survey ? (
                <div className="flex flex-col gap-3">
                    <p className="text-subtitle font-semibold text-neutral-900">{survey.title}</p>
                    {survey.allow_public && survey.public_slug ? (
                        <>
                            <p className="text-body text-neutral-500">{t('share.description')}</p>
                            <SurveyShareLink
                                slug={survey.public_slug}
                                published={survey.status === 'PUBLISHED'}
                            />
                        </>
                    ) : (
                        <>
                            <p className="text-body text-neutral-600">{t('share.off')}</p>
                            <div>
                                <MyButton
                                    buttonType="primary"
                                    scale="medium"
                                    disable={loading}
                                    onClick={() => void turnOn()}
                                >
                                    <LinkSimple className="me-1 size-4" />
                                    {t('share.turnOn')}
                                </MyButton>
                            </div>
                        </>
                    )}
                </div>
            ) : null}
        </MyDialog>
    );
}
