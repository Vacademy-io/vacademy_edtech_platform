import { useMutation } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import {
    AlertDialog,
    AlertDialogContent,
    AlertDialogDescription,
    AlertDialogTitle,
} from '@/components/ui/alert-dialog';
import { MyButton } from '@/components/design-system/button';
import { endUserLogins } from '@/services/end-user-logins';

interface EndLoginsDialogProps {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    userId: string;
    learnerName: string;
}

/** Confirms, then logs the learner out on every device. */
export function EndLoginsDialog({ open, onOpenChange, userId, learnerName }: EndLoginsDialogProps) {
    const { t } = useTranslation('manageStudentsPortalAccess');
    const { mutate, isPending } = useMutation({
        mutationFn: () => endUserLogins(userId),
        onSuccess: () => {
            toast.success(t('logoutEverywhere.done', { name: learnerName }));
            onOpenChange(false);
        },
        onError: () => {
            toast.error(t('logoutEverywhere.failed'));
        },
    });

    return (
        <AlertDialog open={open} onOpenChange={(next) => !isPending && onOpenChange(next)}>
            <AlertDialogContent className="max-w-md">
                <AlertDialogTitle className="text-title font-semibold text-neutral-900">
                    {t('logoutEverywhere.title', { name: learnerName })}
                </AlertDialogTitle>
                <AlertDialogDescription className="text-body text-neutral-600">
                    {t('logoutEverywhere.body', { name: learnerName })}
                </AlertDialogDescription>
                <div className="flex justify-end gap-3 pt-2">
                    <MyButton
                        buttonType="secondary"
                        disable={isPending}
                        onClick={() => onOpenChange(false)}
                    >
                        {t('logoutEverywhere.cancel')}
                    </MyButton>
                    <MyButton buttonType="primary" disable={isPending} onClick={() => mutate()}>
                        {t('logoutEverywhere.confirm')}
                    </MyButton>
                </div>
            </AlertDialogContent>
        </AlertDialog>
    );
}
