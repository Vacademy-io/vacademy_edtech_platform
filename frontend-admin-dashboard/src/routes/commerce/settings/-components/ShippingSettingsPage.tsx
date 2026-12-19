import { useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { Skeleton } from '@/components/ui/skeleton';
import { getInstituteId } from '@/constants/helper';
import { COMMERCE_FEATURE, COMMERCE_ROLE } from '@/lib/commerce/commerce-access';
import { useCommerceAccess } from '@/lib/commerce/use-commerce-access';
import { cn } from '@/lib/utils';
import { SectionCard } from '@/routes/commerce/-components/CatalogueBits';
import { CommercePage } from '@/routes/commerce/-components/CommercePage';
import { CommerceErrorState } from '@/routes/commerce/-components/CommerceStates';
import { useTaxClasses, useTaxSettings } from '@/routes/commerce/-shared/commerce-hooks';
import {
    Field,
    OrderErrorAlert,
    OrderNotice,
    inputClass,
    useOrderErrorText,
} from '@/routes/commerce/orders/-components/order-ui';
import { type OrderError, readOrderError } from '@/routes/commerce/orders/-shared/order-errors';
import {
    type CheckoutSettings,
    checkoutSettingsKeys,
    fetchCheckoutSettings,
    updateCheckoutSettings,
} from './checkout-settings-api';
import { CodSettingsSection } from './CodSettingsSection';
import {
    type CheckoutForm,
    MAX_DISPATCH_PROMISE,
    MAX_HOLD_MINUTES,
    MIN_HOLD_MINUTES,
    checkoutChanged,
    checkoutFormOf,
    checkoutProblems,
    checkoutUpdateBody,
} from './cod-form';
import { settingsBackLink } from './settings-shared';
import { fetchShippingRule, shippingRuleKeys } from './shipping-api';
import { ShippingRuleForm } from './ShippingRuleForm';

const NS = 'commerceSettingsShipping';
const STALE_MS = 30 * 1000;

/**
 * Settings → Shipping and COD: the delivery charge rule (`/shipping-rule`), cash on delivery
 * and the order-desk refund switch, and the delivery promise with the checkout hold
 * (`/checkout-settings`). Each card saves on its own and keeps the save's answer (reads may hit
 * the replica). Everything applies from the save to new carts and orders; placed orders keep
 * their charges and their COD confirm deadline.
 */
export function ShippingSettingsPage() {
    const { t } = useTranslation('commerce');
    const { t: tr } = useTranslation(NS);
    return (
        <CommercePage
            navId="commerce-settings"
            anyFeature={[COMMERCE_FEATURE.ORDERS]}
            title={t('settings.cards.shipping.title')}
            description={tr('description')}
            backTo={settingsBackLink(t)}
        >
            <ShippingSettingsContent />
        </CommercePage>
    );
}

/** The page body; mounted only once the gate lets the person in. */
export function ShippingSettingsContent() {
    const access = useCommerceAccess();
    const errorText = useOrderErrorText();
    // The server reads for M and Ac and writes for M (ADMIN passes both).
    const canRead = access.isManager || access.hasAnyRole([COMMERCE_ROLE.ACCOUNTANT]);
    const enabled = access.isResolved && canRead && !!getInstituteId();
    const rule = useQuery({
        queryKey: shippingRuleKeys.all(),
        queryFn: fetchShippingRule,
        enabled,
        staleTime: STALE_MS,
    });
    const settings = useQuery({
        queryKey: checkoutSettingsKeys.all(),
        queryFn: fetchCheckoutSettings,
        enabled,
        staleTime: STALE_MS,
    });
    // Tax mode and classes only feed the tax-class picker; when they cannot be read the server
    // still checks the rule.
    const taxSettings = useTaxSettings(enabled);
    const taxClasses = useTaxClasses(enabled);

    if (!enabled) return null;
    const loading = (query: { isLoading: boolean }) =>
        query.isLoading ? (
            <div className="flex flex-col gap-3" aria-busy="true">
                <Skeleton className="h-10 w-1/3" />
                <Skeleton className="h-40 w-full" />
            </div>
        ) : null;
    const failed = (query: { isError: boolean; error: unknown; refetch: () => unknown }) =>
        query.isError ? (
            <CommerceErrorState
                message={errorText(readOrderError(query.error))}
                onRetry={() => void query.refetch()}
            />
        ) : null;
    const editable = access.isManager;

    return (
        <div className="flex flex-col gap-4">
            {loading(rule) ?? failed(rule) ??
                (rule.data ? (
                    <ShippingRuleForm
                        rule={rule.data}
                        editable={editable}
                        taxMode={taxSettings.data?.tax_mode ?? null}
                        taxClasses={taxClasses.data ?? []}
                        onReload={async () => (await rule.refetch()).data}
                    />
                ) : null)}
            {loading(settings) ?? failed(settings) ??
                (settings.data ? (
                    <>
                        <CodSettingsSection
                            settings={settings.data}
                            editable={editable}
                            onReload={async () => (await settings.refetch()).data}
                        />
                        <CheckoutTimingCard
                            settings={settings.data}
                            editable={editable}
                            onReload={async () => (await settings.refetch()).data}
                        />
                    </>
                ) : null)}
        </div>
    );
}

/** Delivery promise (Hindi and English) and how long checkout holds the stock. */
function CheckoutTimingCard({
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
    const [form, setForm] = useState<CheckoutForm>(() => checkoutFormOf(settings));
    const [tried, setTried] = useState(false);
    const [error, setError] = useState<OrderError | null>(null);
    const [conflict, setConflict] = useState<string | null>(null);

    // Reset only when this card's own stored values change (see the COD card).
    const storedKey = JSON.stringify([settings.dispatch_promise, settings.hold_minutes]);
    const [seenKey, setSeenKey] = useState(storedKey);
    if (seenKey !== storedKey) {
        setSeenKey(storedKey);
        setForm(checkoutFormOf(settings));
    }

    const problems = checkoutProblems(form);
    const has = (code: string) => tried && (problems as string[]).includes(code);
    const changed = checkoutChanged(settings, form);

    const save = async () => {
        setTried(true);
        setError(null);
        setConflict(null);
        if (problems.length > 0 || !changed) return;
        try {
            const fresh = await updateCheckoutSettings(checkoutUpdateBody(form, settings.version));
            queryClient.setQueryData(checkoutSettingsKeys.all(), fresh);
            setTried(false);
            toast.success(tr('checkout.saved'));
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
        if (fresh) setForm(checkoutFormOf(fresh));
    };

    const promiseField = (lang: 'hi' | 'en') => {
        const key = lang === 'hi' ? 'dispatch_hi' : 'dispatch_en';
        const length = form[key].trim().length;
        const over = length > MAX_DISPATCH_PROMISE;
        const id = `checkout-dispatch-${lang}`;
        return (
            <Field
                key={lang}
                label={tr(`checkout.dispatch.${lang}`)}
                htmlFor={id}
                error={has(lang === 'hi' ? 'dispatchHi' : 'dispatchEn') ? tr('errors.textTooLong', { max: MAX_DISPATCH_PROMISE }) : null}
                hint={
                    <span className={cn(over && 'text-danger-600')}>
                        {tr('checkout.dispatch.counter', { count: length, max: MAX_DISPATCH_PROMISE })}
                    </span>
                }
            >
                <input
                    id={id}
                    disabled={!editable}
                    className={inputClass}
                    value={form[key]}
                    placeholder={tr(`checkout.dispatch.placeholder.${lang}`)}
                    onChange={(event) => setForm((current) => ({ ...current, [key]: event.target.value }))}
                />
            </Field>
        );
    };

    return (
        <SectionCard
            title={tr('checkout.title')}
            description={editable ? tr('checkout.description') : tr('readOnly')}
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
            <div className="grid gap-4 md:grid-cols-2">{(['hi', 'en'] as const).map(promiseField)}</div>
            <Field
                label={tr('checkout.hold.label')}
                htmlFor="checkout-hold-minutes"
                className="md:w-64"
                hint={tr('checkout.hold.hint', { min: MIN_HOLD_MINUTES, max: MAX_HOLD_MINUTES })}
                error={has('holdMinutes') ? tr('errors.whole', { min: MIN_HOLD_MINUTES, max: MAX_HOLD_MINUTES }) : null}
            >
                <input
                    id="checkout-hold-minutes"
                    inputMode="numeric"
                    disabled={!editable}
                    className={inputClass}
                    value={form.hold_minutes}
                    aria-invalid={has('holdMinutes') || undefined}
                    onChange={(event) =>
                        setForm((current) => ({
                            ...current,
                            hold_minutes: event.target.value.replace(/[^\d]/g, '').slice(0, 3),
                        }))
                    }
                />
            </Field>
            {editable && <p className="text-caption text-muted-foreground">{tr('checkout.appliesFromNow')}</p>}
        </SectionCard>
    );
}
