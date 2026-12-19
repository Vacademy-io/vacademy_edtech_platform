import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { getInstituteId } from '@/constants/helper';
import { asPage, asRecord, instituteParams, num, str } from '@/routes/commerce/-shared/commerce-api';
import { COMMERCE_DOCUMENT_SERIES, COMMERCE_SETTINGS } from '@/routes/commerce/-shared/commerce-urls';
import type { SeriesCreateBody } from './series-form';

/**
 * Settings → Documents and numbering: the document-series list, the readiness
 * read ("what is missing before you can bill"), create / close / reopen, and
 * the invoice timing field of the tax settings. A series never changes after it
 * is created; there is no edit call.
 */

export type InvoiceAt = 'PACKED' | 'CONFIRMED';

export interface SeriesRow {
    id: string;
    seller_gstin: string | null;
    location_id: string | null;
    register_id: string | null;
    channel: string | null;
    document_type: string | null;
    kind: string | null;
    prefix: string | null;
    financial_year: string | null;
    book_from: number | null;
    book_to: number | null;
    status: string | null;
    /** Null for a bill book: the next paper page is not tracked. */
    next_number: string | null;
}

export interface ReadinessCase {
    document_type: string;
    channel: string;
    location_id: string | null;
    location_name: string | null;
    register_id: string | null;
    register_name: string | null;
    seller_gstin: string | null;
    status: 'READY' | 'MISSING' | string;
    series_id: string | null;
    prefix: string | null;
    next_number: string | null;
    carried_over: boolean;
}

export interface ReadinessBillBooks {
    location_id: string;
    location_name: string | null;
    active_books: number;
    pages_left: number;
}

export interface SeriesReadiness {
    financial_year: string;
    tax_mode: string | null;
    tax_configured: boolean;
    sale_document_type: string | null;
    orders_on: boolean;
    pos_on: boolean;
    online_locations: number;
    active_registers: number;
    cases: ReadinessCase[];
    missing: number;
    bill_books: ReadinessBillBooks[];
}

export interface InvoiceTiming {
    configured: boolean;
    tax_mode: string | null;
    invoice_at: InvoiceAt | null;
}

const bool = (value: unknown) => value === true;

export function normalizeSeriesRow(data: unknown): SeriesRow | null {
    const r = asRecord(data);
    const id = r ? str(r.id) : null;
    if (!r || !id) return null;
    return {
        id,
        seller_gstin: str(r.seller_gstin),
        location_id: str(r.location_id),
        register_id: str(r.register_id),
        channel: str(r.channel),
        document_type: str(r.document_type),
        kind: str(r.kind),
        prefix: str(r.prefix),
        financial_year: str(r.financial_year),
        book_from: num(r.book_from),
        book_to: num(r.book_to),
        status: str(r.status),
        next_number: str(r.next_number) ?? str(r.next_number_preview),
    };
}

function normalizeCase(data: unknown): ReadinessCase | null {
    const r = asRecord(data);
    if (!r) return null;
    const type = str(r.document_type);
    const channel = str(r.channel);
    if (!type || !channel) return null;
    return {
        document_type: type,
        channel,
        location_id: str(r.location_id),
        location_name: str(r.location_name),
        register_id: str(r.register_id),
        register_name: str(r.register_name),
        seller_gstin: str(r.seller_gstin),
        status: str(r.status) ?? 'MISSING',
        series_id: str(r.series_id),
        prefix: str(r.prefix),
        next_number: str(r.next_number),
        carried_over: bool(r.carried_over),
    };
}

export function normalizeReadiness(data: unknown): SeriesReadiness {
    const r = asRecord(data) ?? {};
    const cases = (Array.isArray(r.cases) ? r.cases : [])
        .map(normalizeCase)
        .filter((c): c is ReadinessCase => c !== null);
    const books = (Array.isArray(r.bill_books) ? r.bill_books : [])
        .map((b) => {
            const row = asRecord(b);
            const id = row ? str(row.location_id) : null;
            if (!row || !id) return null;
            return {
                location_id: id,
                location_name: str(row.location_name),
                active_books: num(row.active_books) ?? 0,
                pages_left: num(row.pages_left) ?? 0,
            };
        })
        .filter((b): b is ReadinessBillBooks => b !== null);
    return {
        financial_year: str(r.financial_year) ?? '',
        tax_mode: str(r.tax_mode),
        tax_configured: bool(r.tax_configured),
        sale_document_type: str(r.sale_document_type),
        orders_on: bool(r.orders_on),
        pos_on: bool(r.pos_on),
        online_locations: num(r.online_locations) ?? 0,
        active_registers: num(r.active_registers) ?? 0,
        cases,
        missing: num(r.missing) ?? cases.filter((c) => c.status === 'MISSING').length,
        bill_books: books,
    };
}

export function normalizeInvoiceTiming(data: unknown): InvoiceTiming {
    const r = asRecord(data) ?? {};
    const at = str(r.invoice_at);
    return {
        configured: bool(r.configured),
        tax_mode: str(r.tax_mode),
        invoice_at: at === 'PACKED' || at === 'CONFIRMED' ? at : null,
    };
}

