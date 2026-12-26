import { useEffect, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { StatusChip, type StatusType } from '@/components/design-system/status-chips';
import { Skeleton } from '@/components/ui/skeleton';
import { Switch } from '@/components/ui/switch';
import { getInstituteId } from '@/constants/helper';
import { COMMERCE_FEATURE, COMMERCE_ROLE } from '@/lib/commerce/commerce-access';
import { useCommerceAccess } from '@/lib/commerce/use-commerce-access';
import { SectionCard } from '@/routes/commerce/-components/CatalogueBits';
import { CommercePage } from '@/routes/commerce/-components/CommercePage';
import { CommerceErrorState } from '@/routes/commerce/-components/CommerceStates';
import { OrderErrorAlert, OrderNotice, useOrderErrorText } from '@/routes/commerce/orders/-components/order-ui';
import { type OrderError, readOrderError } from '@/routes/commerce/orders/-shared/order-errors';
import { rupees } from '@/routes/commerce/pos/-components/pos-ui';
import { fetchPosSettings } from '@/routes/commerce/pos/-shared/pos-api';
import { posKeys } from '@/routes/commerce/pos/-shared/pos-hooks';
import { type PosSettings, type PosTenderMode, TENDER_MODES_POS } from '@/routes/commerce/pos/-shared/pos-types';
import {
    type GatewayStatus,
    type PaymentSetup,
    fetchPaymentSetup,
    paymentSetupKeys,
    saveCounterTenders,
    tendersChanged,
    tendersToSave,
} from './payments-api';
import { settingsBackLink } from './settings-shared';

const NS = 'commerceSettingsPayments';

const STATUS_TONE: Record<GatewayStatus, StatusType> = {
    ACTIVE: 'SUCCESS',
    INACTIVE: 'WARNING',
    NOT_SET: 'DANGER',
};

/**
 * Settings → Payments: whether online payment is set up (a status read: keys are entered by the
 * institute admin in Settings → Payment gateways and never shown here), the cash-on-delivery
 * summary, and which payment modes the shop's counters take (the institute admin switches them;
 * cash always stays on).
 */
export function PaymentsSettingsPage() {
    const { t } = useTranslation('commerce');
    const { t: tp } = useTranslation(NS);
    return (
        <CommercePage
            navId="commerce-settings"
            anyFeature={[COMMERCE_FEATURE.ORDERS, COMMERCE_FEATURE.POS]}
            title={t('settings.cards.payments.title')}
            description={tp('description')}
            backTo={settingsBackLink(t)}
        >
            <PaymentsSettingsContent />
        </CommercePage>
    );
}

/** The page body; mounted only once the gate lets the person in. */
export function PaymentsSettingsContent() {
    const access = useCommerceAccess();
    const errorText = useOrderErrorText();
    const ordersOn = access.isFeatureOn(COMMERCE_FEATURE.ORDERS);
    const posOn = access.isFeatureOn(COMMERCE_FEATURE.POS);
    // The server reads for M/Ac with orders, or M with the counter.
    const canRead =
        (ordersOn && (access.isManager || access.hasAnyRole([COMMERCE_ROLE.ACCOUNTANT]))) ||
        (posOn && access.isManager);
    const enabled = access.isResolved && canRead && !!getInstituteId();
    const query = useQuery({
        queryKey: paymentSetupKeys.all(),
        queryFn: fetchPaymentSetup,
        enabled,
        staleTime: 30 * 1000,
    });

    if (!enabled) return null;
    if (query.isLoading) {
        return (
            <div className="flex flex-col gap-4" aria-busy="true">
                <Skeleton className="h-32 w-full" />
                <Skeleton className="h-48 w-full" />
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
    const setup = query.data;
    return (
        <div className="flex flex-col gap-4">
            {ordersOn && <OnlinePaymentsCard setup={setup} isAdmin={access.isAdmin} />}
            {ordersOn && <CodSummaryCard setup={setup} />}
            {posOn && <CounterTendersCard setup={setup} editable={access.isAdmin} />}
            {setup.accounts_on && <AccountsNote />}
        </div>
    );
}

function OnlinePaymentsCard({ setup, isAdmin }: { setup: PaymentSetup; isAdmin: boolean }) {
    const { t: tp } = useTranslation(NS);
    const { status, key_hint: hint, mode } = setup.online;
    return (
        <SectionCard title={tp('online.title')} description={tp('online.description')}>
            <div className="flex flex-wrap items-center gap-2" data-testid="payments-online-status">
                <StatusChip text={tp(`online.status.${status}`)} textSize="text-caption" status={STATUS_TONE[status]} />
                {status === 'ACTIVE' && mode !== 'UNKNOWN' && (
                    <StatusChip
                        text={tp(`online.mode.${mode}`)}
                        textSize="text-caption"
                        status={mode === 'LIVE' ? 'SUCCESS' : 'WARNING'}
                        showIcon={false}
                    />
                )}
                {status === 'ACTIVE' && hint && (
                    <span className="text-caption text-muted-foreground" data-testid="payments-key-hint">
                        {tp('online.keyHint', { hint })}
                    </span>
                )}
            </div>
            {status !== 'ACTIVE' && (
                <OrderNotice tone="danger">
                    <p>{tp('online.prepaidWillFail')}</p>
                </OrderNotice>
            )}
            {status === 'ACTIVE' && mode === 'TEST' && (
                <OrderNotice tone="warning">
                    <p>{tp('online.testMode')}</p>
                </OrderNotice>
            )}
            <p className="text-caption text-muted-foreground">{tp('online.keysElsewhere')}</p>
            {isAdmin ? (
                <Link
                    to="/settings"
                    search={{ selectedTab: 'paymentGateways' }}
                    className="w-fit text-body font-medium text-primary-500 hover:underline"
                >
                    {tp('online.openGateways')}
                </Link>
            ) : (
                <p className="text-caption text-muted-foreground">{tp('online.askAdmin')}</p>
            )}
            <p className="text-caption text-muted-foreground">{tp('online.withinAMinute')}</p>
        </SectionCard>
    );
}

function CodSummaryCard({ setup }: { setup: PaymentSetup }) {
    const { t: tp } = useTranslation(NS);
    const { cod } = setup;
    return (
        <SectionCard title={tp('cod.title')} description={tp('cod.description')}>
            <div className="flex flex-wrap items-center gap-2">
                <StatusChip
                    text={cod.enabled ? tp('cod.on') : tp('cod.off')}
                    textSize="text-caption"
                    status={cod.enabled ? 'SUCCESS' : 'INFO'}
                />
            </div>
            {cod.enabled && (
                <dl className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                    <div className="flex flex-col gap-0.5">
                        <dt className="text-caption text-muted-foreground">{tp('cod.maxOrderValue')}</dt>
                        <dd className="text-body text-foreground">
                            {cod.max_order_value === null ? '—' : rupees(cod.max_order_value)}
                        </dd>
                    </div>
                    <div className="flex flex-col gap-0.5">
                        <dt className="text-caption text-muted-foreground">{tp('cod.staffConfirm')}</dt>
                        <dd className="text-body text-foreground">
                            {cod.staff_confirm_threshold === null ? '—' : rupees(cod.staff_confirm_threshold)}
                        </dd>
                    </div>
                </dl>
            )}
            {cod.enabled && !cod.platform_enabled && (
                <OrderNotice tone="warning">
                    <p>{tp('cod.platformOff')}</p>
                </OrderNotice>
            )}
            <Link
                to={'/commerce/settings/shipping' as never}
                className="w-fit text-body font-medium text-primary-500 hover:underline"
            >
                {tp('cod.openShipping')}
            </Link>
        </SectionCard>
    );
}

function CounterTendersCard({ setup, editable }: { setup: PaymentSetup; editable: boolean }) {
    const { t } = useTranslation('commerce');
    const { t: tp } = useTranslation(NS);
    const queryClient = useQueryClient();
    // The save needs the counter settings' version; only the admin, who can save, reads it.
    const posQuery = useQuery({
        queryKey: posKeys.settings(),
        queryFn: fetchPosSettings,
        enabled: editable && !!getInstituteId(),
        staleTime: 30 * 1000,
    });
    const stored: PosTenderMode[] = editable && posQuery.data ? posQuery.data.tenders : setup.pos.tenders_on;
    const [on, setOn] = useState<Set<PosTenderMode>>(() => new Set(stored));
    const [error, setError] = useState<OrderError | null>(null);
    const [conflict, setConflict] = useState<string | null>(null);
    const storedKey = stored.join(',');

    useEffect(() => setOn(new Set(stored)), [storedKey]); // eslint-disable-line react-hooks/exhaustive-deps

    const changed = tendersChanged(stored, on);

    const keep = (fresh: PosSettings) => {
        // The answer is the stored value: no refetch (it may read the replica).
        queryClient.setQueryData(posKeys.settings(), fresh);
        queryClient.setQueryData<PaymentSetup>(paymentSetupKeys.all(), (old) =>
            old
                ? { ...old, pos: { ...old.pos, tenders_on: fresh.tenders, tenders_configured: fresh.tenders_configured } }
                : old
        );
    };

    const save = async () => {
        setError(null);
        setConflict(null);
        if (!changed) return;
        try {
            keep(await saveCounterTenders(tendersToSave(on), posQuery.data?.version ?? null));
            toast.success(tp('tenders.saved'));
        } catch (failure) {
            const read = readOrderError(failure);
            if (read.status === 409) setConflict(read.message || tp('tenders.conflict'));
            else setError(read);
        }
    };

    const reload = async () => {
        const fresh = (await posQuery.refetch()).data;
        setConflict(null);
        if (fresh) setOn(new Set(fresh.tenders));
    };

    return (
        <SectionCard
            title={tp('tenders.title')}
            description={editable ? tp('tenders.description') : tp('tenders.readOnly')}
            actions={
                editable ? (
                    <MyButton
                        type="button"
                        buttonType="primary"
                        scale="medium"
                        disable={!changed || !posQuery.data}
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
                            {tp('tenders.reload')}
                        </MyButton>
                    }
                >
                    <p>{conflict}</p>
                </OrderNotice>
            )}
            <OrderErrorAlert error={error} />
            {editable && posQuery.isError && <OrderErrorAlert error={readOrderError(posQuery.error)} />}
            <ul className="flex flex-col divide-y divide-border rounded-lg border border-border">
                {TENDER_MODES_POS.map((mode) => {
                    const id = `payments-tender-${mode}`;
                    const cash = mode === 'CASH';
                    return (
                        <li key={mode} className="flex items-center justify-between gap-3 p-3">
                            <div className="flex flex-col gap-0.5">
                                <label htmlFor={id} className="text-body text-foreground">
                                    {t(`orders.tender.${mode}`)}
                                </label>
                                {cash && (
                                    <span className="text-caption text-muted-foreground">
                                        {tp('tenders.cashAlwaysOn')}
                                    </span>
                                )}
                                {(mode === 'UPI' || mode === 'CARD') && (
                                    <span className="text-caption text-muted-foreground">
                                        {tp('tenders.needsReference')}
                                    </span>
                                )}
                            </div>
                            <Switch
                                id={id}
                                checked={cash || on.has(mode)}
                                disabled={!editable || cash}
                                onCheckedChange={(checked) =>
                                    setOn((current) => {
                                        const next = new Set(current);
                                        if (checked) next.add(mode);
                                        else next.delete(mode);
                                        return next;
                                    })
                                }
                            />
                        </li>
                    );
                })}
            </ul>
            <ul className="flex list-disc flex-col gap-1 ps-5 text-caption text-muted-foreground">
                <li>{tp('tenders.notes.refundsUnchanged')}</li>
                <li>{tp('tenders.notes.staffOrders')}</li>
                <li>{tp('tenders.notes.tills')}</li>
            </ul>
            {editable && <p className="text-caption text-muted-foreground">{tp('appliesFromNow')}</p>}
        </SectionCard>
    );
}

function AccountsNote() {
    const { t: tp } = useTranslation(NS);
    return (
        <SectionCard title={tp('accounts.title')} description={tp('accounts.description')}>
            <p className="text-caption text-muted-foreground">{tp('accounts.note')}</p>
        </SectionCard>
    );
}
