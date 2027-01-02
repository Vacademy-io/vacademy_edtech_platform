import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { MyDialog } from '@/components/design-system/dialog';
import { MyButton } from '@/components/design-system/button';
import { getTerminology } from '@/components/common/layout-container/sidebar/utils';
import { OtherTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { setSubOrgActive, type SubOrgStatusChangeResult } from '../../-services/custom-team-services';

/** The sub-org's own status (institute_suborg.status) reads as active only when it is ACTIVE. */
export const isSubOrgActive = (status?: string | null): boolean =>
    !status || status.toUpperCase() === 'ACTIVE';

interface SubOrgStatusDialogProps {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    subOrgId: string;
    subOrgName: string;
    /** The sub-org's own status; decides whether this dialog deactivates or activates. */
    status?: string | null;
}

/**
 * Confirm before deactivating or re-activating a sub-org. Deactivating switches off its
 * learners' enrolments, its team's access and its invite links; activating restores
 * exactly what that switched off. Both refresh the sub-org list and page on success.
 */
export const SubOrgStatusDialog = ({
    open,
    onOpenChange,
    subOrgId,
    subOrgName,
    status,
}: SubOrgStatusDialogProps) => {
    const { t } = useTranslation('manageCustomTeamsSubOrgStatusDialog');
    const queryClient = useQueryClient();
    const instituteId = getCurrentInstituteId();
    const deactivating = isSubOrgActive(status);
    const term = getTerminology(OtherTerms.SubOrg, SystemTerms.SubOrg).toLowerCase();

    const mutation = useMutation({
        mutationFn: () => setSubOrgActive(subOrgId, !deactivating),
        onSuccess: (data: SubOrgStatusChangeResult) => {
            const counts = (deactivating ? data.switched_off : data.restored) ?? {};
            const summary = {
                name: subOrgName,
                learners: counts.SSIGM ?? 0,
                team: counts.FSPSSM ?? 0,
            };
            toast.success(
                deactivating ? t('toast.deactivated', summary) : t('toast.activated', summary)
            );
            queryClient.invalidateQueries({ queryKey: ['sub-orgs-list', instituteId] });
            queryClient.invalidateQueries({ queryKey: ['sub-orgs-with-details', instituteId] });
            queryClient.invalidateQueries({ queryKey: ['sub-org-scoped-invites', subOrgId] });
            queryClient.invalidateQueries({ queryKey: ['sub-org-subscription-status', subOrgId] });
            onOpenChange(false);
        },
        onError: (err: unknown) => {
            const message = (err as { response?: { data?: { message?: string } } })?.response
                ?.data?.message;
            toast.error(message || t('toast.failed'));
        },
    });

    const footer = (
        <div className="flex w-full items-center justify-end gap-2">
            <MyButton
                buttonType="secondary"
                scale="small"
                disable={mutation.isPending}
                onClick={() => onOpenChange(false)}
            >
                {t('cancel')}
            </MyButton>
            <MyButton
                buttonType="primary"
                scale="small"
                disable={mutation.isPending}
                onClick={() => mutation.mutate()}
                className={deactivating ? '!bg-danger-500 text-white hover:!bg-danger-600' : undefined}
            >
                {mutation.isPending
                    ? t(deactivating ? 'deactivate.pending' : 'activate.pending')
                    : t(deactivating ? 'deactivate.confirm' : 'activate.confirm')}
            </MyButton>
        </div>
    );

    return (
        <MyDialog
            heading={t(deactivating ? 'deactivate.heading' : 'activate.heading', {
                name: subOrgName,
            })}
            open={open}
            onOpenChange={(next) => {
                if (!mutation.isPending) onOpenChange(next);
            }}
            dialogWidth="max-w-md"
            footer={footer}
        >
            {deactivating ? (
                <div className="flex flex-col gap-3 text-sm text-neutral-600">
                    <p>{t('deactivate.intro', { term })}</p>
                    <ul className="list-disc space-y-1 ps-5">
                        <li>{t('deactivate.learners', { term })}</li>
                        <li>{t('deactivate.team', { term })}</li>
                        <li>{t('deactivate.invites', { term })}</li>
                    </ul>
                    <p className="rounded-md bg-neutral-50 p-3 text-xs text-neutral-500">
                        {t('deactivate.reversible', { term })}
                    </p>
                </div>
            ) : (
                <div className="flex flex-col gap-3 text-sm text-neutral-600">
                    <p>{t('activate.intro', { term })}</p>
                    <p className="rounded-md bg-neutral-50 p-3 text-xs text-neutral-500">
                        {t('activate.leftAlone')}
                    </p>
                </div>
            )}
        </MyDialog>
    );
};
