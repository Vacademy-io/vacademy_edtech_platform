import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { EmptyState } from '@/components/design-system/empty-state';

interface LeadEmptyStateProps {
    title?: string;
    description?: string;
    /** When provided, renders a "Clear filters" button. */
    onClear?: () => void;
    /** Another way on than clearing the filters. */
    action?: ReactNode;
    className?: string;
}

/** Nothing to show in a leads view: the house empty state with the leads' own words. */
export function LeadEmptyState({
    title,
    description,
    onClear,
    action,
    className,
}: LeadEmptyStateProps) {
    const { t } = useTranslation('crmPages');
    return (
        <div className={className}>
            <EmptyState
                title={title ?? t('leadEmpty.title')}
                description={description ?? t('leadEmpty.text')}
                action={
                    action ??
                    (onClear && (
                        <MyButton buttonType="secondary" scale="medium" onClick={onClear}>
                            {t('leadEmpty.clear')}
                        </MyButton>
                    ))
                }
            />
        </div>
    );
}