// ─── Calls ───────────────────────────────────────────────────────────────────

export async function fetchSeriesRows(): Promise<SeriesRow[]> {
    const res = await authenticatedAxiosInstance.get<unknown>(COMMERCE_DOCUMENT_SERIES, {
        params: { ...instituteParams(), page: 0, size: 100 },
    });
    return asPage<unknown>(res.data, 100)
        .content.map(normalizeSeriesRow)
        .filter((s): s is SeriesRow => s !== null);
}

export async function fetchReadiness(): Promise<SeriesReadiness> {
    const res = await authenticatedAxiosInstance.get<unknown>(`${COMMERCE_DOCUMENT_SERIES}/readiness`, {
        params: instituteParams(),
    });
    return normalizeReadiness(res.data);
}

export async function createSeries(body: SeriesCreateBody): Promise<SeriesRow | null> {
    const res = await authenticatedAxiosInstance.post<unknown>(COMMERCE_DOCUMENT_SERIES, body, {
        params: instituteParams(),
    });
    return normalizeSeriesRow(res.data);
}

export async function setSeriesStatus(id: string, status: 'ACTIVE' | 'CLOSED'): Promise<SeriesRow | null> {
    const res = await authenticatedAxiosInstance.post<unknown>(
        `${COMMERCE_DOCUMENT_SERIES}/${encodeURIComponent(id)}/status`,
        null,
        { params: { ...instituteParams(), status } }
    );
    return normalizeSeriesRow(res.data);
}

export async function fetchInvoiceTiming(): Promise<InvoiceTiming> {
    const res = await authenticatedAxiosInstance.get<unknown>(COMMERCE_SETTINGS, { params: instituteParams() });
    return normalizeInvoiceTiming(res.data);
}

/** The existing tax settings write, with ONLY `invoice_at`: every other field keeps its value. */
export async function saveInvoiceTiming(invoiceAt: InvoiceAt): Promise<InvoiceTiming> {
    const res = await authenticatedAxiosInstance.put<unknown>(
        COMMERCE_SETTINGS,
        { invoice_at: invoiceAt },
        { params: instituteParams() }
    );
    return normalizeInvoiceTiming(res.data);
}

// ─── Hooks ───────────────────────────────────────────────────────────────────

const root = () => ['commerce', getInstituteId() ?? 'none', 'document-settings'] as const;

export const documentKeys = {
    series: () => [...root(), 'series'] as const,
    readiness: () => [...root(), 'readiness'] as const,
    invoiceTiming: () => [...root(), 'invoice-timing'] as const,
};

const on = (enabled: boolean) => enabled && !!getInstituteId();

export const useSeriesRows = (enabled: boolean) =>
    useQuery({ queryKey: documentKeys.series(), queryFn: fetchSeriesRows, enabled: on(enabled), staleTime: 30_000 });

export const useSeriesReadiness = (enabled: boolean) =>
    useQuery({ queryKey: documentKeys.readiness(), queryFn: fetchReadiness, enabled: on(enabled), staleTime: 30_000 });

export const useInvoiceTiming = (enabled: boolean) =>
    useQuery({
        queryKey: documentKeys.invoiceTiming(),
        queryFn: fetchInvoiceTiming,
        enabled: on(enabled),
        staleTime: 60_000,
    });

/** Puts the server's answer into the list (the list read may come from a replica that lags). */
function mergeRow(rows: SeriesRow[] | undefined, row: SeriesRow): SeriesRow[] {
    const list = rows ?? [];
    return list.some((r) => r.id === row.id) ? list.map((r) => (r.id === row.id ? row : r)) : [row, ...list];
}

export function useCreateSeries() {
    const queryClient = useQueryClient();
    return useMutation({
        mutationFn: createSeries,
        onSuccess: (row) => {
            if (row) queryClient.setQueryData<SeriesRow[]>(documentKeys.series(), (rows) => mergeRow(rows, row));
            // The readiness read runs on the primary, so a refetch already sees the new series.
            void queryClient.invalidateQueries({ queryKey: documentKeys.readiness() });
        },
    });
}

export function useSetSeriesStatus() {
    const queryClient = useQueryClient();
    return useMutation({
        mutationFn: ({ id, status }: { id: string; status: 'ACTIVE' | 'CLOSED' }) => setSeriesStatus(id, status),
        onSuccess: (row) => {
            if (row) queryClient.setQueryData<SeriesRow[]>(documentKeys.series(), (rows) => mergeRow(rows, row));
            void queryClient.invalidateQueries({ queryKey: documentKeys.readiness() });
        },
    });
}

export function useSaveInvoiceTiming() {
    const queryClient = useQueryClient();
    return useMutation({
        mutationFn: saveInvoiceTiming,
        onSuccess: (saved) => {
            queryClient.setQueryData(documentKeys.invoiceTiming(), saved);
        },
    });
}
