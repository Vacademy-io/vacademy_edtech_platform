/**
 * Settings → Fee controls (institute ADMIN only).
 *
 * The switches behind day close, payment-date limits, discount approval and refunds, and the
 * period lock. Every switch is off until an admin turns it on here; an institute that never
 * opens this screen sees no change anywhere.
 */
import { useEffect, useMemo } from 'react';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { useTranslation } from 'react-i18next';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import {
    Form,
    FormControl,
    FormDescription,
    FormField,
    FormItem,
    FormLabel,
    FormMessage,
} from '@/components/ui/form';
import { Skeleton } from '@/components/ui/skeleton';
import { Switch } from '@/components/ui/switch';
import { getInstituteId } from '@/constants/helper';
import { cn } from '@/lib/utils';
import { FEE_CONTROLS_NS, refusalText } from '@/components/fee-controls/parts';
import { useInstituteCentres } from '@/routes/financial-management/manage-finances/-hooks/useInstituteCentres';
import {
    FEE_CONTROLS_QUERY_KEY,
    fetchFeeControlSettings,
    saveFeeControlSettings,
    type FeeControlValues,
} from '@/services/fee-controls';
import { PeriodLockCard } from './PeriodLockCard';

/**
 * The form asks the two date questions as "limit it" switches, so that every switch on this
 * screen is off for an institute that has changed nothing.
 */
interface FeeControlsFormValues {
    dayClose: boolean;
    limitBackdate: boolean;
    maxBackdateDays: string;
    blockFutureDates: boolean;
    discountApproval: boolean;
    discountAutoApprovePercent: string;
    refunds: boolean;
    reverseLedgerOnRetract: boolean;
    fullVoidUnwind: boolean;
}

type SwitchName =
    | 'dayClose'
    | 'limitBackdate'
    | 'blockFutureDates'
    | 'discountApproval'
    | 'refunds'
    | 'reverseLedgerOnRetract'
    | 'fullVoidUnwind';

const EMPTY_FORM: FeeControlsFormValues = {
    dayClose: false,
    limitBackdate: false,
    maxBackdateDays: '',
    blockFutureDates: false,
    discountApproval: false,
    discountAutoApprovePercent: '0',
    refunds: false,
    reverseLedgerOnRetract: false,
    fullVoidUnwind: false,
};

const toFormValues = (values: FeeControlValues): FeeControlsFormValues => ({
    dayClose: values.dayClose,
    limitBackdate: values.maxBackdateDays !== null,
    maxBackdateDays: values.maxBackdateDays === null ? '' : String(values.maxBackdateDays),
    blockFutureDates: !values.allowFutureDatedPayments,
    discountApproval: values.discountApproval,
    discountAutoApprovePercent: String(values.discountAutoApprovePercent),
    refunds: values.refunds,
    reverseLedgerOnRetract: values.reverseLedgerOnRetract,
    fullVoidUnwind: values.fullVoidUnwind,
});

const toValues = (form: FeeControlsFormValues): FeeControlValues => ({
    dayClose: form.dayClose,
    maxBackdateDays: form.limitBackdate ? Number(form.maxBackdateDays.trim()) : null,
    allowFutureDatedPayments: !form.blockFutureDates,
    discountApproval: form.discountApproval,
    // Kept while approval is off, so turning it back on brings the same limit.
    discountAutoApprovePercent: Number(form.discountAutoApprovePercent.trim() || '0'),
    refunds: form.refunds,
    reverseLedgerOnRetract: form.reverseLedgerOnRetract,
    fullVoidUnwind: form.fullVoidUnwind,
});

