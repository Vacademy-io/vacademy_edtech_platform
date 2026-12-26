import { type ReactNode, useEffect, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import { Skeleton } from '@/components/ui/skeleton';
import { Switch } from '@/components/ui/switch';
import { Textarea } from '@/components/ui/textarea';
import { getInstituteId } from '@/constants/helper';
import { COMMERCE_FEATURE } from '@/lib/commerce/commerce-access';
import { useCommerceAccess } from '@/lib/commerce/use-commerce-access';
import { cn } from '@/lib/utils';
import { SectionCard } from '@/routes/commerce/-components/CatalogueBits';
import { CommercePage } from '@/routes/commerce/-components/CommercePage';
import { CommerceErrorState } from '@/routes/commerce/-components/CommerceStates';
import { Field, OrderErrorAlert, OrderNotice, useOrderErrorText } from '@/routes/commerce/orders/-components/order-ui';
import { type OrderError, readOrderError } from '@/routes/commerce/orders/-shared/order-errors';
import { LabelFace, LabelPrintView } from '@/routes/commerce/inventory/-components/LabelPrintView';
import {
    LABEL_LANGUAGES,
    LABEL_TEMPLATES,
    type LabelLanguage,
    type LabelTemplate,
    type PrintLabel,
} from '@/routes/commerce/inventory/-shared/inventory-types';
import { printLabels } from '@/routes/commerce/inventory/-shared/label-print';
import { PosReceipt80, usePrintOnDemand } from '@/routes/commerce/pos/-components/PosReceipt80';
import type { Receipt } from '@/routes/commerce/pos/-shared/pos-types';
import {
    FOOTER_LOCALES,
    type FooterLocale,
    type LabelPrintSettings,
    MAX_FOOTER_LENGTH,
    type PrintSettings,
    type PrintSettingsForm,
    footerProblems,
    formOfPrintSettings,
    fetchPrintSettings,
    printSettingsChanged,
    printSettingsKeys,
    printUpdateBody,
    updatePrintSettings,
} from './print-settings-api';
import { settingsBackLink } from './settings-shared';
import './labels-preview.css';

const NS = 'commerceSettingsLabels';

type LabelSwitch = 'show_qr' | 'show_sku' | 'show_variant' | 'show_price';
const LABEL_SWITCHES: LabelSwitch[] = ['show_qr', 'show_sku', 'show_variant', 'show_price'];

/** Fixed test data for the preview and the test prints: nothing is queued or numbered. */
export const SAMPLE_LABEL: PrintLabel = {
    request_id: null,
    code: 'PTEST00001',
    qr_value: 'PTEST00001',
    product_name: { en: 'Sample kurta', hi: 'नमूना कुर्ता' },
    variant_name: { en: 'M / Blue', hi: 'M / नीला' },
    price: 1299,
    has_mrp: true,
    currency: 'INR',
    unit: 'PCS',
    sku: 'TST-0001',
    copies: 1,
};

export const SAMPLE_RECEIPT: Receipt = {
    shop: {
        trade_name: 'Sample Shop',
        legal_name: null,
        gstin: '08ABCDE1234F1Z5',
        address_lines: ['1 Test Road', 'Test City 302001'],
        phone: null,
    },
    location: { name: 'Test Store', state_code: '08' },
    register: { code: 'TS1', name: 'Counter 1' },
    document: {
        type: 'TAX_INVOICE',
        number: 'TS2627-00001',
        date: '2026-11-22',
        issued_at: '2026-11-22T06:30:00Z',
        cancelled: false,
        cancel_reason: null,
        paper: false,
    },
    order_number: null,
    customer: { name: null, phone_last4: null, buyer_gstin: null, buyer_legal_name: null },
    lines: [
        {
            name: 'Sample kurta',
            variant_label: 'M / Blue',
            quantity: 1,
            qty_scale: 1,
            unit: 'PCS',
            unit_price: 1299,
            discount: 0,
            net: 1299,
            hsn_code: '6211',
            tax_rate: 5,
        },
    ],
    tax_rows: [{ rate: 5, taxable: 1237.14, cgst: 30.93, sgst: 30.93, igst: 0, cess: 0 }],
    totals: { subtotal: 1299, discount: 0, tax: 61.86, round_off: 0, total: 1299 },
    amount_in_words: null,
    tenders: [{ mode: 'CASH', amount: 1299, reference: null, status: 'RECEIVED' }],
    cash_tendered: 1300,
    change: 1,
    qr_text: null,
};

/**
 * Settings → Labels and receipts: the shop's default label size and language,
 * the label lines it may switch off, and the counter bill's footer line and
 * logo. Stored in COMMERCE_SETTING `printing` through `PUT /print-settings`.
 * The defaults are what printed before; a shop that never saves prints as
 * before. Preview and test prints use fixed test data.
 */
export function LabelsSettingsPage() {
    const { t } = useTranslation('commerce');
    const { t: tl } = useTranslation(NS);
    return (
        <CommercePage
            navId="commerce-settings"
            anyFeature={[COMMERCE_FEATURE.STOCK, COMMERCE_FEATURE.POS]}
            title={t('settings.cards.labels.title')}
            description={tl('description')}
            backTo={settingsBackLink(t)}
        >
            <LabelsSettingsContent />
        </CommercePage>
    );
}

/** The page body; mounted only once the gate lets the person in. */
export function LabelsSettingsContent() {
    const access = useCommerceAccess();
    const errorText = useOrderErrorText();
    const enabled = access.isResolved && !!getInstituteId();
    const query = useQuery({
        queryKey: printSettingsKeys.all(),
        queryFn: fetchPrintSettings,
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
            <CommerceErrorState message={errorText(readOrderError(query.error))} onRetry={() => void query.refetch()} />
        );
    }
    return (
        <PrintSettingsForms
            settings={query.data}
            editable={access.isManager}
            onReload={async () => (await query.refetch()).data}
        />
    );
}

function PrintSettingsForms({
    settings,
    editable,
    onReload,
}: {
    settings: PrintSettings;
    editable: boolean;
    onReload: () => Promise<PrintSettings | undefined>;
}) {
    const { t } = useTranslation('commerce');
    const { t: tl } = useTranslation(NS);
    const queryClient = useQueryClient();
    const [form, setForm] = useState<PrintSettingsForm>(() => formOfPrintSettings(settings));
    const [tried, setTried] = useState(false);
    const [error, setError] = useState<OrderError | null>(null);
    const [conflict, setConflict] = useState<string | null>(null);
    const [testLabel, setTestLabel] = useState(false);
    const receiptPrinter = usePrintOnDemand();

    useEffect(() => setForm(formOfPrintSettings(settings)), [settings]);

    const problems = footerProblems(form);
    const changed = printSettingsChanged(settings, form);
    const setLabels = (patch: Partial<LabelPrintSettings>) =>
        setForm((current) => ({ ...current, labels: { ...current.labels, ...patch } }));

    const save = async () => {
        setTried(true);
        setError(null);
        setConflict(null);
        if (problems.length > 0 || !changed) return;
        try {
            const fresh = await updatePrintSettings(printUpdateBody(form, settings.version));
            // The answer is the stored value: no refetch (it may read the replica).
            queryClient.setQueryData(printSettingsKeys.all(), fresh);
            setTried(false);
            toast.success(tl('saved'));
        } catch (failure) {
            const read = readOrderError(failure);
            if (read.status === 409) setConflict(read.message || tl('conflict'));
            else setError(read);
        }
    };

    const reload = async () => {
        const fresh = await onReload();
        setConflict(null);
        setTried(false);
        if (fresh) setForm(formOfPrintSettings(fresh));
    };

    const printTestLabel = async () => {
        setTestLabel(true);
        // One paint so the test label is in the page before the print dialog opens.
        await new Promise((resolve) => setTimeout(resolve, 50));
        await printLabels(form.labels.default_template);
        setTestLabel(false);
    };

    const switchRow = (key: LabelSwitch) => (
        <SwitchRow
            key={key}
            id={`labels-${key}`}
            label={tl(`labels.switches.${key}.label`)}
            hint={tl(`labels.switches.${key}.hint`)}
            checked={form.labels[key]}
            disabled={!editable}
            onChange={(value) => setLabels({ [key]: value })}
        />
    );

    const footerField = (lang: FooterLocale) => {
        const length = form.receipt.footer[lang].trim().length;
        const over = length > MAX_FOOTER_LENGTH;
        const id = `receipt-footer-${lang}`;
        return (
            <Field
                key={lang}
                label={tl(`receipt.footer.${lang}`)}
                htmlFor={id}
                error={tried && over ? tl('errors.footerTooLong', { max: MAX_FOOTER_LENGTH }) : null}
                hint={
                    <span className={cn(over && 'text-danger-600')}>
                        {tl('receipt.footer.counter', { count: length, max: MAX_FOOTER_LENGTH })}
                    </span>
                }
            >
                <Textarea
                    id={id}
                    value={form.receipt.footer[lang]}
                    disabled={!editable}
                    aria-invalid={(tried && over) || undefined}
                    onChange={(event) =>
                        setForm((current) => ({
                            ...current,
                            receipt: { ...current.receipt, footer: { ...current.receipt.footer, [lang]: event.target.value } },
                        }))
                    }
                    className="min-h-20 text-body"
                />
            </Field>
        );
    };

    return (
        <div className="flex flex-col gap-4">
            {conflict && (
                <OrderNotice
                    tone="warning"
                    action={
                        <MyButton type="button" buttonType="secondary" scale="small" onAsyncClick={reload}>
                            {tl('reload')}
                        </MyButton>
                    }
                >
                    <p>{conflict}</p>
                </OrderNotice>
            )}
            <OrderErrorAlert error={error} />

            <SectionCard
                title={tl('labels.title')}
                description={editable ? tl('labels.description') : tl('readOnly')}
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
                <div className="grid gap-4 md:grid-cols-2">
                    <OptionGroup<LabelTemplate>
                        name="labels-template"
                        legend={tl('labels.defaultTemplate')}
                        value={form.labels.default_template}
                        disabled={!editable}
                        options={LABEL_TEMPLATES.map((value) => ({ value, label: t(`inventory.labels.template${value}`) }))}
                        onChange={(value) => setLabels({ default_template: value })}
                    />
                    <OptionGroup<LabelLanguage>
                        name="labels-language"
                        legend={tl('labels.defaultLanguage')}
                        value={form.labels.default_language}
                        disabled={!editable}
                        options={LABEL_LANGUAGES.map((value) => ({ value, label: t(`inventory.labels.languages.${value}`) }))}
                        onChange={(value) => setLabels({ default_language: value })}
                    />
                </div>
                <p className="text-caption text-muted-foreground">{tl('labels.deviceNote')}</p>

                <div className="flex flex-col gap-2">{LABEL_SWITCHES.map(switchRow)}</div>
                <AlwaysPrinted title={tl('labels.alwaysTitle')} items={[tl('labels.always.name'), tl('labels.always.code'), tl('labels.always.mrp')]} />

                <div className="flex flex-col gap-2">
                    <p className="text-caption text-muted-foreground">{tl('labels.preview')}</p>
                    <div className="lbl-preview flex flex-wrap items-start gap-4 rounded-lg border border-border p-3" data-testid="labels-preview">
                        <LabelFace label={SAMPLE_LABEL} language={form.labels.default_language} cell={false} show={form.labels} />
                        <LabelFace label={SAMPLE_LABEL} language={form.labels.default_language} cell show={form.labels} />
                    </div>
                    <div>
                        <MyButton type="button" buttonType="secondary" scale="small" onAsyncClick={printTestLabel}>
                            {tl('labels.testPrint')}
                        </MyButton>
                    </div>
                </div>
            </SectionCard>

            <SectionCard title={tl('receipt.title')} description={tl('receipt.description')}>
                <Field label={tl('receipt.width')}>
                    <p className="text-body text-foreground">{tl('receipt.width80')}</p>
                </Field>
                <div className="grid gap-4 md:grid-cols-2">{FOOTER_LOCALES.map(footerField)}</div>
                <SwitchRow
                    id="receipt-show-logo"
                    label={tl('receipt.logo.label')}
                    hint={tl('receipt.logo.hint')}
                    checked={form.receipt.show_logo}
                    disabled={!editable}
                    onChange={(value) => setForm((current) => ({ ...current, receipt: { ...current.receipt, show_logo: value } }))}
                />
                <AlwaysPrinted title={tl('receipt.alwaysTitle')} items={[tl('receipt.always')]} />
                <div className="flex flex-col gap-2">
                    <p className="text-caption text-muted-foreground">{tl('receipt.preview')}</p>
                    <div data-testid="receipt-preview-box">
                        <PosReceipt80 receipt={SAMPLE_RECEIPT} settings={form.receipt} />
                    </div>
                    <div>
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="small"
                            onClick={() => receiptPrinter.print(<PosReceipt80 receipt={SAMPLE_RECEIPT} settings={form.receipt} printable />)}
                        >
                            {tl('receipt.testPrint')}
                        </MyButton>
                    </div>
                </div>
                {editable && <p className="text-caption text-muted-foreground">{tl('appliesFromNow')}</p>}
            </SectionCard>

            {testLabel && (
                <LabelPrintView
                    labels={[SAMPLE_LABEL]}
                    template={form.labels.default_template}
                    language={form.labels.default_language}
                    startPosition={1}
                    show={form.labels}
                />
            )}
            {receiptPrinter.portal}
        </div>
    );
}

function SwitchRow({
    id,
    label,
    hint,
    checked,
    disabled,
    onChange,
}: {
    id: string;
    label: string;
    hint: string;
    checked: boolean;
    disabled: boolean;
    onChange: (value: boolean) => void;
}) {
    return (
        <div className="flex items-start justify-between gap-3 rounded-lg border border-border p-3">
            <div className="flex flex-col gap-0.5">
                <label htmlFor={id} className="text-body text-foreground">
                    {label}
                </label>
                <p className="text-caption text-muted-foreground">{hint}</p>
            </div>
            <Switch id={id} checked={checked} disabled={disabled} onCheckedChange={onChange} />
        </div>
    );
}

function OptionGroup<V extends string>({
    name,
    legend,
    value,
    options,
    disabled,
    onChange,
}: {
    name: string;
    legend: string;
    value: V;
    options: { value: V; label: string }[];
    disabled: boolean;
    onChange: (value: V) => void;
}) {
    return (
        <fieldset className="flex min-w-0 flex-col gap-1.5">
            <legend className="mb-1.5 text-caption text-muted-foreground">{legend}</legend>
            <RadioGroup value={value} disabled={disabled} onValueChange={(next) => onChange(next as V)} className="flex flex-col gap-2">
                {options.map((option) => (
                    <label
                        key={option.value}
                        htmlFor={`${name}-${option.value}`}
                        className="flex cursor-pointer items-start gap-2 rounded-lg border border-border p-3"
                    >
                        <RadioGroupItem id={`${name}-${option.value}`} value={option.value} className="mt-0.5" />
                        <span className="text-body text-foreground">{option.label}</span>
                    </label>
                ))}
            </RadioGroup>
        </fieldset>
    );
}

function AlwaysPrinted({ title, items }: { title: string; items: ReactNode[] }) {
    return (
        <div className="flex flex-col gap-1 rounded-lg bg-neutral-50 p-3">
            <p className="text-caption font-medium text-foreground">{title}</p>
            <ul className="flex list-disc flex-col gap-1 ps-5 text-caption text-muted-foreground">
                {items.map((item, index) => (
                    <li key={index}>{item}</li>
                ))}
            </ul>
        </div>
    );
}
