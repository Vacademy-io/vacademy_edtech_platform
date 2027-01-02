import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { EmptyState } from '@/components/design-system/empty-state';
import {
    getAnalyticsErrorDetails,
    shouldShowRetryButton,
} from '../../-utils/analytics-error-handler';

interface AnalyticsErrorDisplayProps {
    // eslint-disable-next-line @typescript-eslint/no-explicit-any
    error: any;
    widgetName: string;
    onRetry?: () => void;
}

/** A card that could not load its numbers: what went wrong, and the button that helps. */
export const AnalyticsErrorDisplay = ({
    error,
    widgetName,
    onRetry,
}: AnalyticsErrorDisplayProps) => {
    const { t } = useTranslation([
        'dashboardAnalyticsErrorDisplay',
        'dashboardAnalyticsErrorHandler',
    ]);
    const details = getAnalyticsErrorDetails(error, t);
    const signedOut = error?.response?.status === 511;
    const signInAgain =
        details.actionRequired &&
        (signedOut ||
            error?.message?.includes('authentication required') ||
            error?.message?.includes('log in again'));

    const action = signInAgain ? (
        <>
            <MyButton
                type="button"
                scale="small"
                buttonType="secondary"
                onClick={() => window.location.reload()}
            >
                {t('actions.refreshPage')}
            </MyButton>
            <MyButton
                type="button"
                scale="small"
                buttonType="primary"
                onClick={() => {
                    window.location.href = '/login';
                }}
            >
                {t('actions.login')}
            </MyButton>
        </>
    ) : (
        shouldShowRetryButton(error, t) &&
        onRetry && (
            <MyButton type="button" scale="small" buttonType="secondary" onClick={onRetry}>
                {t('actions.tryAgain')}
            </MyButton>
        )
    );

    return (
        <EmptyState
            compact
            tone="danger"
            title={t('errorMessage', { widgetName })}
            description={
                signedOut ? `${details.message} ${t('sessionExpiredNotice')}` : details.message
            }
            action={action}
        />
    );
};