export default function FeeControlsSettings() {
    const { t } = useTranslation(FEE_CONTROLS_NS);
    const queryClient = useQueryClient();
    const instituteId = getInstituteId() ?? '';
    const { hasCentres, centreTerm } = useInstituteCentres();
    const terms = { centre: centreTerm };

    const query = useQuery({
        queryKey: [FEE_CONTROLS_QUERY_KEY, instituteId],
        queryFn: () => fetchFeeControlSettings(instituteId),
        enabled: !!instituteId,
        retry: 1,
        // A refetch resets the form, so it must not happen while the admin is editing.
        refetchOnWindowFocus: false,
        refetchOnReconnect: false,
    });

    const schema = useMemo(
        () =>
            z
                .object({
                    dayClose: z.boolean(),
                    limitBackdate: z.boolean(),
                    maxBackdateDays: z.string(),
                    blockFutureDates: z.boolean(),
                    discountApproval: z.boolean(),
                    discountAutoApprovePercent: z.string().refine((value) => {
                        if (value.trim() === '') return true;
                        const n = Number(value.trim());
                        return Number.isFinite(n) && n >= 0 && n <= 100;
                    }, t('settings.freeLimit.error')),
                    refunds: z.boolean(),
                    reverseLedgerOnRetract: z.boolean(),
                    fullVoidUnwind: z.boolean(),
                })
                .superRefine((values, ctx) => {
                    if (!values.limitBackdate) return;
                    const text = values.maxBackdateDays.trim();
                    const n = Number(text);
                    if (text === '' || !Number.isInteger(n) || n < 0 || n > 3650) {
                        ctx.addIssue({
                            code: z.ZodIssueCode.custom,
                            path: ['maxBackdateDays'],
                            message: t('settings.backdateDays.error'),
                        });
                    }
                }),
        [t]
    );

    const form = useForm<FeeControlsFormValues>({
        resolver: zodResolver(schema),
        defaultValues: EMPTY_FORM,
        mode: 'onBlur',
    });

    useEffect(() => {
        if (query.data) form.reset(toFormValues(query.data));
    }, [query.data, form]);

    const limitBackdate = form.watch('limitBackdate');
    const approvalOn = form.watch('discountApproval');

    const save = form.handleSubmit(async (formValues) => {
        try {
            const saved = await saveFeeControlSettings(instituteId, toValues(formValues));
            queryClient.setQueryData([FEE_CONTROLS_QUERY_KEY, instituteId], saved);
            form.reset(toFormValues(saved));
            toast.success(t('settings.saved'));
        } catch (error) {
            toast.error(refusalText(error, t('settings.saveFailed')));
        }
    });

    const switchRow = (name: SwitchName, label: string, help: string) => (
        <FormField
            control={form.control}
            name={name}
            render={({ field }) => (
                <FormItem className="flex items-start justify-between gap-4">
                    <div className="flex min-w-0 flex-col gap-1">
                        <FormLabel>{label}</FormLabel>
                        <FormDescription>{help}</FormDescription>
                    </div>
                    <FormControl>
                        <Switch checked={field.value} onCheckedChange={field.onChange} />
                    </FormControl>
                </FormItem>
            )}
        />
    );

    const numberRow = (
        name: 'maxBackdateDays' | 'discountAutoApprovePercent',
        label: string,
        help: string,
        disabled: boolean,
        limits: { max: number; step: string; inputMode: 'numeric' | 'decimal' }
    ) => (
        <FormField
            control={form.control}
            name={name}
            render={({ field: { value, onChange, ...field } }) => (
                <FormItem className="ms-0 sm:ms-4">
                    <FormLabel className={cn(disabled && 'text-neutral-400')}>{label}</FormLabel>
                    <FormControl>
                        <MyInput
                            {...field}
                            inputType="number"
                            inputMode={limits.inputMode}
                            min={0}
                            max={limits.max}
                            step={limits.step}
                            input={value}
                            onChangeFunction={onChange}
                            disabled={disabled}
                        />
                    </FormControl>
                    <FormDescription>{help}</FormDescription>
                    <FormMessage />
                </FormItem>
            )}
        />
    );

    const section = (title: string) => (
        <h3 className="border-t border-neutral-200 pt-5 text-subtitle font-semibold text-neutral-800 first:border-t-0 first:pt-0">
            {title}
        </h3>
    );

    return (
        <div className="flex flex-col gap-6 p-4 sm:p-6">
            <Card>
                <CardHeader>
                    <CardTitle>{t('settings.title')}</CardTitle>
                    <CardDescription>{t('settings.description')}</CardDescription>
                </CardHeader>
                <CardContent>
                    {query.isPending && (
                        <div className="flex flex-col gap-4">
                            <Skeleton className="h-10 w-full" />
                            <Skeleton className="h-10 w-full" />
                            <Skeleton className="h-10 w-full" />
                            <Skeleton className="h-10 w-full" />
                        </div>
                    )}
                    {query.isError && (
                        <div
                            role="alert"
                            className="flex flex-wrap items-center gap-3 text-body text-danger-600"
                        >
                            {t('settings.loadFailed')}
                            <MyButton
                                type="button"
                                buttonType="text"
                                scale="small"
                                onClick={() => void query.refetch()}
                            >
                                {t('retry')}
                            </MyButton>
                        </div>
                    )}
                    {query.isSuccess && (
                        <Form {...form}>
                            <form onSubmit={save} className="flex flex-col gap-5" noValidate>
                                {section(t('settings.sections.dayClose'))}
                                {switchRow(
                                    'dayClose',
                                    t('settings.dayClose.label'),
                                    hasCentres
                                        ? t('settings.dayClose.helpCentres', terms)
                                        : t('settings.dayClose.help')
                                )}

                                {section(t('settings.sections.dates'))}
                                {switchRow(
                                    'limitBackdate',
                                    t('settings.limitBackdate.label'),
                                    t('settings.limitBackdate.help')
                                )}
                                {limitBackdate &&
                                    numberRow(
                                        'maxBackdateDays',
                                        t('settings.backdateDays.label'),
                                        t('settings.backdateDays.help'),
                                        false,
                                        { max: 3650, step: '1', inputMode: 'numeric' }
                                    )}
                                {switchRow(
                                    'blockFutureDates',
                                    t('settings.blockFutureDates.label'),
                                    t('settings.blockFutureDates.help')
                                )}

                                {section(t('settings.sections.discounts'))}
                                {switchRow(
                                    'discountApproval',
                                    t('settings.discountApproval.label'),
                                    t('settings.discountApproval.help')
                                )}
                                {numberRow(
                                    'discountAutoApprovePercent',
                                    t('settings.freeLimit.label'),
                                    approvalOn
                                        ? t('settings.freeLimit.help')
                                        : t('settings.freeLimit.helpOff'),
                                    !approvalOn,
                                    { max: 100, step: 'any', inputMode: 'decimal' }
                                )}
                                {switchRow(
                                    'reverseLedgerOnRetract',
                                    t('settings.reverseLedgerOnRetract.label'),
                                    t('settings.reverseLedgerOnRetract.help')
                                )}

                                {section(t('settings.sections.refunds'))}
                                {switchRow(
                                    'refunds',
                                    t('settings.refunds.label'),
                                    t('settings.refunds.help')
                                )}
                                {switchRow(
                                    'fullVoidUnwind',
                                    t('settings.fullVoidUnwind.label'),
                                    t('settings.fullVoidUnwind.help')
                                )}

                                <div className="flex justify-end">
                                    <MyButton
                                        type="submit"
                                        buttonType="primary"
                                        disable={
                                            !form.formState.isDirty || form.formState.isSubmitting
                                        }
                                    >
                                        {form.formState.isSubmitting
                                            ? t('settings.saving')
                                            : t('settings.save')}
                                    </MyButton>
                                </div>
                            </form>
                        </Form>
                    )}
                </CardContent>
            </Card>

            {instituteId && <PeriodLockCard instituteId={instituteId} />}
        </div>
    );
}
