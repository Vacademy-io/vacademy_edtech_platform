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
import { cn } from '@/lib/utils';
import {
    CENTRE_SETTINGS_QUERY_KEY,
    fetchCentreSettings,
    saveCentreSettings,
    type CentreSettingsValues,
} from '@/services/centre-settings';

const NAMESPACE = 'settingsBillingIdentities';

interface CentreRulesFormValues {
    scopeFinanceToCentre: boolean;
    centreCollection: boolean;
    centreMaxDiscountPercent: string;
    centreFeePlanEnrolment: boolean;
}

const toFormValues = (values: CentreSettingsValues): CentreRulesFormValues => ({
    scopeFinanceToCentre: values.scopeFinanceToCentre,
    centreCollection: values.centreCollection,
    centreMaxDiscountPercent: String(values.centreMaxDiscountPercent),
    centreFeePlanEnrolment: values.centreFeePlanEnrolment,
});

/**
 * What the staff of a centre may see and do with fees. Rendered only for an institute that has
 * centres (the parent decides), so an institute without them sees nothing here.
 */
export function CentreRulesCard({
    instituteId,
    centreTerm,
}: {
    instituteId: string;
    centreTerm: string;
}) {
    const { t } = useTranslation(NAMESPACE);
    const queryClient = useQueryClient();
    const terms = { centre: centreTerm };

    const query = useQuery({
        queryKey: [CENTRE_SETTINGS_QUERY_KEY, instituteId],
        queryFn: () => fetchCentreSettings(instituteId),
        retry: 1,
        // A refetch resets the form, so it must not happen while the admin is editing.
        refetchOnWindowFocus: false,
        refetchOnReconnect: false,
    });

    const schema = useMemo(
        () =>
            z.object({
                scopeFinanceToCentre: z.boolean(),
                centreCollection: z.boolean(),
                centreMaxDiscountPercent: z.string().refine((value) => {
                    if (value.trim() === '') return true;
                    const n = Number(value.trim());
                    return Number.isFinite(n) && n >= 0 && n <= 100;
                }, t('centreRules.maxDiscount.error')),
                centreFeePlanEnrolment: z.boolean(),
            }),
        [t]
    );

    const form = useForm<CentreRulesFormValues>({
        resolver: zodResolver(schema),
        defaultValues: {
            scopeFinanceToCentre: false,
            centreCollection: false,
            centreMaxDiscountPercent: '0',
            centreFeePlanEnrolment: false,
        },
        mode: 'onBlur',
    });

    useEffect(() => {
        if (query.data) form.reset(toFormValues(query.data));
    }, [query.data, form]);

    const collectionOn = form.watch('centreCollection');

    const save = form.handleSubmit(async (values) => {
        try {
            const saved = await saveCentreSettings(instituteId, {
                scopeFinanceToCentre: values.scopeFinanceToCentre,
                centreCollection: values.centreCollection,
                centreMaxDiscountPercent: Number(values.centreMaxDiscountPercent.trim() || '0'),
                // The switch is off limits while collection is off, so it is saved as off.
                centreFeePlanEnrolment: values.centreCollection && values.centreFeePlanEnrolment,
            });
            queryClient.setQueryData([CENTRE_SETTINGS_QUERY_KEY, instituteId], saved);
            form.reset(toFormValues(saved));
            toast.success(t('centreRules.saved'));
        } catch {
            toast.error(t('centreRules.saveFailed'));
        }
    });

    const switchRow = (
        name: 'scopeFinanceToCentre' | 'centreCollection' | 'centreFeePlanEnrolment',
        label: string,
        help: string,
        disabled = false
    ) => (
        <FormField
            control={form.control}
            name={name}
            render={({ field }) => (
                <FormItem className="flex items-start justify-between gap-4">
                    <div className="flex min-w-0 flex-col gap-1">
                        <FormLabel className={cn(disabled && 'text-neutral-400')}>
                            {label}
                        </FormLabel>
                        <FormDescription>
                            {help}
                            {disabled && ` ${t('centreRules.needsCollection')}`}
                        </FormDescription>
                    </div>
                    <FormControl>
                        <Switch
                            checked={disabled ? false : field.value}
                            disabled={disabled}
                            onCheckedChange={(checked) => {
                                field.onChange(checked);
                                // Turning collection off also turns off what depends on it.
                                if (name === 'centreCollection' && !checked) {
                                    form.setValue('centreFeePlanEnrolment', false, {
                                        shouldDirty: true,
                                    });
                                }
                            }}
                        />
                    </FormControl>
                </FormItem>
            )}
        />
    );

    return (
        <Card>
            <CardHeader>
                <CardTitle>{t('centreRules.title', terms)}</CardTitle>
                <CardDescription>{t('centreRules.description', terms)}</CardDescription>
            </CardHeader>
            <CardContent>
                {query.isPending && (
                    <div className="flex flex-col gap-4">
                        <Skeleton className="h-10 w-full" />
                        <Skeleton className="h-10 w-full" />
                        <Skeleton className="h-10 w-full" />
                    </div>
                )}
                {query.isError && (
                    <div className="flex flex-wrap items-center gap-3 text-body text-danger-600">
                        {t('centreRules.loadFailed')}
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
                            {switchRow(
                                'scopeFinanceToCentre',
                                t('centreRules.scope.label', terms),
                                t('centreRules.scope.help', terms)
                            )}
                            {switchRow(
                                'centreCollection',
                                t('centreRules.collection.label', terms),
                                t('centreRules.collection.help', terms)
                            )}
                            <FormField
                                control={form.control}
                                name="centreMaxDiscountPercent"
                                render={({ field: { value, onChange, ...field } }) => (
                                    <FormItem>
                                        <FormLabel
                                            className={cn(!collectionOn && 'text-neutral-400')}
                                        >
                                            {t('centreRules.maxDiscount.label')}
                                        </FormLabel>
                                        <FormControl>
                                            <MyInput
                                                {...field}
                                                inputType="number"
                                                inputMode="decimal"
                                                min={0}
                                                max={100}
                                                step="any"
                                                input={value}
                                                onChangeFunction={onChange}
                                                disabled={!collectionOn}
                                            />
                                        </FormControl>
                                        <FormDescription>
                                            {t('centreRules.maxDiscount.help')}
                                            {!collectionOn &&
                                                ` ${t('centreRules.needsCollection')}`}
                                        </FormDescription>
                                        <FormMessage />
                                    </FormItem>
                                )}
                            />
                            {switchRow(
                                'centreFeePlanEnrolment',
                                t('centreRules.feePlan.label', terms),
                                t('centreRules.feePlan.help'),
                                !collectionOn
                            )}
                            <div className="flex justify-end">
                                <MyButton
                                    type="submit"
                                    buttonType="primary"
                                    disable={!form.formState.isDirty || form.formState.isSubmitting}
                                >
                                    {form.formState.isSubmitting
                                        ? t('centreRules.saving')
                                        : t('centreRules.save')}
                                </MyButton>
                            </div>
                        </form>
                    </Form>
                )}
            </CardContent>
        </Card>
    );
}
