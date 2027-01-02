import { MyDialog } from '@/components/design-system/dialog';
import { toast } from 'sonner';
import { useTranslation } from 'react-i18next';
import { useEnrollRequestsDialogStore } from '../bulk-actions-store';
import { MyButton } from '@/components/design-system/button';

export const DeclineRequestDialog = () => {
    const { t } = useTranslation('manageStudentsDeclineRequestDialog');
    const { isDeclineRequestOpen, bulkActionInfo, selectedStudent, closeAllDialogs } =
        useEnrollRequestsDialogStore();

    const handleDeclineRequestBulk = async () => {
        if (!bulkActionInfo) return;

        try {
            toast.success(t('toasts.declineSuccess'));
            closeAllDialogs();
        } catch {
            toast.error(t('toasts.declineFailed'));
        }
    };

    const handleDeclineRequest = async () => {
        if (!selectedStudent) return;

        try {
            toast.success(t('toasts.declineSuccess'));
            closeAllDialogs();
        } catch {
            toast.error(t('toasts.declineFailed'));
        }
    };

    return (
        <MyDialog
            heading={t('dialog.title')}
            open={isDeclineRequestOpen}
            onOpenChange={closeAllDialogs}
            footer={
                <div className="flex w-full justify-end gap-2">
                    <MyButton
                        buttonType="secondary"
                        scale="medium"
                        onClick={closeAllDialogs}
                    >
                        {t('buttons.cancel')}
                    </MyButton>
                    <MyButton
                        buttonType="primary"
                        scale="medium"
                        onClick={selectedStudent ? handleDeclineRequest : handleDeclineRequestBulk}
                    >
                        {t('buttons.decline')}
                    </MyButton>
                </div>
            }
        >
            <div className="flex flex-col gap-4">
                <p className="text-neutral-600">
                    {t('dialog.confirmText', {
                        name: selectedStudent ? selectedStudent?.full_name : bulkActionInfo?.displayText,
                    })}
                </p>
                <p className="text-sm text-neutral-500">{t('dialog.emailNotice')}</p>
            </div>
        </MyDialog>
    );
};
