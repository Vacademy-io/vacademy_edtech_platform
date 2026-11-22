import { useEffect, useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { PlainSelect } from '@/routes/commerce/-components/CatalogueBits';
import { readCommerceError } from '@/routes/commerce/-shared/commerce-errors';
import { Field, inputClass, OrderNotice } from '@/routes/commerce/orders/-components/order-ui';
import { useCreateSeries } from './documents-api';
import {
    MAX_REASON_LENGTH,
    SERIES_CHANNELS,
    SERIES_DOCUMENT_TYPES,
    type SeriesForm,
    type SeriesProblem,
    sampleNumber,
    seriesProblems,
    seriesRequest,
} from './series-form';
import { CaBanner } from './settings-shared';

export const DOCUMENTS_NS = 'commerceSettingsDocuments';

const statusOf = (error: unknown): number | undefined =>
    (error as { response?: { status?: number } } | null)?.response?.status;

/**
 * A failed write: the server's own sentence. A 409 (the series list changed, the
 * scope is taken, the prefix is in use) offers "Reload", so the screen shows
 * what is stored now.
 */
export function DocumentsError({
    error,
    onReload,
    className,
}: {
    error: unknown;
    onReload?: () => void;
    className?: string;
}) {
    const { t: td } = useTranslation(DOCUMENTS_NS);
    if (!error) return null;
    const read = readCommerceError(error, td('errors.generic'));
    return (
        <OrderNotice
            tone="danger"
            className={className}
            action={
                statusOf(error) === 409 && onReload ? (
                    <MyButton type="button" buttonType="secondary" scale="small" onClick={onReload}>
                        {td('errors.reload')}
                    </MyButton>
                ) : undefined
            }
        >
            <p>{read.message}</p>
        </OrderNotice>
    );
}

export interface PlaceOption {
    id: string;
    name: string;
}

export interface RegisterOption {
    id: string;
    name: string;
    location_id: string;
}

/**
 * "Add series": a new SYSTEM invoice or credit-note series. Nothing about a
 * series can be changed after this (GST: consecutive numbers, unique per year),
 * so the dialog shows the number it will print before it is saved.
 */
export function SeriesDialog({
    open,
    onOpenChange,
    initial,
    currentYear,
    locations,
    registers,
    onReload,
}: {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    initial: SeriesForm;
    currentYear: string;
    locations: PlaceOption[];
    registers: RegisterOption[];
    onReload: () => void;
}) {
    const { t: td } = useTranslation(DOCUMENTS_NS);
    const { t: tc } = useTranslation('commerce');
    const create = useCreateSeries();
    const [form, setForm] = useState<SeriesForm>(initial);
    const [touched, setTouched] = useState(false);
    const [error, setError] = useState<unknown>(null);

    useEffect(() => {
        if (!open) return;
        setForm(initial);
        setTouched(false);
        setError(null);
    }, [open, initial]);

    const problems = seriesProblems(form, currentYear);
    const start = form.start.trim() === '' ? 1 : Number(form.start);
    const sample = sampleNumber(
        form.prefix.trim().toUpperCase(),
        form.financial_year.trim() || currentYear,
        Number.isInteger(start) && start >= 1 ? start : 1
    );
    const registersHere = useMemo(
        () => registers.filter((r) => r.location_id === form.location_id),
        [registers, form.location_id]
    );

    const set = <K extends keyof SeriesForm>(key: K, value: SeriesForm[K]) =>
        setForm((f) => {
            const next = { ...f, [key]: value };
            if (key === 'location_id') next.register_id = '';
            if (key === 'register_id' && value) next.channel = 'POS';
            return next;
        });
    const err = (...keys: SeriesProblem[]) => {
        if (!touched) return null;
        const found = keys.find((k) => problems.includes(k));
        return found ? td(`problems.${found}`) : null;
    };

    const save = async () => {
        setTouched(true);
        if (problems.length > 0) return;
        setError(null);
        try {
            await create.mutateAsync(seriesRequest(form));
            toast.success(td('dialog.saved'));
            onOpenChange(false);
        } catch (raw) {
            setError(raw);
        }
    };

    return (
        <MyDialog
            heading={td('dialog.title')}
            open={open}
            onOpenChange={onOpenChange}
            dialogWidth="w-dialog-md"
            footer={
                <div className="flex w-full flex-col gap-2">
                    <p className="text-caption text-muted-foreground">{td('dialog.fixedNote')}</p>
                    <div className="flex w-full justify-end gap-2">
                        <MyButton type="button" buttonType="secondary" scale="medium" onClick={() => onOpenChange(false)}>
                            {tc('common.cancel')}
                        </MyButton>
                        <MyButton
                            type="button"
                            buttonType="primary"
                            scale="medium"
                            onAsyncClick={save}
                            loadingText={tc('common.saving')}
                        >
                            {td('dialog.create')}
                        </MyButton>
                    </div>
                </div>
            }
        >
            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                <PlainSelect
                    label={td('fields.documentType')}
                    value={form.document_type}
                    onChange={(value) => set('document_type', value as SeriesForm['document_type'])}
                    options={SERIES_DOCUMENT_TYPES.map((type) => ({ value: type, label: td(`types.${type}`) }))}
                />
                <Field
                    label={td('fields.prefix')}
                    htmlFor="series-prefix"
                    required
                    hint={sample ? td('dialog.sample', { number: sample }) : td('fields.prefixHint')}
                    error={err('prefix', 'too_long')}
                >
                    <input
                        id="series-prefix"
                        maxLength={6}
                        className={inputClass}
                        value={form.prefix}
                        onChange={(event) =>
                            set('prefix', event.target.value.toUpperCase().replace(/[^A-Z0-9/-]/g, ''))
                        }
                    />
                </Field>
                <Field
                    label={td('fields.year')}
                    htmlFor="series-year"
                    hint={td('fields.yearHint', { year: currentYear })}
                    error={err('financial_year')}
                >
                    <input
                        id="series-year"
                        maxLength={7}
                        className={inputClass}
                        placeholder={currentYear}
                        value={form.financial_year}
                        onChange={(event) => set('financial_year', event.target.value.replace(/[^\d-]/g, ''))}
                    />
                </Field>
                <PlainSelect
                    label={td('fields.channel')}
                    value={form.channel}
                    onChange={(value) => set('channel', value as SeriesForm['channel'])}
                    options={SERIES_CHANNELS.map((channel) => ({ value: channel, label: td(`channels.${channel}`) }))}
                    invalid={!!err('register_channel')}
                />
                <PlainSelect
                    label={td('fields.location')}
                    value={form.location_id}
                    onChange={(value) => set('location_id', value)}
                    noneLabel={td('fields.everyLocation')}
                    options={locations.map((l) => ({ value: l.id, label: l.name }))}
                />
                <PlainSelect
                    label={td('fields.register')}
                    value={form.register_id}
                    onChange={(value) => set('register_id', value)}
                    noneLabel={td('fields.everyRegister')}
                    disabled={!form.location_id || registersHere.length === 0}
                    options={registersHere.map((r) => ({ value: r.id, label: r.name }))}
                    invalid={!!err('register_location')}
                />
                <Field
                    label={td('fields.gstin')}
                    htmlFor="series-gstin"
                    hint={td('fields.gstinHint')}
                    error={err('seller_gstin')}
                >
                    <input
                        id="series-gstin"
                        maxLength={15}
                        className={inputClass}
                        value={form.seller_gstin}
                        onChange={(event) =>
                            set('seller_gstin', event.target.value.toUpperCase().replace(/[^A-Z0-9]/g, ''))
                        }
                    />
                </Field>
                <Field
                    label={td('fields.start')}
                    htmlFor="series-start"
                    hint={td('fields.startHint')}
                    error={err('start', 'start_year')}
                >
                    <input
                        id="series-start"
                        inputMode="numeric"
                        maxLength={5}
                        className={inputClass}
                        placeholder="1"
                        value={form.start}
                        onChange={(event) => set('start', event.target.value.replace(/\D/g, ''))}
                    />
                </Field>
            </div>
            {start > 1 && (
                <div className="mt-3 flex flex-col gap-3">
                    <CaBanner text={td('dialog.startBanner')} />
                    <Field
                        label={td('fields.reason')}
                        htmlFor="series-reason"
                        required
                        hint={td('fields.reasonHint', { count: form.reason.length, max: MAX_REASON_LENGTH })}
                        error={err('reason', 'reason_length')}
                    >
                        <input
                            id="series-reason"
                            maxLength={MAX_REASON_LENGTH}
                            className={inputClass}
                            value={form.reason}
                            onChange={(event) => set('reason', event.target.value)}
                        />
                    </Field>
                </div>
            )}
            <DocumentsError error={error} onReload={onReload} className="mt-3" />
        </MyDialog>
    );
}
