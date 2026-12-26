import { useEffect, useMemo } from 'react';
import { useForm, useWatch } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { toast } from 'sonner';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { formatMoney } from '@/components/design-system/money-cell';
import SelectField from '@/components/design-system/select-field';
import {
    Form,
    FormControl,
    FormField,
    FormItem,
    FormLabel,
    FormMessage,
} from '@/components/ui/form';
import { reportApiError } from '@/lib/report-api-error';
import { EmployeePicker } from '@/routes/erp/-shared/EmployeePicker';
import { HrTextField, HrTextareaField } from '@/routes/erp/people/-components/HrFormFields';
import { useCreateLoan } from '../-hooks/use-claims-loans';

/** The backend's `LoanType` enum. */
const LOAN_TYPES = ['SALARY_ADVANCE', 'PERSONAL_LOAN', 'OTHER'] as const;

const positive = (t: TFunction, key: string) =>
    z
        .string()
        .min(1, t(`newLoanDialog.errors.${key}Required`))
        .refine(
            (v) => Number.isFinite(Number(v)) && Number(v) > 0,
            t('newLoanDialog.errors.positive')
        );

const buildSchema = (t: TFunction) =>
    z.object({
        employee_id: z.string().min(1, t('newLoanDialog.errors.employeeRequired')),
        loan_type: z.enum(LOAN_TYPES),
        principal_amount: positive(t, 'amount'),
        tenure_months: positive(t, 'tenure').refine(
            (v) => Number.isInteger(Number(v)) && Number(v) <= 120,
            t('newLoanDialog.errors.tenureRange')
        ),
        interest_rate: z
            .string()
            .refine(
                (v) => v === '' || (Number.isFinite(Number(v)) && Number(v) >= 0 && Number(v) < 50),
                t('newLoanDialog.errors.interestRange')
            ),
        notes: z.string().trim().max(500),
    });

type LoanForm = z.infer<ReturnType<typeof buildSchema>>;

const defaults: LoanForm = {
    employee_id: '',
    loan_type: 'SALARY_ADVANCE',
    principal_amount: '',
    tenure_months: '',
    interest_rate: '',
    notes: '',
};

/** Same formula the backend uses, so the preview matches the saved EMI. */
const emiFor = (principal: number, annualRate: number, months: number): number | null => {
    if (!(principal > 0) || !(months > 0)) return null;
    if (!(annualRate > 0)) return Math.round((principal / months) * 100) / 100;
    const r = annualRate / 1200;
    const p = Math.pow(1 + r, months);
    return Math.round(((principal * r * p) / (p - 1)) * 100) / 100;
};

interface NewLoanDialogProps {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    onCreated?: () => void;
}

/**
 * Record a loan or salary advance for an employee. It is saved as PENDING and
 * needs an Approve on the Loans tab before payroll starts deducting the EMI —
 * so one person can enter it and another can sign it off.
 */
export const NewLoanDialog = ({ open, onOpenChange, onCreated }: NewLoanDialogProps) => {
    const { t } = useTranslation('erpClaimsLoansMain');
    const mutation = useCreateLoan();
    const schema = useMemo(() => buildSchema(t), [t]);
    const form = useForm<LoanForm>({
        resolver: zodResolver(schema),
        defaultValues: defaults,
        mode: 'onBlur',
    });

    useEffect(() => {
        if (open) form.reset(defaults);
    }, [open, form]);

    const [principal, months, rate] = useWatch({
        control: form.control,
        name: ['principal_amount', 'tenure_months', 'interest_rate'],
    });
    const emi = emiFor(Number(principal), Number(rate || 0), Number(months));

    const typeOptions = LOAN_TYPES.map((v) => ({
        _id: v,
        value: v,
        label: t(`newLoanDialog.types.${v}`),
    }));

    const onSubmit = async (v: LoanForm) => {
        try {
            await mutation.mutateAsync({
                employee_id: v.employee_id,
                loan_type: v.loan_type,
                principal_amount: Number(v.principal_amount),
                tenure_months: Number(v.tenure_months),
                interest_rate: v.interest_rate ? Number(v.interest_rate) : 0,
                notes: v.notes || undefined,
                currency: 'INR',
            });
            toast.success(t('newLoanDialog.created'));
            onCreated?.();
            onOpenChange(false);
        } catch (error) {
            reportApiError(error, {
                feature: 'erp-loans',
                tags: { action: 'create-loan' },
                fallbackMessage: t('newLoanDialog.errors.saveFailed'),
            });
        }
    };

    return (
        <MyDialog
            heading={t('newLoanDialog.heading')}
            open={open}
            onOpenChange={onOpenChange}
            dialogWidth="max-w-2xl"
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
                        onAsyncClick={form.handleSubmit(onSubmit)}
                        loadingText={t('dialog.saving')}
                    >
                        {t('newLoanDialog.submit')}
                    </MyButton>
                </div>
            }
        >
            <Form {...form}>
                <form
                    className="flex flex-col gap-4"
                    noValidate
                    onSubmit={form.handleSubmit(onSubmit)}
                >
                    <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
                        <FormField
                            control={form.control}
                            name="employee_id"
                            render={({ field }) => (
                                <FormItem className="sm:col-span-2">
                                    <FormLabel>{t('newLoanDialog.employee')}</FormLabel>
                                    <FormControl>
                                        <EmployeePicker
                                            value={field.value}
                                            onChange={field.onChange}
                                            portal={false}
                                        />
                                    </FormControl>
                                    <FormMessage />
                                </FormItem>
                            )}
                        />
                        <SelectField
                            control={form.control}
                            name="loan_type"
                            label={t('newLoanDialog.type')}
                            required
                            options={typeOptions}
                            className="w-full sm:w-full"
                        />
                        <HrTextField
                            control={form.control}
                            name="principal_amount"
                            label={t('newLoanDialog.amount')}
                            placeholder="25000"
                            inputType="number"
                            required
                        />
                        <HrTextField
                            control={form.control}
                            name="tenure_months"
                            label={t('newLoanDialog.tenure')}
                            placeholder="5"
                            inputType="number"
                            required
                        />
                        <HrTextField
                            control={form.control}
                            name="interest_rate"
                            label={t('newLoanDialog.interest')}
                            placeholder="0"
                            inputType="number"
                            description={t('newLoanDialog.interestHint')}
                        />
                    </div>
                    <HrTextareaField
                        control={form.control}
                        name="notes"
                        label={t('newLoanDialog.notes')}
                        placeholder={t('newLoanDialog.notesPlaceholder')}
                    />
                    <div className="rounded-md border border-border bg-muted/40 p-3 text-body">
                        {emi != null ? (
                            <span className="text-foreground">
                                {t('newLoanDialog.preview', {
                                    emi: formatMoney(emi, 'INR'),
                                    count: Number(months),
                                })}
                            </span>
                        ) : (
                            <span className="text-muted-foreground">
                                {t('newLoanDialog.previewEmpty')}
                            </span>
                        )}
                    </div>
                </form>
            </Form>
        </MyDialog>
    );
};
