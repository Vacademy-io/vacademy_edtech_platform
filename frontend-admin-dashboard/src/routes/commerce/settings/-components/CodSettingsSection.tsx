import { useRef, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { DownloadSimple, UploadSimple, X } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { Switch } from '@/components/ui/switch';
import { Textarea } from '@/components/ui/textarea';
import { saveBlob } from '@/lib/save-blob';
import { SectionCard } from '@/routes/commerce/-components/CatalogueBits';
import { Field, OrderErrorAlert, OrderNotice, inputClass } from '@/routes/commerce/orders/-components/order-ui';
import { type OrderError, readOrderError } from '@/routes/commerce/orders/-shared/order-errors';
import { type CheckoutSettings, checkoutSettingsKeys, updateCheckoutSettings } from './checkout-settings-api';
import {
    COD_MAX_CEILING,
    type CodForm,
    MAX_BLOCKED_PINCODES,
    MAX_CONFIRM_HOURS,
    MAX_OPEN_ORDERS_PER_PHONE,
    MAX_REFUSALS,
    type PincodeParse,
    codChanged,
    codFormOf,
    codProblems,
    codUpdateBody,
    parsePincodes,
    pincodesCsv,
} from './cod-form';

const NS = 'commerceSettingsShipping';
const amountInput = (value: string) => value.replace(/[^\d.]/g, '').slice(0, 13);
const wholeInput = (value: string) => value.replace(/[^\d]/g, '').slice(0, 4);
/** Bad rows listed on screen; the rest are counted. */
const SHOWN_BAD_ROWS = 10;

/**
 * The cash-on-delivery card: on/off, the order limit (at most ₹5,000), the amount above which
 * staff confirm by phone, per-phone and refusal caps, the confirm window, blocked pincodes
 * (paste or CSV, parsed here, at most 500) and the RTO delivery-charge refund. Saves `cod`
 * and `orders` with the version it was read at.
 */
export function CodSettingsSection({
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
    const [form, setForm] = useState<CodForm>(() => codFormOf(settings));
    const [tried, setTried] = useState(false);
    const [error, setError] = useState<OrderError | null>(null);
    const [conflict, setConflict] = useState<string | null>(null);
    const [paste, setPaste] = useState('');
    const [parsed, setParsed] = useState<PincodeParse | null>(null);
    const fileRef = useRef<HTMLInputElement>(null);

    // Reset only when this card's stored values change: another card's save also replaces the
    // answer (new version), and must not throw away what is typed here.
    const storedKey = JSON.stringify({ cod: settings.cod, orders: settings.orders });
    const [seenKey, setSeenKey] = useState(storedKey);
    if (seenKey !== storedKey) {
        setSeenKey(storedKey);
        setForm(codFormOf(settings));
    }

    const problems = codProblems(form);
    const has = (code: string) => tried && (problems as string[]).includes(code);
    const changed = codChanged(settings, form);
    const platformOff = settings.cod.platform_enabled === false;

    const set = <K extends keyof CodForm>(key: K, value: CodForm[K]) =>
        setForm((current) => ({ ...current, [key]: value }));

    const addPincodes = (input: string) => {
        const result = parsePincodes(input, form.blocked_pincodes);
        setParsed(result);
        if (result.bad.length === 0 && !result.tooMany) {
            set('blocked_pincodes', result.pins);
            setPaste('');
        }
    };

    const readFile = async (file: File | undefined) => {
        if (!file) return;
        addPincodes(await file.text());
        if (fileRef.current) fileRef.current.value = '';
    };

    const download = async () => {
        const blob = new Blob([pincodesCsv(form.blocked_pincodes)], { type: 'text/csv;charset=utf-8' });
        await saveBlob(blob, 'cod-blocked-pincodes.csv');
    };

    const save = async () => {
        setTried(true);
        setError(null);
        setConflict(null);
        if (problems.length > 0 || !changed) return;
        try {
            const fresh = await updateCheckoutSettings(codUpdateBody(form, settings.version));
            queryClient.setQueryData(checkoutSettingsKeys.all(), fresh);
            setTried(false);
            toast.success(tr('cod.saved'));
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
        if (fresh) setForm(codFormOf(fresh));
    };

    const numberField = (
        key: 'max_order_value' | 'staff_confirm_threshold' | 'max_open_orders_per_phone' | 'max_refusals' | 'confirm_within_hours',
        label: string,
        hint: string,
        problem: string | null,
        money: boolean
    ) => {
        const id = `cod-${key.replace(/_/g, '-')}`;
        return (
            <Field label={label} htmlFor={id} hint={hint} error={problem}>
                <input
                    id={id}
                    inputMode={money ? 'decimal' : 'numeric'}
                    disabled={!editable}
                    className={inputClass}
                    value={form[key]}
                    aria-invalid={!!problem || undefined}
                    onChange={(event) => set(key, money ? amountInput(event.target.value) : wholeInput(event.target.value))}
                />
            </Field>
        );
    };

    return (
        <SectionCard
            title={tr('cod.title')}
            description={editable ? tr('cod.description') : tr('readOnly')}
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
            {platformOff && (
                <OrderNotice tone="warning">
                    <p data-testid="cod-platform-off">{tr('cod.platformOff')}</p>
                </OrderNotice>
            )}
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

            <div className="flex items-start justify-between gap-3 rounded-lg border border-border p-3">
                <div className="flex flex-col gap-0.5">
                    <label htmlFor="cod-enabled" className="text-body text-foreground">
                        {tr('cod.enabled.label')}
                    </label>
                    <span className="text-caption text-muted-foreground">{tr('cod.enabled.hint')}</span>
                </div>
                <Switch
                    id="cod-enabled"
                    checked={form.enabled}
                    disabled={!editable}
                    onCheckedChange={(checked) => set('enabled', checked)}
                />
            </div>

            <div className="grid gap-4 md:grid-cols-2 lg:grid-cols-3">
                {numberField(
                    'max_order_value',
                    tr('cod.maxOrderValue.label'),
                    tr('cod.maxOrderValue.hint', { max: COD_MAX_CEILING }),
                    has('maxOrderValue')
                        ? tr('errors.amountAboveZero')
                        : has('maxOrderValueCeiling')
                          ? tr('errors.maxOrderValueCeiling', { max: COD_MAX_CEILING })
                          : null,
                    true
                )}
                {numberField(
                    'staff_confirm_threshold',
                    tr('cod.staffConfirm.label'),
                    tr('cod.staffConfirm.hint'),
                    has('staffConfirm')
                        ? tr('errors.amountAboveZero')
                        : has('staffConfirmAboveMax')
                          ? tr('errors.staffConfirmAboveMax')
                          : null,
                    true
                )}
                {numberField(
                    'confirm_within_hours',
                    tr('cod.confirmHours.label'),
                    tr('cod.confirmHours.hint', { max: MAX_CONFIRM_HOURS }),
                    has('confirmHours') ? tr('errors.whole', { min: 1, max: MAX_CONFIRM_HOURS }) : null,
                    false
                )}
                {numberField(
                    'max_open_orders_per_phone',
                    tr('cod.perPhone.label'),
                    tr('cod.perPhone.hint'),
                    has('perPhone') ? tr('errors.whole', { min: 1, max: MAX_OPEN_ORDERS_PER_PHONE }) : null,
                    false
                )}
                {numberField(
                    'max_refusals',
                    tr('cod.refusals.label'),
                    tr('cod.refusals.hint'),
                    has('refusals') ? tr('errors.whole', { min: 0, max: MAX_REFUSALS }) : null,
                    false
                )}
            </div>

            <div className="flex flex-col gap-2">
                <div className="flex flex-wrap items-center justify-between gap-2">
                    <span className="text-caption text-muted-foreground" data-testid="cod-pincode-count">
                        {tr('cod.pincodes.count', { count: form.blocked_pincodes.length, max: MAX_BLOCKED_PINCODES })}
                    </span>
                    <div className="flex flex-wrap gap-2">
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="small"
                            disable={form.blocked_pincodes.length === 0}
                            onAsyncClick={download}
                        >
                            <DownloadSimple size={14} />
                            {tr('cod.pincodes.download')}
                        </MyButton>
                        {editable && (
                            <>
                                <MyButton
                                    type="button"
                                    buttonType="secondary"
                                    scale="small"
                                    onClick={() => fileRef.current?.click()}
                                >
                                    <UploadSimple size={14} />
                                    {tr('cod.pincodes.upload')}
                                </MyButton>
                                <MyButton
                                    type="button"
                                    buttonType="text"
                                    scale="small"
                                    disable={form.blocked_pincodes.length === 0}
                                    onClick={() => {
                                        set('blocked_pincodes', []);
                                        setParsed(null);
                                    }}
                                >
                                    {tr('cod.pincodes.clear')}
                                </MyButton>
                            </>
                        )}
                    </div>
                </div>
                <input
                    ref={fileRef}
                    type="file"
                    accept=".csv,.txt,text/csv,text/plain"
                    className="hidden"
                    data-testid="cod-pincode-file"
                    onChange={(event) => void readFile(event.target.files?.[0])}
                />
                {form.blocked_pincodes.length > 0 && (
                    <ul className="flex max-h-40 flex-wrap gap-1.5 overflow-y-auto rounded-md border border-border p-2">
                        {form.blocked_pincodes.map((pin) => (
                            <li
                                key={pin}
                                className="flex items-center gap-1 rounded-full bg-neutral-100 px-2 py-0.5 text-caption font-medium text-neutral-700"
                            >
                                {pin}
                                {editable && (
                                    <button
                                        type="button"
                                        aria-label={tr('cod.pincodes.remove', { pin })}
                                        className="text-muted-foreground hover:text-danger-600"
                                        onClick={() =>
                                            set(
                                                'blocked_pincodes',
                                                form.blocked_pincodes.filter((item) => item !== pin)
                                            )
                                        }
                                    >
                                        <X size={12} />
                                    </button>
                                )}
                            </li>
                        ))}
                    </ul>
                )}
                {editable && (
                    <div className="flex flex-col gap-2 sm:flex-row sm:items-end">
                        <Field
                            label={tr('cod.pincodes.pasteLabel')}
                            htmlFor="cod-pincode-paste"
                            hint={tr('cod.pincodes.pasteHint')}
                            className="flex-1"
                        >
                            <Textarea
                                id="cod-pincode-paste"
                                value={paste}
                                onChange={(event) => setPaste(event.target.value)}
                                className="min-h-20 text-body"
                            />
                        </Field>
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="medium"
                            disable={paste.trim() === ''}
                            onClick={() => addPincodes(paste)}
                        >
                            {tr('cod.pincodes.add')}
                        </MyButton>
                    </div>
                )}
                {parsed && (parsed.bad.length > 0 || parsed.tooMany) && (
                    <OrderNotice tone="danger">
                        {parsed.tooMany && <p>{tr('errors.pincodesTooMany', { max: MAX_BLOCKED_PINCODES })}</p>}
                        {parsed.bad.length > 0 && (
                            <>
                                <p>{tr('errors.pincodesBad', { count: parsed.bad.length })}</p>
                                <ul className="list-disc ps-5 text-caption">
                                    {parsed.bad.slice(0, SHOWN_BAD_ROWS).map((row) => (
                                        <li key={`${row.line}-${row.value}`}>
                                            {tr('errors.pincodeRow', { line: row.line, value: row.value })}
                                        </li>
                                    ))}
                                </ul>
                                {parsed.bad.length > SHOWN_BAD_ROWS && (
                                    <p className="text-caption">
                                        {tr('errors.pincodesMore', { count: parsed.bad.length - SHOWN_BAD_ROWS })}
                                    </p>
                                )}
                            </>
                        )}
                        <p className="text-caption">{tr('cod.pincodes.nothingAdded')}</p>
                    </OrderNotice>
                )}
                {parsed && parsed.bad.length === 0 && !parsed.tooMany && parsed.duplicates > 0 && (
                    <p className="text-caption text-muted-foreground">
                        {tr('cod.pincodes.merged', { count: parsed.duplicates })}
                    </p>
                )}
                {has('pincodes') && (
                    <p role="alert" className="text-caption text-danger-600">
                        {tr('errors.pincodesTooMany', { max: MAX_BLOCKED_PINCODES })}
                    </p>
                )}
            </div>

            <div className="flex items-start justify-between gap-3 rounded-lg border border-border p-3">
                <div className="flex flex-col gap-0.5">
                    <label htmlFor="cod-refund-rto" className="text-body text-foreground">
                        {tr('orders.refundOnRto.label')}
                    </label>
                    <span className="text-caption text-muted-foreground">{tr('orders.refundOnRto.hint')}</span>
                </div>
                <Switch
                    id="cod-refund-rto"
                    checked={form.refund_shipping_on_rto}
                    disabled={!editable}
                    onCheckedChange={(checked) => set('refund_shipping_on_rto', checked)}
                />
            </div>
            {editable && <p className="text-caption text-muted-foreground">{tr('cod.appliesFromNow')}</p>}
        </SectionCard>
    );
}
