import { useEffect, type ReactNode } from 'react';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { Form } from '@/components/ui/form';
import { HrTextareaField } from '@/routes/erp/people/-components/HrFormFields';

export type Decision = 'APPROVED' | 'REJECTED';

interface DecisionDialogProps {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    decision: Decision;
    heading: string;
    /** What is being decided: who, how much, what for. */
    summary: ReactNode;
    /** What the decision does next (paid with payroll, EMI starts, employee is emailed). */
    notice: string;
    confirmLabel: string;
    onConfirm: (reason: string) => Promise<void>;
}

/**
 * Approve / reject confirmation for a claim or a loan.
 *
 * A reason is required to reject — it is emailed to the employee, and "rejected"
 * with no reason leaves them nothing to act on. Approving needs no note: the
 * money itself is the answer.
 */
export const DecisionDialog = ({
    open,
    onOpenChange,
    decision,
    heading,
    summary,
    notice,
    confirmLabel,
    onConfirm,
}: DecisionDialogProps) => {
    const { t } = useTranslation('erpClaimsLoansMain');
    const isReject = decision === 'REJECTED';

    const form = useForm<{ reason: string }>({
        resolver: zodResolver(
            z.object({
                reason: isReject
                    ? z.string().trim().min(1, t('dialog.reasonRequired'))
                    : z.string().trim(),
            })
        ),
        defaultValues: { reason: '' },
        mode: 'onBlur',
    });

    useEffect(() => {
        if (open) form.reset({ reason: '' });
    }, [open, decision, form]);

    return (
        <MyDialog
            heading={heading}
            open={open}
            onOpenChange={onOpenChange}
            dialogWidth="max-w-lg"
            footer={
                <div className="flex justify-end gap-2">
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="medium"
                        onClick={() => onOpenChange(false)}
                    >
                        {t('dialog.cancel')}
                    </MyButton>
                    <MyButton
                        type="button"
                        buttonType="primary"
                        scale="medium"
                        onAsyncClick={form.handleSubmit(async (v) => onConfirm(v.reason.trim()))}
                        loadingText={t('dialog.saving')}
                    >
                        {confirmLabel}
                    </MyButton>
                </div>
            }
        >
            <Form {...form}>
                <form className="flex flex-col gap-4" noValidate>
                    <div className="flex flex-col gap-1.5 rounded-md border border-border p-3">
                        {summary}
                    </div>
                    <p className="text-caption text-muted-foreground">{notice}</p>
                    {isReject && (
                        <HrTextareaField
                            control={form.control}
                            name="reason"
                            label={t('dialog.reasonLabel')}
                            required
                            placeholder={t('dialog.reasonPlaceholder')}
                        />
                    )}
                </form>
            </Form>
        </MyDialog>
    );
};
