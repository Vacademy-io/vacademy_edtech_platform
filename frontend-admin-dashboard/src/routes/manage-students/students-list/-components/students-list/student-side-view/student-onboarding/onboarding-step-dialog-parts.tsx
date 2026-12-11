/** What the dialogs for working one onboarding step have in common. */
import { useState, type ReactNode } from 'react';
import { useMutation } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { SpinnerGap } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { MyInput } from '@/components/design-system/input';
import { Label } from '@/components/ui/label';
import { Textarea } from '@/components/ui/textarea';
import { StaffSelect } from '@/routes/audience-manager/onboarding/-components/step-work-editors';
import { serverMessage } from '@/routes/audience-manager/onboarding/-services/step-types';
import {
    assignStep,
    stopOnboarding,
} from '@/routes/audience-manager/onboarding/-services/step-work-types';

const NS = 'audienceManagerOnboardingStepTypes';

export interface StepDialogProps {
    stepInstanceId: string;
    stepName: string;
    stepStatus?: string;
    onClose: () => void;
    onChanged: () => void;
}

export function StepDialogShell({
    heading,
    onClose,
    query,
    loaded,
    children,
}: {
    heading: string;
    onClose: () => void;
    query: { isLoading: boolean; isError: boolean };
    loaded: boolean;
    children: ReactNode;
}) {
    const { t } = useTranslation(NS);
    return (
        <MyDialog
            open
            onOpenChange={(o) => !o && onClose()}
            heading={heading}
            dialogWidth="max-w-lg"
        >
            <div className="flex flex-col gap-4 p-6">
                {query.isLoading ? (
                    <SpinnerGap className="mx-auto size-5 animate-spin text-neutral-400" />
                ) : query.isError || !loaded ? (
                    <p className="text-body text-danger-600">{t('common.loadFailed')}</p>
                ) : (
                    children
                )}
            </div>
        </MyDialog>
    );
}

export type BadgeTone = 'neutral' | 'warning' | 'success' | 'info' | 'danger';
const TONE: Record<BadgeTone, string> = {
    neutral: 'bg-neutral-100 text-neutral-600',
    warning: 'bg-warning-50 text-warning-700',
    success: 'bg-success-50 text-success-700',
    info: 'bg-info-50 text-info-600',
    danger: 'bg-danger-50 text-danger-600',
};

export function StateBadge({ tone, children }: { tone: BadgeTone; children: ReactNode }) {
    return (
        <span
            className={`shrink-0 rounded-full px-2.5 py-1 text-caption font-medium ${TONE[tone]}`}
        >
            {children}
        </span>
    );
}

/** "yyyy-MM-dd" in this browser's own timezone, as a date box wants it. */
const dateBox = (iso: string | null | undefined) => {
    if (!iso) return '';
    const d = new Date(iso);
    return new Date(d.getTime() - d.getTimezoneOffset() * 60000).toISOString().slice(0, 10);
};

/** Hand a step to somebody and say when it should be done. */
export function AssignStepDialog({
    instituteId,
    stepInstanceId,
    stepName,
    ownerUserId,
    dueAt,
    onClose,
    onChanged,
}: StepDialogProps & {
    instituteId: string;
    ownerUserId: string | null | undefined;
    dueAt: string | null | undefined;
}) {
    const { t } = useTranslation(NS);
    const [owner, setOwner] = useState(ownerUserId ?? '');
    const [due, setDue] = useState(dateBox(dueAt));
    const save = useMutation({
        mutationFn: () =>
            assignStep(stepInstanceId, {
                owner_user_id: owner || null,
                // Untouched = the exact time it had; otherwise the end of the chosen day.
                due_at:
                    due === dateBox(dueAt)
                        ? dueAt ?? null
                        : due
                          ? new Date(`${due}T23:59:00`).toISOString()
                          : null,
            }),
        onSuccess: () => {
            toast.success(t('common.saved'));
            onChanged();
            onClose();
        },
        onError: (error) => toast.error(serverMessage(error, t('common.failed'))),
    });
    return (
        <MyDialog
            open
            onOpenChange={(o) => !o && onClose()}
            heading={t('assign.heading', { step: stepName })}
            dialogWidth="max-w-md"
        >
            <div className="flex flex-col gap-4 p-6">
                <div className="flex flex-col gap-1.5">
                    <Label>{t('owner.who')}</Label>
                    <StaffSelect instituteId={instituteId} value={owner} onChange={setOwner} />
                    {owner && (
                        <div>
                            <MyButton
                                type="button"
                                buttonType="text"
                                scale="small"
                                onClick={() => setOwner('')}
                            >
                                {t('assign.clear')}
                            </MyButton>
                        </div>
                    )}
                </div>
                <div className="flex flex-col gap-1.5">
                    <Label htmlFor="assign-due">{t('assign.due')}</Label>
                    <MyInput
                        id="assign-due"
                        inputType="date"
                        inputPlaceholder=""
                        input={due}
                        onChangeFunction={(e) => setDue(e.target.value)}
                        className="sm:w-full"
                    />
                </div>
                <div className="flex justify-end gap-2">
                    <MyButton buttonType="secondary" scale="medium" onClick={onClose}>
                        {t('common.cancel')}
                    </MyButton>
                    <MyButton
                        buttonType="primary"
                        scale="medium"
                        disable={save.isPending}
                        onClick={() => save.mutate()}
                    >
                        {t('common.save')}
                    </MyButton>
                </div>
            </div>
        </MyDialog>
    );
}

/** End somebody's onboarding here. Nothing after this step opens. */
export function StopOnboardingDialog({
    stepInstanceId,
    reason: initialReason = '',
    beforeStop,
    onClose,
    onChanged,
}: Omit<StepDialogProps, 'stepName'> & {
    reason?: string;
    /** Saved first, e.g. the score of somebody who was not selected. */
    beforeStop?: () => Promise<unknown>;
}) {
    const { t } = useTranslation(NS);
    const [reason, setReason] = useState(initialReason);
    const stop = useMutation({
        mutationFn: async () => {
            await beforeStop?.();
            return stopOnboarding(stepInstanceId, reason.trim());
        },
        onSuccess: () => {
            toast.success(t('stop.stopped'));
            onChanged();
            onClose();
        },
        onError: (error) => toast.error(serverMessage(error, t('common.failed'))),
    });
    return (
        <MyDialog
            open
            onOpenChange={(o) => !o && onClose()}
            heading={t('stop.heading')}
            dialogWidth="max-w-md"
        >
            <div className="flex flex-col gap-4 p-6">
                <p className="text-body text-neutral-600">{t('stop.text')}</p>
                <div className="flex flex-col gap-1.5">
                    <Label htmlFor="stop-reason">{t('stop.reason')}</Label>
                    <Textarea
                        id="stop-reason"
                        value={reason}
                        onChange={(e) => setReason(e.target.value)}
                        rows={2}
                        maxLength={1000}
                    />
                </div>
                <div className="flex justify-end gap-2">
                    <MyButton buttonType="secondary" scale="medium" onClick={onClose}>
                        {t('common.cancel')}
                    </MyButton>
                    <MyButton
                        buttonType="primary"
                        scale="medium"
                        disable={!reason.trim() || stop.isPending}
                        onClick={() => stop.mutate()}
                    >
                        {t('stop.confirm')}
                    </MyButton>
                </div>
            </div>
        </MyDialog>
    );
}
