import { useMemo, useState, type ReactNode } from 'react';
import { useForm, type Control, type FieldPath } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { useQuery } from '@tanstack/react-query';
import { Info } from '@phosphor-icons/react';
import { MyDialog } from '@/components/design-system/dialog';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { MultiSelect } from '@/components/design-system/multi-select';
import { Alert, AlertDescription } from '@/components/ui/alert';
import {
    Form,
    FormControl,
    FormDescription,
    FormField,
    FormItem,
    FormLabel,
    FormMessage,
} from '@/components/ui/form';
import { Switch } from '@/components/ui/switch';
import { Textarea } from '@/components/ui/textarea';
import { fetchOfflinePaymentModes } from '@/services/offline-payment-modes';
import {
    NUMBER_PREFIX_PATTERN,
    applyCentreAssignments,
    billingProfileErrorMessage,
    buildBillingProfilePayload,
    centreOwners,
    createBillingProfile,
    planCentreAssignments,
    toBillingProfileFormValues,
    updateBillingProfile,
    type BillingProfile,
    type BillingProfileFormValues,
} from '@/services/billing-profiles';
import type { InstituteCentre } from '@/routes/financial-management/manage-finances/-hooks/useInstituteCentres';

const NAMESPACE = 'settingsBillingIdentities';

interface BillingIdentityFormDialogProps {
    open: boolean;
    instituteId: string;
    /** The identity being edited; null adds a new one. */
    profile: BillingProfile | null;
    /** Every identity of the institute, to say which one a centre uses now. */
    profiles: BillingProfile[];
    centres: InstituteCentre[];
    hasCentres: boolean;
    centreTerm: string;
    centresTerm: string;
    onClose: () => void;
    /** `centresFailed` is true when the identity saved but a centre could not be updated. */
    onSaved: (result: { created: boolean; centresFailed: boolean }) => void | Promise<unknown>;
}

export function BillingIdentityFormDialog(props: BillingIdentityFormDialogProps) {
    const { t } = useTranslation(NAMESPACE);
    return (
        <MyDialog
            open={props.open}
            onOpenChange={(next) => {
                if (!next) props.onClose();
            }}
            heading={props.profile ? t('form.editTitle') : t('form.createTitle')}
            dialogWidth="max-w-3xl"
        >
            {props.open && <BillingIdentityForm key={props.profile?.id ?? 'new'} {...props} />}
        </MyDialog>
    );
}

function buildSchema(t: TFunction) {
    const optional = (max: number) => z.string().max(max, t('form.errors.tooLong', { max }));
    return z.object({
        name: z
            .string()
            .trim()
            .min(1, t('form.errors.nameRequired'))
            .max(255, t('form.errors.tooLong', { max: 255 })),
        display_name: optional(512),
        legal_name: optional(512),
        contact_phone: optional(64),
        contact_email: z
            .string()
            .max(320, t('form.errors.tooLong', { max: 320 }))
            .refine(
                (value) =>
                    value.trim() === '' || z.string().email().safeParse(value.trim()).success,
                t('form.errors.email')
            ),
        website: optional(512),
        address_line: z.string(),
        city: optional(255),
        state: optional(255),
        state_code: optional(16),
        pin_code: optional(32),
        country: optional(255),
        tax_id_label: optional(64),
        tax_id: optional(64),
        number_prefix: z
            .string()
            .refine(
                (value) => value.trim() === '' || NUMBER_PREFIX_PATTERN.test(value.trim()),
                t('form.errors.prefix')
            ),
        number_start_from: z
            .string()
            .refine(
                (value) => value.trim() === '' || /^\d{1,15}$/.test(value.trim()),
                t('form.errors.startNumber')
            ),
        footer_text: z.string(),
        terms_text: z.string(),
        bank_details: z.string(),
        offline_payment_modes: z.array(z.string()),
        centre_ids: z.array(z.string()),
        is_default: z.boolean(),
        active: z.boolean(),
    });
}

type TextFieldName = {
    [K in keyof BillingProfileFormValues]: BillingProfileFormValues[K] extends string ? K : never;
}[keyof BillingProfileFormValues];

