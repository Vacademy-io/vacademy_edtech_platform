/**
 * The "Add series" form, pure: the same rules as the server
 * (CommerceDocumentSeriesService), the sample number, and form → request.
 * A series is fixed once created, so the form only ever creates.
 */

/** GST allows letters, digits, slash and hyphen; 1–6 characters, a letter or digit first. */
export const SERIES_PREFIX = /^[A-Z0-9][A-Z0-9/-]{0,5}$/;
export const FINANCIAL_YEAR = /^\d{4}(-\d{2})?$/;
/** GST rule: a document number is at most 16 characters. */
export const MAX_NUMBER_LENGTH = 16;
export const SEQUENCE_WIDTH = 5;
export const MAX_REASON_LENGTH = 200;
const GSTIN = /^[0-9]{2}[A-Z0-9]{13}$/;

export const SERIES_DOCUMENT_TYPES = ['TAX_INVOICE', 'BILL_OF_SUPPLY', 'INVOICE', 'CREDIT_NOTE'] as const;
export type SeriesDocumentType = (typeof SERIES_DOCUMENT_TYPES)[number];
export const SERIES_CHANNELS = ['ALL', 'ONLINE', 'POS', 'ADMIN'] as const;
export type SeriesChannel = (typeof SERIES_CHANNELS)[number];

/** The sale document of a tax mode, as the server issues it. */
export function saleDocumentType(taxMode: string | null | undefined): SeriesDocumentType {
    if (taxMode === 'REGULAR') return 'TAX_INVOICE';
    if (taxMode === 'COMPOSITION') return 'BILL_OF_SUPPLY';
    return 'INVOICE';
}

export interface SeriesForm {
    document_type: SeriesDocumentType;
    prefix: string;
    /** Empty: the current financial year. */
    financial_year: string;
    channel: SeriesChannel;
    /** Empty: every location. */
    location_id: string;
    /** Empty: every register of the location. */
    register_id: string;
    /** Empty: any seller GSTIN. */
    seller_gstin: string;
    /** Empty: 1. */
    start: string;
    reason: string;
}

export type SeriesProblem =
    | 'prefix'
    | 'financial_year'
    | 'seller_gstin'
    | 'register_location'
    | 'register_channel'
    | 'start'
    | 'start_year'
    | 'reason'
    | 'reason_length'
    | 'too_long';

export interface SeriesCreateBody {
    kind: 'SYSTEM';
    document_type: SeriesDocumentType;
    prefix: string;
    channel: SeriesChannel;
    financial_year?: string;
    location_id?: string;
    register_id?: string;
    seller_gstin?: string;
    next_value?: number;
    reason?: string;
}

export const emptySeriesForm = (documentType: SeriesDocumentType): SeriesForm => ({
    document_type: documentType,
    prefix: '',
    financial_year: '',
    channel: 'ALL',
    location_id: '',
    register_id: '',
    seller_gstin: '',
    start: '',
    reason: '',
});

/** "2026-27" → "2627", "2026" → "2026"; null for anything else. */
export function yearToken(financialYear: string): string | null {
    if (!FINANCIAL_YEAR.test(financialYear)) return null;
    return financialYear.length === 4 ? financialYear : financialYear.slice(2, 4) + financialYear.slice(5, 7);
}

/** The printed number: prefix + year token + "-" + the sequence padded to five digits. */
export function sampleNumber(prefix: string, financialYear: string, value: number): string | null {
    const token = yearToken(financialYear);
    if (!token || !prefix) return null;
    return `${prefix}${token}-${String(value).padStart(SEQUENCE_WIDTH, '0')}`;
}

const startValue = (start: string): number | null => {
    if (start.trim() === '') return 1;
    const value = Number(start);
    return Number.isInteger(value) && value >= 1 ? value : null;
};

/** Every problem of the form, in screen order; empty when it can be sent. */
export function seriesProblems(form: SeriesForm, currentYear: string): SeriesProblem[] {
    const out: SeriesProblem[] = [];
    const prefix = form.prefix.trim().toUpperCase();
    const year = form.financial_year.trim() || currentYear;
    if (!SERIES_PREFIX.test(prefix)) out.push('prefix');
    if (form.financial_year.trim() && !FINANCIAL_YEAR.test(form.financial_year.trim())) out.push('financial_year');
    if (form.seller_gstin.trim() && !GSTIN.test(form.seller_gstin.trim().toUpperCase())) out.push('seller_gstin');
    if (form.register_id && !form.location_id) out.push('register_location');
    if (form.register_id && form.channel !== 'POS' && form.channel !== 'ALL') out.push('register_channel');
    const start = startValue(form.start);
    if (start === null) {
        out.push('start');
    } else if (start > 1) {
        if (year !== currentYear) out.push('start_year');
        if (!form.reason.trim()) out.push('reason');
    }
    if (form.reason.trim().length > MAX_REASON_LENGTH) out.push('reason_length');
    if (start !== null && SERIES_PREFIX.test(prefix)) {
        const sample = sampleNumber(prefix, year, start);
        if (sample && sample.length > MAX_NUMBER_LENGTH) out.push('too_long');
    }
    return out;
}

/** The request for a form without problems. Optional fields are left out when empty. */
export function seriesRequest(form: SeriesForm): SeriesCreateBody {
    const start = startValue(form.start) ?? 1;
    const body: SeriesCreateBody = {
        kind: 'SYSTEM',
        document_type: form.document_type,
        prefix: form.prefix.trim().toUpperCase(),
        channel: form.channel,
    };
    if (form.financial_year.trim()) body.financial_year = form.financial_year.trim();
    if (form.location_id) body.location_id = form.location_id;
    if (form.location_id && form.register_id) body.register_id = form.register_id;
    if (form.seller_gstin.trim()) body.seller_gstin = form.seller_gstin.trim().toUpperCase();
    if (start > 1) {
        body.next_value = start;
        body.reason = form.reason.trim();
    }
    return body;
}

/** A form preset from a readiness row's "Add": its type, channel, location and register. */
export function formForCase(
    row: { document_type: string; channel: string; location_id: string | null; register_id: string | null },
    fallbackType: SeriesDocumentType
): SeriesForm {
    const type = (SERIES_DOCUMENT_TYPES as readonly string[]).includes(row.document_type)
        ? (row.document_type as SeriesDocumentType)
        : fallbackType;
    const channel = (SERIES_CHANNELS as readonly string[]).includes(row.channel)
        ? (row.channel as SeriesChannel)
        : 'ALL';
    return {
        ...emptySeriesForm(type),
        // A register's case is numbered by a register series; the rest by a location series of the channel.
        channel: row.register_id ? 'POS' : channel,
        location_id: row.location_id ?? '',
        register_id: row.register_id ?? '',
    };
}
