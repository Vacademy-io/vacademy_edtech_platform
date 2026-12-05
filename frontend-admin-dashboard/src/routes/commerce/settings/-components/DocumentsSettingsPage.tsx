import { useEffect, useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from '@tanstack/react-router';
import { CheckCircle, Plus, WarningCircle } from '@phosphor-icons/react';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { StatusChip } from '@/components/design-system/status-chips';
import { COMMERCE_FEATURE } from '@/lib/commerce/commerce-access';
import { useCommerceAccess } from '@/lib/commerce/use-commerce-access';
import { PlainSelect, SectionCard } from '@/routes/commerce/-components/CatalogueBits';
import { CommercePage } from '@/routes/commerce/-components/CommercePage';
import { CommerceErrorState, CommerceLoadingRows } from '@/routes/commerce/-components/CommerceStates';
import { useLocations } from '@/routes/commerce/-shared/commerce-hooks';
import { readCommerceError } from '@/routes/commerce/-shared/commerce-errors';
import { OrderNotice } from '@/routes/commerce/orders/-components/order-ui';
import { useRegisters } from '@/routes/commerce/pos/-shared/pos-hooks';
import {
    type InvoiceAt,
    type ReadinessCase,
    type SeriesRow,
    useInvoiceTiming,
    useSaveInvoiceTiming,
    useSeriesReadiness,
    useSeriesRows,
    useSetSeriesStatus,
} from './documents-api';
import { emptySeriesForm, formForCase, saleDocumentType, type SeriesForm } from './series-form';
import { DOCUMENTS_NS, DocumentsError, type PlaceOption, SeriesDialog } from './SeriesDialog';
import { CaBanner, settingsBackLink } from './settings-shared';

const SALE_TYPES = new Set(['TAX_INVOICE', 'BILL_OF_SUPPLY', 'INVOICE', 'CREDIT_NOTE']);

/**
 * Settings → Documents and numbering. Readiness first ("what is missing before
 * you can bill"), then the invoice and credit-note series with Close / Reopen,
 * "Add series", the invoice timing, and the bill books and challan series that
 * other pages own (read-only here, with links). A series is never edited: to
 * change numbering, close it and add a new one.
 */
export function DocumentsSettingsPage() {
    const { t: td } = useTranslation(DOCUMENTS_NS);
    const { t: tc } = useTranslation('commerce');
    const access = useCommerceAccess();
    const ordersOn = access.isFeatureOn(COMMERCE_FEATURE.ORDERS);
    const posOn = access.isFeatureOn(COMMERCE_FEATURE.POS);
    // No request unless the person can open this page (the gate below decides after this runs).
    const allowed = access.isResolved && access.canOpen('commerce-settings') && access.isManager && (ordersOn || posOn);

    const series = useSeriesRows(allowed);
    const readiness = useSeriesReadiness(allowed);
    const timing = useInvoiceTiming(allowed && ordersOn);
    const locations = useLocations(allowed && (posOn || access.isFeatureOn(COMMERCE_FEATURE.STOCK)));
    const registers = useRegisters(allowed && posOn);
    const setStatus = useSetSeriesStatus();

    const [dialogOpen, setDialogOpen] = useState(false);
    const [initial, setInitial] = useState<SeriesForm>(emptySeriesForm('INVOICE'));
    const [closing, setClosing] = useState<SeriesRow | null>(null);
    const [statusError, setStatusError] = useState<unknown>(null);

    const ready = readiness.data;
    const saleType = saleDocumentType(ready?.tax_mode);
    const currentYear = ready?.financial_year ?? '';

    const places: PlaceOption[] = useMemo(() => {
        const out = new Map<string, string>();
        for (const l of locations.data ?? []) out.set(l.id, l.name);
        for (const c of ready?.cases ?? []) if (c.location_id && !out.has(c.location_id)) out.set(c.location_id, c.location_name ?? c.location_id);
        return [...out].map(([id, name]) => ({ id, name }));
    }, [locations.data, ready?.cases]);
    const registerOptions = useMemo(
        () =>
            (registers.data ?? [])
                .filter((r) => r.status === 'ACTIVE')
                .map((r) => ({ id: r.id, name: `${r.code} · ${r.name}`, location_id: r.location_id })),
        [registers.data]
    );
    const placeName = (id: string | null) => (id ? (places.find((p) => p.id === id)?.name ?? id) : null);
    const registerName = (id: string | null) => (id ? (registerOptions.find((r) => r.id === id)?.name ?? id) : null);

    const rows = series.data ?? [];
    const systemRows = rows.filter((r) => r.kind === 'SYSTEM' && SALE_TYPES.has(r.document_type ?? ''));
    const books = rows.filter((r) => r.kind === 'MANUAL_BOOK');
    const challans = rows.filter((r) => r.document_type === 'DELIVERY_CHALLAN');

    const openDialog = (form: SeriesForm) => {
        setInitial(form);
        setDialogOpen(true);
    };
    const reload = () => {
        void series.refetch();
        void readiness.refetch();
    };
    const changeStatus = async (row: SeriesRow, status: 'ACTIVE' | 'CLOSED') => {
        setStatusError(null);
        try {
            await setStatus.mutateAsync({ id: row.id, status });
            toast.success(status === 'CLOSED' ? td('series.closed') : td('series.reopened'));
            setClosing(null);
        } catch (raw) {
            setStatusError(raw);
            setClosing(null);
        }
    };

    const scopeText = (row: { channel: string | null; location_id: string | null; register_id: string | null; seller_gstin: string | null }) => {
        const parts = [
            row.register_id ? registerName(row.register_id) : placeName(row.location_id) ?? td('scope.everyLocation'),
            td(`channels.${row.channel ?? 'ALL'}`),
        ];
        if (row.seller_gstin) parts.push(row.seller_gstin);
        return parts.join(' · ');
    };

    return (
        <CommercePage
            navId="commerce-settings"
            anyFeature={[COMMERCE_FEATURE.ORDERS, COMMERCE_FEATURE.POS]}
            title={tc('settings.cards.documents.title')}
            description={td('page.description')}
            backTo={settingsBackLink(tc)}
            actions={
                <MyButton
                    type="button"
                    buttonType="primary"
                    scale="medium"
                    disable={!ready}
                    onClick={() => openDialog(emptySeriesForm(saleType))}
                >
                    <Plus size={16} />
                    {td('series.add')}
                </MyButton>
            }
        >
            <SectionCard title={td('readiness.title')} description={td('readiness.description')}>
                {readiness.isLoading && <CommerceLoadingRows rows={2} />}
                {readiness.isError && (
                    <CommerceErrorState
                        message={readCommerceError(readiness.error, td('errors.generic')).message}
                        onRetry={() => void readiness.refetch()}
                    />
                )}
                {ready && (
                    <div className="flex flex-col gap-3">
                        {!ready.tax_configured && (
                            <OrderNotice tone="warning">
                                <p>{td('readiness.taxFirst')}</p>
                                <Link to={'/commerce/settings/business' as never} className="text-caption text-primary-500 underline">
                                    {td('readiness.taxLink')}
                                </Link>
                            </OrderNotice>
                        )}
                        <p className="flex items-center gap-2 text-body text-foreground">
                            {ready.missing === 0 ? (
                                <CheckCircle size={18} weight="fill" className="text-success-600" />
                            ) : (
                                <WarningCircle size={18} weight="fill" className="text-warning-600" />
                            )}
                            {ready.missing === 0
                                ? td('readiness.allSet', { year: ready.financial_year })
                                : td('readiness.missing', { count: ready.missing, year: ready.financial_year })}
                        </p>
                        {ready.pos_on && ready.active_registers === 0 && (
                            <p className="text-caption text-muted-foreground">{td('readiness.noRegisters')}</p>
                        )}
                        {ready.cases.length > 0 && (
                            <ul className="flex flex-col divide-y divide-border rounded-lg border border-border" aria-label={td('readiness.title')}>
                                {ready.cases.map((c) => (
                                    <ReadinessRow
                                        key={`${c.document_type}-${c.channel}-${c.location_id ?? ''}-${c.register_id ?? ''}`}
                                        row={c}
                                        onAdd={() => openDialog(formForCase(c, saleType))}
                                    />
                                ))}
                            </ul>
                        )}
                    </div>
                )}
            </SectionCard>

            <SectionCard title={td('series.title')} description={td('series.description')}>
                {series.isLoading && <CommerceLoadingRows rows={2} />}
                {series.isError && (
                    <CommerceErrorState
                        message={readCommerceError(series.error, td('errors.generic')).message}
                        onRetry={() => void series.refetch()}
                    />
                )}
                <DocumentsError error={statusError} onReload={reload} />
                {series.isSuccess && systemRows.length === 0 && (
                    <p className="text-body text-muted-foreground">{td('series.empty')}</p>
                )}
                {systemRows.length > 0 && (
                    <ul className="flex flex-col divide-y divide-border rounded-lg border border-border" aria-label={td('series.title')}>
                        {systemRows.map((row) => (
                            <li key={row.id} className="flex flex-col gap-2 p-3 sm:flex-row sm:items-center sm:justify-between">
                                <span className="flex min-w-0 flex-col">
                                    <span className="text-body font-medium text-foreground">
                                        {row.prefix} · {td(`types.${row.document_type}`)} · {row.financial_year}
                                    </span>
                                    <span className="text-caption text-muted-foreground">{scopeText(row)}</span>
                                    {row.next_number && row.status === 'ACTIVE' && (
                                        <span className="text-caption text-muted-foreground">
                                            {td('series.next', { number: row.next_number })}
                                        </span>
                                    )}
                                </span>
                                <span className="flex shrink-0 items-center gap-2">
                                    <StatusChip
                                        text={row.status === 'CLOSED' ? td('status.CLOSED') : td('status.ACTIVE')}
                                        textSize="text-caption"
                                        status={row.status === 'CLOSED' ? 'INFO' : 'SUCCESS'}
                                        showIcon={false}
                                    />
                                    {row.status === 'CLOSED' ? (
                                        <MyButton
                                            type="button"
                                            buttonType="secondary"
                                            scale="small"
                                            onAsyncClick={() => changeStatus(row, 'ACTIVE')}
                                        >
                                            {td('series.reopen')}
                                        </MyButton>
                                    ) : (
                                        <MyButton type="button" buttonType="secondary" scale="small" onClick={() => setClosing(row)}>
                                            {td('series.close')}
                                        </MyButton>
                                    )}
                                </span>
                            </li>
                        ))}
                    </ul>
                )}
                <p className="text-caption text-muted-foreground">{td('series.fixedNote')}</p>
            </SectionCard>

            {ordersOn && <InvoiceTimingCard timing={timing} />}

            <SectionCard title={td('books.title')} description={td('books.description')}>
                {(ready?.bill_books ?? []).length === 0 && books.length === 0 ? (
                    <p className="text-body text-muted-foreground">{td('books.empty')}</p>
                ) : (
                    <ul className="flex flex-col divide-y divide-border rounded-lg border border-border">
                        {(ready?.bill_books ?? []).map((b) => (
                            <li key={b.location_id} className="flex items-center justify-between gap-3 p-3 text-body">
                                <span className="text-foreground">{b.location_name ?? placeName(b.location_id)}</span>
                                <span className="text-caption text-muted-foreground">
                                    {td('books.summary', { count: b.active_books, left: b.pages_left })}
                                </span>
                            </li>
                        ))}
                    </ul>
                )}
                {posOn && (
                    <Link to={'/commerce/settings/registers' as never} className="w-fit text-caption text-primary-500 underline">
                        {td('books.link')}
                    </Link>
                )}
            </SectionCard>

            {challans.length > 0 && (
                <SectionCard title={td('challans.title')} description={td('challans.description')}>
                    <ul className="flex flex-col divide-y divide-border rounded-lg border border-border">
                        {challans.map((row) => (
                            <li key={row.id} className="flex items-center justify-between gap-3 p-3 text-body">
                                <span className="text-foreground">
                                    {row.prefix} · {row.financial_year} · {placeName(row.location_id) ?? td('scope.everyLocation')}
                                </span>
                                <span className="text-caption text-muted-foreground">
                                    {row.status === 'CLOSED' ? td('status.CLOSED') : row.next_number}
                                </span>
                            </li>
                        ))}
                    </ul>
                    <Link to={'/commerce/inventory/transfers' as never} className="w-fit text-caption text-primary-500 underline">
                        {td('challans.link')}
                    </Link>
                </SectionCard>
            )}

            <SeriesDialog
                open={dialogOpen}
                onOpenChange={setDialogOpen}
                initial={initial}
                currentYear={currentYear}
                locations={places}
                registers={registerOptions}
                onReload={reload}
            />
            <MyDialog
                heading={td('series.closeTitle', { prefix: closing?.prefix ?? '' })}
                open={!!closing}
                onOpenChange={(open) => !open && setClosing(null)}
                dialogWidth="w-dialog-md"
                footer={
                    <div className="flex w-full justify-end gap-2">
                        <MyButton type="button" buttonType="secondary" scale="medium" onClick={() => setClosing(null)}>
                            {tc('common.cancel')}
                        </MyButton>
                        <MyButton
                            type="button"
                            buttonType="primary"
                            scale="medium"
                            onAsyncClick={() => (closing ? changeStatus(closing, 'CLOSED') : Promise.resolve())}
                        >
                            {td('series.close')}
                        </MyButton>
                    </div>
                }
            >
                <p className="text-body text-foreground">{td('series.closeBody')}</p>
            </MyDialog>
        </CommercePage>
    );
}

function ReadinessRow({ row, onAdd }: { row: ReadinessCase; onAdd: () => void }) {
    const { t: td } = useTranslation(DOCUMENTS_NS);
    const where = row.register_name ?? row.location_name ?? td('scope.noLocation');
    const missing = row.status === 'MISSING';
    return (
        <li className="flex flex-col gap-2 p-3 sm:flex-row sm:items-center sm:justify-between">
            <span className="flex min-w-0 flex-col">
                <span className="text-body text-foreground">
                    {td(`readiness.channel.${row.channel}`, { where })} · {td(`types.${row.document_type}`)}
                </span>
                <span className={missing ? 'text-caption text-warning-600' : 'text-caption text-muted-foreground'}>
                    {missing
                        ? td('readiness.rowMissing')
                        : row.carried_over
                          ? td('readiness.rowCarried', { prefix: row.prefix, number: row.next_number })
                          : td('readiness.rowReady', { prefix: row.prefix, number: row.next_number })}
                </span>
            </span>
            {missing && (
                <MyButton type="button" buttonType="secondary" scale="small" onClick={onAdd}>
                    <Plus size={14} />
                    {td('readiness.add')}
                </MyButton>
            )}
        </li>
    );
}

function InvoiceTimingCard({ timing }: { timing: ReturnType<typeof useInvoiceTiming> }) {
    const { t: td } = useTranslation(DOCUMENTS_NS);
    const { t: tc } = useTranslation('commerce');
    const save = useSaveInvoiceTiming();
    const stored = timing.data?.invoice_at ?? 'PACKED';
    const [value, setValue] = useState<InvoiceAt>(stored);
    const [error, setError] = useState<unknown>(null);
    useEffect(() => setValue(stored), [stored]);
    const configured = timing.data?.configured === true;

    const submit = async () => {
        setError(null);
        try {
            await save.mutateAsync(value);
            toast.success(td('timing.saved'));
        } catch (raw) {
            setError(raw);
        }
    };

    return (
        <SectionCard title={td('timing.title')} description={td('timing.description')}>
            {timing.isLoading && <CommerceLoadingRows rows={1} />}
            {timing.isError && (
                <CommerceErrorState
                    message={readCommerceError(timing.error, td('errors.generic')).message}
                    onRetry={() => void timing.refetch()}
                />
            )}
            {timing.isSuccess && (
                <div className="flex flex-col gap-3">
                    <CaBanner text={td('timing.caBanner')} />
                    {!configured && <p className="text-caption text-warning-600">{td('timing.taxFirst')}</p>}
                    <PlainSelect
                        label={td('timing.label')}
                        value={value}
                        onChange={(next) => setValue(next as InvoiceAt)}
                        disabled={!configured}
                        className="max-w-sm"
                        options={[
                            { value: 'PACKED', label: td('timing.PACKED') },
                            { value: 'CONFIRMED', label: td('timing.CONFIRMED') },
                        ]}
                    />
                    <DocumentsError error={error} />
                    <div className="flex flex-col gap-1">
                        <MyButton
                            type="button"
                            buttonType="primary"
                            scale="medium"
                            className="w-fit"
                            disable={!configured || value === stored}
                            onAsyncClick={submit}
                            loadingText={tc('common.saving')}
                        >
                            {tc('common.save')}
                        </MyButton>
                        <p className="text-caption text-muted-foreground">{td('timing.fromNow')}</p>
                    </div>
                </div>
            )}
        </SectionCard>
    );
}
