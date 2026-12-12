import { useEffect, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { Checkbox } from '@/components/ui/checkbox';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import { Skeleton } from '@/components/ui/skeleton';
import { Switch } from '@/components/ui/switch';
import { Textarea } from '@/components/ui/textarea';
import { getInstituteId } from '@/constants/helper';
import { COMMERCE_FEATURE, COMMERCE_ROLE } from '@/lib/commerce/commerce-access';
import { useCommerceAccess } from '@/lib/commerce/use-commerce-access';
import { cn } from '@/lib/utils';
import { SectionCard } from '@/routes/commerce/-components/CatalogueBits';
import { CommercePage } from '@/routes/commerce/-components/CommercePage';
import { CommerceErrorState } from '@/routes/commerce/-components/CommerceStates';
import {
    Field,
    OrderErrorAlert,
    OrderNotice,
    inputClass,
    useOrderErrorText,
} from '@/routes/commerce/orders/-components/order-ui';
import { type OrderError, readOrderError } from '@/routes/commerce/orders/-shared/order-errors';
import { RETURN_REASONS } from '@/routes/commerce/orders/-shared/order-types';
import {
    type CheckoutSettings,
    RETURN_SHIPPING_PAYERS,
    type ReturnShippingPayer,
    checkoutSettingsKeys,
    fetchCheckoutSettings,
    updateCheckoutSettings,
} from './checkout-settings-api';
import {
    MAX_POLICY_TEXT,
    MAX_WINDOW_DAYS,
    POLICY_LOCALES,
    type PolicyLocale,
    type ReturnsForm,
    formOf,
    returnsChanged,
    returnsProblems,
    returnsUpdateBody,
    toggleReason,
    windowDaysOf,
} from './returns-settings-form';
import { settingsBackLink } from './settings-shared';

const NS = 'commerceSettingsReturns';

/**
 * Settings → Returns: the shop's return window, the reasons it accepts, whether a photo is
 * needed, who pays the return delivery and the policy text staff and messages use. Stored in
 * COMMERCE_SETTING `returns` through `PUT /checkout-settings`; the checks are warnings a manager
 * can override on a return, applied to returns created after the save.
 */
export function ReturnsSettingsPage() {
    const { t } = useTranslation('commerce');
    const { t: tr } = useTranslation(NS);
    return (
        <CommercePage
            navId="commerce-settings"
            anyFeature={[COMMERCE_FEATURE.ORDERS, COMMERCE_FEATURE.POS]}
            title={t('settings.cards.returns.title')}
            description={tr('description')}
            backTo={settingsBackLink(t)}
        >
            <ReturnsSettingsContent />
        </CommercePage>
    );
}

/** The page body; mounted only once the gate lets the person in. */
export function ReturnsSettingsContent() {
    const access = useCommerceAccess();
    const errorText = useOrderErrorText();
    // The server reads for M and Ac and writes for M (ADMIN passes both).
    const canRead = access.isManager || access.hasAnyRole([COMMERCE_ROLE.ACCOUNTANT]);
    const enabled = access.isResolved && canRead && !!getInstituteId();
    const query = useQuery({
        queryKey: checkoutSettingsKeys.all(),
        queryFn: fetchCheckoutSettings,
        enabled,
        staleTime: 30 * 1000,
    });

    if (!enabled) return null;
    if (query.isLoading) {
        return (
            <div className="flex flex-col gap-4" aria-busy="true">
                <Skeleton className="h-40 w-full" />
                <Skeleton className="h-64 w-full" />
            </div>
        );
    }
    if (query.isError || !query.data) {
        return (
            <CommerceErrorState
                message={errorText(readOrderError(query.error))}
                onRetry={() => void query.refetch()}
            />
        );
    }
    return (
        <ReturnsPolicyCard
            settings={query.data}
            editable={access.isManager}
            onReload={async () => (await query.refetch()).data}
        />
    );
}

function ReturnsPolicyCard({
    settings,
    editable,
    onReload,
}: {
    settings: CheckoutSettings;
    editable: boolean;
    onReload: () => Promise<CheckoutSettings | undefined>;
}) {
    const { t } = useTranslation('commerce');
    const { t: tr } = useTranslation(NS);
    const queryClient = useQueryClient();
    const stored = settings.returns;
    const [form, setForm] = useState<ReturnsForm>(() => formOf(stored));
    const [tried, setTried] = useState(false);
    const [error, setError] = useState<OrderError | null>(null);
    const [conflict, setConflict] = useState<string | null>(null);

    useEffect(() => setForm(formOf(stored)), [stored]);

    const problems = returnsProblems(form);
    const changed = returnsChanged(stored, form);
    const days = windowDaysOf(form);
    const noReturns = days === 0;

    const save = async () => {
        setTried(true);
        setError(null);
        setConflict(null);
        if (problems.length > 0 || !changed) return;
        try {
            const fresh = await updateCheckoutSettings(returnsUpdateBody(form, settings.version));
            // The answer is the stored value: no refetch (it may read the replica).
            queryClient.setQueryData(checkoutSettingsKeys.all(), fresh);
            setTried(false);
            toast.success(tr('saved'));
        } catch (failure) {
            const read = readOrderError(failure);
            if (read.status === 409) setConflict(read.message || tr('conflict'));
            else setError(read);
        }
    };

    const reload = async () => {
        const fresh = await onReload();
        setConflict(null);
        setTried(false);
        if (fresh) setForm(formOf(fresh.returns));
    };

    const textField = (lang: PolicyLocale) => {
        const length = form.policy_text[lang].trim().length;
        const over = length > MAX_POLICY_TEXT;
        const id = `returns-policy-${lang}`;
        return (
            <Field
                key={lang}
                label={tr(`policyText.${lang}`)}
                htmlFor={id}
                error={tried && over ? tr('errors.textTooLong', { max: MAX_POLICY_TEXT }) : null}
                hint={
                    <span className={cn(over && 'text-danger-600')}>
                        {tr('policyText.counter', { count: length, max: MAX_POLICY_TEXT })}
                    </span>
                }
            >
                <Textarea
                    id={id}
                    value={form.policy_text[lang]}
                    disabled={!editable}
                    aria-invalid={(tried && over) || undefined}
                    onChange={(event) =>
                        setForm((current) => ({
                            ...current,
                            policy_text: { ...current.policy_text, [lang]: event.target.value },
                        }))
                    }
                    className="min-h-32 text-body"
                />
            </Field>
        );
    };

    return (
        <SectionCard
            title={tr('title')}
            description={editable ? tr('cardDescription') : tr('readOnly')}
            actions={
                editable ? (
                    <MyButton
                        type="button"
                        buttonType="primary"
                        scale="medium"
                        disable={!changed}
                        onAsyncClick={save}
                        loadingText={t('common.saving')}
                    >
                        {t('common.save')}
                    </MyButton>
                ) : undefined
            }
        >
            {conflict && (
                <OrderNotice
                    tone="warning"
                    action={
                        <MyButton type="button" buttonType="secondary" scale="small" onAsyncClick={reload}>
                            {tr('reload')}
                        </MyButton>
                    }
                >
                    <p>{conflict}</p>
                </OrderNotice>
            )}
            <OrderErrorAlert error={error} />

            <div className="grid gap-4 md:grid-cols-2">
                <Field
                    label={tr('window.label')}
                    htmlFor="returns-window-days"
                    hint={noReturns ? tr('window.noReturns') : tr('window.hint', { max: MAX_WINDOW_DAYS })}
                    error={
                        tried && problems.includes('windowDays')
                            ? tr('errors.windowDays', { max: MAX_WINDOW_DAYS })
                            : null
                    }
                >
                    <input
                        id="returns-window-days"
                        inputMode="numeric"
                        disabled={!editable}
                        className={inputClass}
                        value={form.window_days}
                        aria-invalid={(tried && problems.includes('windowDays')) || undefined}
                        onChange={(event) =>
                            setForm((current) => ({
                                ...current,
                                window_days: event.target.value.replace(/[^\d]/g, '').slice(0, 3),
                            }))
                        }
                    />
                </Field>
                <div className="flex items-start justify-between gap-3 rounded-lg border border-border p-3">
                    <div className="flex flex-col gap-0.5">
                        <label htmlFor="returns-photo-required" className="text-body text-foreground">
                            {tr('photo.label')}
                        </label>
                        <span className="text-caption text-muted-foreground">{tr('photo.hint')}</span>
                    </div>
                    <Switch
                        id="returns-photo-required"
                        checked={form.photo_required}
                        disabled={!editable}
                        onCheckedChange={(checked) =>
                            setForm((current) => ({ ...current, photo_required: checked }))
                        }
                    />
                </div>
            </div>

            <fieldset className="flex flex-col gap-2">
                <legend className="mb-1.5 text-caption text-muted-foreground">{tr('reasons.label')}</legend>
                <div className="grid grid-cols-1 gap-2 sm:grid-cols-2 lg:grid-cols-3">
                    {RETURN_REASONS.map((reason) => {
                        const id = `returns-reason-${reason}`;
                        return (
                            <label
                                key={reason}
                                htmlFor={id}
                                className="flex cursor-pointer items-center gap-2 rounded-md border border-border p-3 text-body text-foreground"
                            >
                                <Checkbox
                                    id={id}
                                    checked={form.allowed_reasons.includes(reason)}
                                    disabled={!editable}
                                    onCheckedChange={(checked) =>
                                        setForm((current) => toggleReason(current, reason, checked === true))
                                    }
                                />
                                {tr(`reasons.options.${reason}`)}
                            </label>
                        );
                    })}
                </div>
                {tried && problems.includes('reasons') ? (
                    <p role="alert" className="text-caption text-danger-600">
                        {tr('errors.reasons')}
                    </p>
                ) : (
                    <p className="text-caption text-muted-foreground">{tr('reasons.hint')}</p>
                )}
            </fieldset>

            <fieldset className="flex flex-col gap-2">
                <legend className="mb-1.5 text-caption text-muted-foreground">{tr('shipping.label')}</legend>
                <RadioGroup
                    value={form.return_shipping_paid_by}
                    disabled={!editable}
                    onValueChange={(value) =>
                        setForm((current) => ({ ...current, return_shipping_paid_by: value as ReturnShippingPayer }))
                    }
                    className="grid grid-cols-1 gap-2 sm:grid-cols-2"
                >
                    {RETURN_SHIPPING_PAYERS.map((payer) => (
                        <label
                            key={payer}
                            className="flex cursor-pointer items-start gap-2 rounded-lg border border-border p-3"
                        >
                            <RadioGroupItem value={payer} className="mt-0.5" aria-label={tr(`shipping.options.${payer}`)} />
                            <span className="text-body text-foreground">{tr(`shipping.options.${payer}`)}</span>
                        </label>
                    ))}
                </RadioGroup>
            </fieldset>

            <div className="grid gap-4 md:grid-cols-2">{POLICY_LOCALES.map((lang) => textField(lang))}</div>

            <ul className="flex list-disc flex-col gap-1 ps-5 text-caption text-muted-foreground">
                <li>{tr('notes.collectionWins')}</li>
                <li>{tr('notes.policyTextUse')}</li>
                <li>{tr('notes.warningsOnly')}</li>
            </ul>
            {editable && <p className="text-caption text-muted-foreground">{tr('appliesFromNow')}</p>}
        </SectionCard>
    );
}
