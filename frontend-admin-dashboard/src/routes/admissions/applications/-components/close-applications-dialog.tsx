/** End the applications of people who will not join. */
import { useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import {
    closeApplications,
    refreshApplications,
} from '@/components/shared/applications/applications';
import { Label } from '@/components/ui/label';
import { Textarea } from '@/components/ui/textarea';
import { serverMessage } from '@/routes/audience-manager/onboarding/-services/step-types';

export function CloseApplicationsDialog({
    applicationIds,
    onClose,
    onDone,
}: {
    applicationIds: string[];
    onClose: () => void;
    onDone: () => void;
}) {
    const { t } = useTranslation('applications');
    const queryClient = useQueryClient();
    const [reason, setReason] = useState('');
    const { mutate: close, isPending } = useMutation({
        mutationFn: () => closeApplications(applicationIds, reason.trim()),
        onSuccess: ({ changed }) => {
            toast.success(t('close.done', { count: changed }));
            refreshApplications(queryClient);
            onDone();
            onClose();
        },
        onError: (error) => toast.error(serverMessage(error, t('failed'))),
    });
    return (
        <MyDialog
            open
            onOpenChange={(open) => !open && onClose()}
            heading={t('close.action', { count: applicationIds.length })}
            dialogWidth="w-full max-w-md"
            footer={
                <div className="flex w-full justify-end gap-2">
                    <MyButton buttonType="secondary" scale="medium" onClick={onClose}>
                        {t('cancel')}
                    </MyButton>
                    <MyButton
                        buttonType="primary"
                        scale="medium"
                        disable={isPending || !reason.trim()}
                        onClick={() => close()}
                    >
                        {t('close.confirm')}
                    </MyButton>
                </div>
            }
        >
            <div className="flex flex-col gap-4 p-6">
                <p className="text-body text-neutral-600">{t('close.hint')}</p>
                <div className="flex flex-col gap-1.5">
                    <Label htmlFor="close-reason">{t('close.reason')}</Label>
                    <Textarea
                        id="close-reason"
                        value={reason}
                        onChange={(e) => setReason(e.target.value)}
                        rows={2}
                        maxLength={1000}
                    />
                </div>
            </div>
        </MyDialog>
    );
}
