import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { rangeT } from '../../-utils/report-range-t';
import { EmptyState } from '@/components/design-system/empty-state';

interface ReportErrorStateProps {
    /** HTTP status of the failure: 400 bad date or range, 403 no access, 404 unknown engine. */
    status: number | null;
    /** The page covers more than one day, so the copy says "days" and "period". */
    range: boolean;
    /** The request is being sent again: the button is disabled. */
    isFetching: boolean;
    onRetry: () => void;
    onResetEngine: () => void;
    onResetDate: () => void;
}

/** A failed report request with nothing to show: each cause gets its own words and its own way out. */
export function ReportErrorState({
    status,
    range,
    isFetching,
    onRetry,
    onResetEngine,
    onResetDate,
}: ReportErrorStateProps) {
    const { t: plainT } = useTranslation('engagementDailyReport');
    const t = rangeT(plainT, range);
    const kind =
        status === 400
            ? 'badDate'
            : status === 404
              ? 'noEngine'
              : status === 403
                ? 'noAccess'
                : 'generic';
    const action =
        kind === 'badDate'
            ? { label: t('error.resetDate'), run: onResetDate }
            : kind === 'noEngine'
              ? { label: t('error.resetEngine'), run: onResetEngine }
              : kind === 'generic'
                ? { label: t('retry'), run: onRetry }
                : null;
    return (
        <EmptyState
            tone="danger"
            title={t(`error.${kind}.title`)}
            description={t(`error.${kind}.text`)}
            action={
                action && (
                    <MyButton
                        buttonType="secondary"
                        scale="medium"
                        disable={isFetching}
                        onClick={action.run}
                    >
                        {action.label}
                    </MyButton>
                )
            }
        />
    );
}