function Section({ title, children }: { title: string; children: ReactNode }) {
    return (
        <section className="flex flex-col gap-3">
            <h3 className="text-subtitle font-semibold text-neutral-800">{title}</h3>
            {children}
        </section>
    );
}

function TextField({
    control,
    name,
    label,
    help,
    placeholder,
    required,
    disabled,
    inputType = 'text',
    inputMode,
}: {
    control: Control<BillingProfileFormValues>;
    name: TextFieldName & FieldPath<BillingProfileFormValues>;
    label: string;
    help?: ReactNode;
    placeholder?: string;
    required?: boolean;
    disabled?: boolean;
    inputType?: string;
    inputMode?: 'numeric' | 'email' | 'tel' | 'url';
}) {
    return (
        <FormField
            control={control}
            name={name}
            render={({ field: { value, onChange, ...field } }) => (
                <FormItem>
                    <FormLabel>
                        {label}
                        {required && <span className="text-danger-600"> *</span>}
                    </FormLabel>
                    <FormControl>
                        <MyInput
                            {...field}
                            inputType={inputType}
                            inputMode={inputMode}
                            inputPlaceholder={placeholder}
                            input={value}
                            onChangeFunction={onChange}
                            disabled={disabled}
                            className="sm:w-full"
                        />
                    </FormControl>
                    {help && <FormDescription>{help}</FormDescription>}
                    <FormMessage />
                </FormItem>
            )}
        />
    );
}

function LongTextField({
    control,
    name,
    label,
    help,
    rows = 3,
}: {
    control: Control<BillingProfileFormValues>;
    name: TextFieldName & FieldPath<BillingProfileFormValues>;
    label: string;
    help?: string;
    rows?: number;
}) {
    return (
        <FormField
            control={control}
            name={name}
            render={({ field }) => (
                <FormItem>
                    <FormLabel>{label}</FormLabel>
                    <FormControl>
                        <Textarea {...field} rows={rows} />
                    </FormControl>
                    {help && <FormDescription>{help}</FormDescription>}
                    <FormMessage />
                </FormItem>
            )}
        />
    );
}

function SwitchField({
    control,
    name,
    label,
    help,
}: {
    control: Control<BillingProfileFormValues>;
    name: 'is_default' | 'active';
    label: string;
    help: string;
}) {
    return (
        <FormField
            control={control}
            name={name}
            render={({ field }) => (
                <FormItem className="flex items-start justify-between gap-4 rounded-lg border border-neutral-200 p-3">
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
}

function BillingIdentityForm({
    instituteId,
    profile,
    profiles,
    centres,
    hasCentres,
    centreTerm,
    centresTerm,
    onClose,
    onSaved,
}: Omit<BillingIdentityFormDialogProps, 'open'>) {
    const { t } = useTranslation(NAMESPACE);
    const schema = useMemo(() => buildSchema(t), [t]);
    const form = useForm<BillingProfileFormValues>({
        resolver: zodResolver(schema),
        defaultValues: toBillingProfileFormValues(profile),
        mode: 'onBlur',
    });
    const [failure, setFailure] = useState<string | null>(null);

    const prefixLocked = !!profile && (profile.documents_issued ?? 0) > 0;
    const savedPrefix = (profile?.number_prefix ?? '').trim();
    const prefixChanged = !!profile && form.watch('number_prefix').trim() !== savedPrefix;

    const modesQuery = useQuery({
        queryKey: ['offline-payment-modes', instituteId],
        queryFn: () => fetchOfflinePaymentModes(instituteId),
        staleTime: 5 * 60 * 1000,
        retry: 1,
    });
    const selectedModes = form.watch('offline_payment_modes');
    const modeOptions = useMemo(() => {
        const options: { label: string; value: string }[] = [];
        const seen = new Set<string>();
        for (const mode of modesQuery.data?.modes ?? []) {
            const value = (mode.code ?? '').trim().toUpperCase();
            if (!value || seen.has(value) || mode.active === false) continue;
            seen.add(value);
            options.push({ label: mode.label || value, value });
        }
        // A saved mode the institute has since removed or switched off stays visible, so it can be unticked.
        for (const value of selectedModes) {
            if (!seen.has(value)) {
                seen.add(value);
                options.push({ label: value, value });
            }
        }
        return options;
    }, [modesQuery.data, selectedModes]);

    const centreOptions = useMemo(() => {
        const owners = centreOwners(profiles);
        return centres.map((centre) => {
            const owner = owners[centre.id];
            const usesOther = owner && owner.id !== profile?.id;
            return {
                value: centre.id,
                label: usesOther
                    ? t('form.centres.usesOther', { name: centre.name, identity: owner.name })
                    : centre.name,
            };
        });
    }, [centres, profiles, profile?.id, t]);

    const submit = form.handleSubmit(async (values) => {
        setFailure(null);
        let saved: BillingProfile;
        try {
            const body = buildBillingProfilePayload(values, profile);
            saved = profile
                ? await updateBillingProfile(instituteId, profile.id, body)
                : await createBillingProfile(instituteId, body);
        } catch (error) {
            setFailure(billingProfileErrorMessage(error) ?? t('form.saveFailed'));
            return;
        }
        // Centres are only touched when the field was shown: an institute without centres, or
        // one whose centre list did not load, never changes an assignment from here.
        let centresFailed = false;
        if (hasCentres) {
            const plan = planCentreAssignments(profile?.centre_ids, values.centre_ids);
            if (plan.assign.length > 0 || plan.unassign.length > 0) {
                const result = await applyCentreAssignments(instituteId, saved.id, plan);
                centresFailed = result.failed.length > 0;
            }
        }
        await onSaved({ created: !profile, centresFailed });
    });

    const { isSubmitting, errors, submitCount } = form.formState;
    const hasFieldErrors = submitCount > 0 && Object.keys(errors).length > 0;

    return (
        <Form {...form}>
            <form onSubmit={submit} className="flex flex-col gap-6" noValidate>
                <Section title={t('form.sections.seller')}>
                    <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
                        <TextField
                            control={form.control}
                            name="name"
                            label={t('form.name.label')}
                            help={t('form.name.help')}
                            placeholder={t('form.name.placeholder')}
                            required
                        />
                        <TextField
                            control={form.control}
                            name="legal_name"
                            label={t('form.legalName.label')}
                            help={t('form.legalName.help')}
                        />
                        <TextField
                            control={form.control}
                            name="display_name"
                            label={t('form.displayName.label')}
                            help={t('form.displayName.help')}
                        />
                        <TextField
                            control={form.control}
                            name="contact_phone"
                            label={t('form.contactPhone.label')}
                            inputMode="tel"
                        />
                        <TextField
                            control={form.control}
                            name="contact_email"
                            label={t('form.contactEmail.label')}
                            inputType="email"
                            inputMode="email"
                        />
                        <TextField
                            control={form.control}
                            name="website"
                            label={t('form.website.label')}
                            inputMode="url"
                        />
                    </div>
                </Section>

                <Section title={t('form.sections.address')}>
                    <LongTextField
                        control={form.control}
                        name="address_line"
                        label={t('form.addressLine.label')}
                        rows={2}
                    />
                    <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
                        <TextField
                            control={form.control}
                            name="city"
                            label={t('form.city.label')}
                        />
                        <TextField
                            control={form.control}
                            name="state"
                            label={t('form.state.label')}
                        />
                        <TextField
                            control={form.control}
                            name="pin_code"
                            label={t('form.pinCode.label')}
                        />
                        <TextField
                            control={form.control}
                            name="country"
                            label={t('form.country.label')}
                        />
                    </div>
                </Section>

                <Section title={t('form.sections.tax')}>
                    <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
                        <TextField
                            control={form.control}
                            name="tax_id_label"
                            label={t('form.taxIdLabel.label')}
                            placeholder={t('form.taxIdLabel.placeholder')}
                        />
                        <TextField
                            control={form.control}
                            name="tax_id"
                            label={t('form.taxId.label')}
                        />
                        <TextField
                            control={form.control}
                            name="state_code"
                            label={t('form.stateCode.label')}
                            help={t('form.stateCode.help')}
                        />
                    </div>
                </Section>

                <Section title={t('form.sections.numbering')}>
                    <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
                        <TextField
                            control={form.control}
                            name="number_prefix"
                            label={t('form.numberPrefix.label')}
                            placeholder={t('form.numberPrefix.placeholder')}
                            disabled={prefixLocked}
                            help={t('form.numberPrefix.help')}
                        />
                        <TextField
                            control={form.control}
                            name="number_start_from"
                            label={t('form.numberStartFrom.label')}
                            help={t('form.numberStartFrom.help')}
                            inputMode="numeric"
                        />
                    </div>
                    <Alert variant={prefixChanged && !prefixLocked ? 'destructive' : 'default'}>
                        <Info className="size-4" />
                        <AlertDescription>
                            {prefixLocked
                                ? t('form.numberPrefix.locked')
                                : t('form.numberPrefix.newSeries')}
                        </AlertDescription>
                    </Alert>
                </Section>

                <Section title={t('form.sections.receiptText')}>
                    <LongTextField
                        control={form.control}
                        name="footer_text"
                        label={t('form.footerText.label')}
                        help={t('form.footerText.help')}
                        rows={2}
                    />
                    <LongTextField
                        control={form.control}
                        name="terms_text"
                        label={t('form.termsText.label')}
                    />
                </Section>

                <Section title={t('form.sections.bank')}>
                    <LongTextField
                        control={form.control}
                        name="bank_details"
                        label={t('form.bankDetails.label')}
                        help={t('form.bankDetails.help')}
                    />
                </Section>

                <Section title={t('form.sections.offlineModes')}>
                    <FormField
                        control={form.control}
                        name="offline_payment_modes"
                        render={({ field }) => (
                            <FormItem>
                                <FormLabel>{t('form.offlineModes.label')}</FormLabel>
                                <FormControl>
                                    <MultiSelect
                                        options={modeOptions}
                                        selected={field.value}
                                        onChange={field.onChange}
                                        placeholder={t('form.offlineModes.placeholder')}
                                        portal={false}
                                        checkboxes
                                        disabled={modesQuery.isLoading}
                                    />
                                </FormControl>
                                <FormDescription>
                                    {modesQuery.isError
                                        ? t('form.offlineModes.loadFailed')
                                        : t('form.offlineModes.help')}
                                </FormDescription>
                                <FormMessage />
                            </FormItem>
                        )}
                    />
                </Section>

                <Section title={t('form.sections.usage')}>
                    {hasCentres && (
                        <FormField
                            control={form.control}
                            name="centre_ids"
                            render={({ field }) => (
                                <FormItem>
                                    <FormLabel>
                                        {t('form.centres.label', { centres: centresTerm })}
                                    </FormLabel>
                                    <FormControl>
                                        <MultiSelect
                                            options={centreOptions}
                                            selected={field.value}
                                            onChange={field.onChange}
                                            placeholder={t('form.centres.placeholder', {
                                                centres: centresTerm,
                                            })}
                                            portal={false}
                                            checkboxes
                                        />
                                    </FormControl>
                                    <FormDescription>
                                        {t('form.centres.help', {
                                            centre: centreTerm,
                                            centres: centresTerm,
                                        })}
                                    </FormDescription>
                                    <FormMessage />
                                </FormItem>
                            )}
                        />
                    )}
                    <SwitchField
                        control={form.control}
                        name="is_default"
                        label={t('form.isDefault.label')}
                        help={t('form.isDefault.help')}
                    />
                    <SwitchField
                        control={form.control}
                        name="active"
                        label={t('form.active.label')}
                        help={t('form.active.help')}
                    />
                </Section>

                {(failure || hasFieldErrors) && (
                    <Alert variant="destructive" role="alert">
                        <AlertDescription>{failure ?? t('form.fixErrors')}</AlertDescription>
                    </Alert>
                )}

                <div className="flex flex-col-reverse gap-2 sm:flex-row sm:justify-end">
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        onClick={onClose}
                        disable={isSubmitting}
                    >
                        {t('form.cancel')}
                    </MyButton>
                    <MyButton type="submit" buttonType="primary" disable={isSubmitting}>
                        {isSubmitting ? t('form.saving') : t('form.save')}
                    </MyButton>
                </div>
            </form>
        </Form>
    );
}
