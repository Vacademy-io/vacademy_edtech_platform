/**
 * Fee controls of an institute: the switches (institute setting FEE_CONTROL_SETTING), the
 * period lock, day close, refunds, returned payments and the requests waiting for a decision.
 *
 * Every switch is off until the institute turns it on, and every screen built on this file
 * shows nothing while its switch is off.
 *
 * The stored setting may carry keys this screen does not know, so a save is read-merge-write:
 * the saved value is read again, only the keys below are replaced and every other key is sent
 * back untouched (see {@link mergeFeeControlSettings}).
 *
 * Backend: admin_core_service `features/fee_control` (controllers, DTOs, FeeControlSettings,
 * FeeControlGuard, FeeApprovals). Payloads are snake_case.
 */
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import {
    FEE_CONTROL_BASE,
    GET_INSITITUTE_SETTINGS,
    SAVE_INSTITUTE_SETTING,
} from '@/constants/urls';

export const FEE_CONTROL_SETTING_KEY = 'FEE_CONTROL_SETTING';
export const FEE_CONTROLS_QUERY_KEY = 'fee-control-settings';
export const PERIOD_LOCK_QUERY_KEY = 'fee-control-period-lock';
export const DAY_CLOSE_QUERY_KEY = 'fee-control-day-close';
export const REFUNDS_QUERY_KEY = 'fee-control-refunds';
export const PENDING_APPROVALS_QUERY_KEY = 'fee-control-approvals-pending';

/** What the day close routes understand as "the institute itself, no centre". */
export const NO_CENTRE = 'NONE';

// ── Settings ─────────────────────────────────────────────────────────────────

export interface FeeControlValues {
    /** A centre's or the institute's day of hand-recorded collection can be closed. */
    dayClose: boolean;
    /** How many days before today a recorded payment may be dated; null = no limit. */
    maxBackdateDays: number | null;
    /** Whether a recorded payment may be dated after today. */
    allowFutureDatedPayments: boolean;
    /** A discount above the free limit needs a concession request an approver decides. */
    discountApproval: boolean;
    /** Share of a plan's fee (0-100) that may be taken off without a request. */
    discountAutoApprovePercent: number;
    /** Refunds of recorded payments and returned payments can be recorded. */
    refunds: boolean;
    /** Retracting an approved concession takes its credit back out of the account ledger. */
    reverseLedgerOnRetract: boolean;
    /** Voiding a payment also marks its receipt and clears what it left unallocated. */
    fullVoidUnwind: boolean;
}

/** What applies when the institute has never saved the setting: nothing changes. */
export const FEE_CONTROL_DEFAULTS: FeeControlValues = {
    dayClose: false,
    maxBackdateDays: null,
    allowFutureDatedPayments: true,
    discountApproval: false,
    discountAutoApprovePercent: 0,
    refunds: false,
    reverseLedgerOnRetract: false,
    fullVoidUnwind: false,
};

type RawSetting = Record<string, unknown>;

const isPlainObject = (value: unknown): value is RawSetting =>
    typeof value === 'object' && value !== null && !Array.isArray(value);

/** Same reading as the server: a real boolean, the text "true"/"false", else the default. */
const asBoolean = (value: unknown, fallback: boolean): boolean => {
    if (typeof value === 'boolean') return value;
    if (typeof value === 'number') return value !== 0;
    if (typeof value === 'string') {
        const text = value.trim().toLowerCase();
        if (text === 'true') return true;
        if (text === 'false') return false;
    }
    return fallback;
};

const asNumber = (value: unknown): number =>
    typeof value === 'number' ? value : typeof value === 'string' ? Number(value.trim()) : NaN;

/** A whole number of days, 0 or more; anything else means no limit. */
export function readBackdateDays(value: unknown): number | null {
    if (typeof value === 'string' && value.trim() === '') return null;
    const n = asNumber(value);
    return Number.isInteger(n) && n >= 0 ? n : null;
}

/** 0-100; anything unreadable or negative is 0, anything above 100 is 100. */
export function clampPercent(value: unknown): number {
    const n = asNumber(value);
    if (!Number.isFinite(n) || n <= 0) return 0;
    return n > 100 ? 100 : n;
}

/** The stored value as the screens use it. Mirrors the server's defaults key by key. */
export function readFeeControlSettings(raw: unknown): FeeControlValues {
    if (!isPlainObject(raw)) return { ...FEE_CONTROL_DEFAULTS };
    return {
        dayClose: asBoolean(raw.dayClose, false),
        maxBackdateDays: readBackdateDays(raw.maxBackdateDays),
        allowFutureDatedPayments: asBoolean(raw.allowFutureDatedPayments, true),
        discountApproval: asBoolean(raw.discountApproval, false),
        discountAutoApprovePercent: clampPercent(raw.discountAutoApprovePercent),
        refunds: asBoolean(raw.refunds, false),
        reverseLedgerOnRetract: asBoolean(raw.reverseLedgerOnRetract, false),
        fullVoidUnwind: asBoolean(raw.fullVoidUnwind, false),
    };
}

/**
 * The value to save: everything already stored, with this screen's keys replaced. Keys this
 * screen does not know are kept exactly as they were.
 */
export function mergeFeeControlSettings(raw: unknown, values: FeeControlValues): RawSetting {
    return {
        ...(isPlainObject(raw) ? raw : {}),
        dayClose: values.dayClose,
        maxBackdateDays: readBackdateDays(values.maxBackdateDays),
        allowFutureDatedPayments: values.allowFutureDatedPayments,
        discountApproval: values.discountApproval,
        discountAutoApprovePercent: clampPercent(values.discountAutoApprovePercent),
        refunds: values.refunds,
        reverseLedgerOnRetract: values.reverseLedgerOnRetract,
        fullVoidUnwind: values.fullVoidUnwind,
    };
}

/** True when any switch that adds a screen, a button or a list is on. */
export const anyFeeControlScreen = (values: FeeControlValues): boolean =>
    values.dayClose || values.refunds || values.discountApproval;

/**
 * The settings out of the institute details' raw setting JSON
 * (`{"setting": {"FEE_CONTROL_SETTING": {"data": {...}}}}`); the defaults when it is absent
 * or unreadable. Used only to draw the first frame before the setting itself has been read.
 */
export function readFeeControlsFromInstituteSetting(setting?: string | null): FeeControlValues {
    if (!setting) return { ...FEE_CONTROL_DEFAULTS };
    try {
        const parsed = JSON.parse(setting) as { setting?: Record<string, { data?: unknown }> };
        return readFeeControlSettings(parsed?.setting?.[FEE_CONTROL_SETTING_KEY]?.data);
    } catch {
        return { ...FEE_CONTROL_DEFAULTS };
    }
}

/**
 * The stored value exactly as saved; null when the institute has never saved it. Throws when
 * the read fails: a save must never be built on a value that could not be read.
 */
export const fetchFeeControlSettingRaw = async (
    instituteId: string
): Promise<RawSetting | null> => {
    const res = await authenticatedAxiosInstance.get(GET_INSITITUTE_SETTINGS, {
        params: { instituteId, settingKey: FEE_CONTROL_SETTING_KEY },
    });
    const data = (res.data as { data?: unknown } | null | undefined)?.data;
    return isPlainObject(data) ? data : null;
};

export const fetchFeeControlSettings = async (instituteId: string): Promise<FeeControlValues> =>
    readFeeControlSettings(await fetchFeeControlSettingRaw(instituteId));

/** Read the latest stored value, merge this screen's keys into it, and save the result. */
export const saveFeeControlSettings = async (
    instituteId: string,
    values: FeeControlValues
): Promise<FeeControlValues> => {
    const latest = await fetchFeeControlSettingRaw(instituteId);
    const merged = mergeFeeControlSettings(latest, values);
    await authenticatedAxiosInstance.post(
        SAVE_INSTITUTE_SETTING,
        // snake_case: GenericSettingRequest is annotated SnakeCaseStrategy.
        { setting_name: 'Fee controls', setting_data: merged },
        { params: { instituteId, settingKey: FEE_CONTROL_SETTING_KEY } }
    );
    return readFeeControlSettings(merged);
};

// ── Refusals ─────────────────────────────────────────────────────────────────

export type FeeRefusalKind =
    | 'PERIOD_LOCK'
    | 'DAY_CLOSED'
    | 'BACKDATE_LIMIT'
    | 'FUTURE_DATE'
    | 'NEEDS_APPROVAL'
    | 'OWN_REQUEST'
    | 'HAS_REFUND'
    | 'NOT_ENABLED'
    | 'ACCESS_DENIED';

export interface FeeRefusal {
    /** Which rule refused, when the wording is one this app knows; null otherwise. */
    kind: FeeRefusalKind | null;
    /** The server's own sentence, shown as it came. */
    message: string;
}

/**
 * The server names the rule in plain words only (there is no code), so the rule is told from
 * the wording FeeControlGuard and FeeApprovals use. An unknown wording still shows as it came.
 */
const REFUSAL_PATTERNS: ReadonlyArray<readonly [FeeRefusalKind, RegExp]> = [
    ['PERIOD_LOCK', /\bare locked\.?$/i],
    ['PERIOD_LOCK', /^Payments are already locked through/i],
    ['DAY_CLOSED', /\bis closed(?: for this centre)?\.?$/i],
    ['BACKDATE_LIMIT', /^A payment can (?:only be dated today|be dated at most)/i],
    ['FUTURE_DATE', /^A payment cannot be dated after today/i],
    ['NEEDS_APPROVAL', /needs approval|without approval/i],
    ['OWN_REQUEST', /by the person who raised it/i],
    ['HAS_REFUND', /has a refund (?:or a return )?on record/i],
    ['NOT_ENABLED', /not enabled for this institute/i],
    ['ACCESS_DENIED', /^Access denied/i],
];

/** The sentence the server sent with a refusal (`ex`, else `message`), if any. */
export function serverMessage(error: unknown): string | null {
    const data = (error as { response?: { data?: unknown } } | null | undefined)?.response?.data;
    if (typeof data === 'string' && data.trim()) return data.trim();
    const body = data as { ex?: unknown; message?: unknown } | null | undefined;
    if (typeof body?.ex === 'string' && body.ex.trim()) return body.ex.trim();
    if (typeof body?.message === 'string' && body.message.trim()) return body.message.trim();
    return null;
}

export function classifyFeeRefusal(message: string | null | undefined): FeeRefusalKind | null {
    const text = (message ?? '').trim();
    if (!text) return null;
    for (const [kind, pattern] of REFUSAL_PATTERNS) {
        if (pattern.test(text)) return kind;
    }
    return null;
}

/**
 * What the server said when it refused a payment, void, discount, refund or close; null when
 * it said nothing readable (a network failure, a 5xx without a body).
 */
export function feeRefusal(error: unknown): FeeRefusal | null {
    const message = serverMessage(error);
    return message ? { kind: classifyFeeRefusal(message), message } : null;
}

// ── Money and dates ──────────────────────────────────────────────────────────

/** A server amount as a number; 0 for anything unreadable. */
export const amountOf = (value: unknown): number => {
    const n = asNumber(value);
    return Number.isFinite(n) ? n : 0;
};

const toCents = (value: number): number => Math.round(value * 100);

/** Today as YYYY-MM-DD in the browser's zone. */
export function todayIso(now: Date = new Date()): string {
    const month = String(now.getMonth() + 1).padStart(2, '0');
    const day = String(now.getDate()).padStart(2, '0');
    return `${now.getFullYear()}-${month}-${day}`;
}

/** `days` before (negative: after) a YYYY-MM-DD date, as YYYY-MM-DD. */
export function shiftIsoDate(iso: string, days: number): string {
    const [y, m, d] = iso.split('-').map(Number);
    return todayIso(new Date(y ?? 1970, (m ?? 1) - 1, (d ?? 1) - days));
}

/**
 * A YYYY-MM-DD date as a Date at local midnight, so it prints as the same calendar day in any
 * zone (`new Date('2026-11-30')` is UTC midnight and prints as the 29th west of Greenwich).
 */
export function localDay(iso: string | null | undefined): Date | null {
    const match = /^(\d{4})-(\d{2})-(\d{2})/.exec(iso ?? '');
    if (!match) return null;
    return new Date(Number(match[1]), Number(match[2]) - 1, Number(match[3]));
}

/**
 * A server date-time as a Date. The service writes them without a zone, in UTC, so a value
 * without an offset is read as UTC.
 */
export function serverInstant(value: string | null | undefined): Date | null {
    if (!value) return null;
    const hasZone = /(?:Z|[+-]\d{2}:?\d{2})$/i.test(value);
    const date = new Date(hasZone ? value : `${value}Z`);
    return Number.isNaN(date.getTime()) ? null : date;
}

// ── Refund rules the dialogs share with the server ──────────────────────────

/** Vendors whose payments were entered by hand: the only ones that can be marked returned. */
const HAND_RECORDED_VENDORS = new Set(['MANUAL', 'OFFLINE']);

const isPaid = (paymentStatus: string | null | undefined): boolean =>
    (paymentStatus ?? '').trim().toUpperCase() === 'PAID';

/** A refund can be asked for on any paid payment (a gateway payment is recorded only). */
export const canRequestRefund = (paymentStatus: string | null | undefined): boolean =>
    isPaid(paymentStatus);

/** Only a paid payment recorded by hand can be marked as returned unpaid. */
export const canMarkReturned = (
    vendor: string | null | undefined,
    paymentStatus: string | null | undefined
): boolean =>
    HAND_RECORDED_VENDORS.has((vendor ?? '').trim().toUpperCase()) && isPaid(paymentStatus);

/** What can still go back on a payment: never negative, nothing unless it is paid. */
export function refundableAmount(
    payment: Pick<RefundablePayment, 'refundable_balance' | 'payment_status'> | null | undefined
): number {
    if (!payment || !isPaid(payment.payment_status)) return 0;
    return Math.max(0, amountOf(payment.refundable_balance));
}

export type RefundAmountError = 'required' | 'decimals' | 'nothingLeft' | 'tooMuch';

/** Why an amount cannot be asked for, or null. Same four rules as the server, in its order. */
export function refundAmountError(
    input: string | number,
    refundable: number
): RefundAmountError | null {
    const text = typeof input === 'number' ? String(input) : input.trim();
    const amount = Number(text);
    if (text === '' || !Number.isFinite(amount) || amount <= 0) return 'required';
    if (Math.abs(amount * 100 - Math.round(amount * 100)) > 1e-6) return 'decimals';
    if (toCents(amount) > toCents(refundable)) return refundable <= 0 ? 'nothingLeft' : 'tooMuch';
    return null;
}

/** Counted cash less expected cash; null until something has been counted. */
export function cashVariance(
    counted: string | number | null | undefined,
    expected: unknown
): number | null {
    if (counted === null || counted === undefined) return null;
    const text = typeof counted === 'number' ? String(counted) : counted.trim();
    const n = Number(text);
    if (text === '' || !Number.isFinite(n)) return null;
    return (toCents(n) - toCents(amountOf(expected))) / 100;
}

/** Collected, refunded and what is left, kept as three figures: refunds are never hidden. */
export function netCollection(collected: unknown, refunded: unknown) {
    const c = amountOf(collected);
    const r = amountOf(refunded);
    return { collected: c, refunded: r, net: (toCents(c) - toCents(r)) / 100 };
}

// ── Period lock ──────────────────────────────────────────────────────────────

export interface PeriodLock {
    id: string;
    institute_id?: string | null;
    locked_through: string | null;
    note?: string | null;
    locked_by_user_id?: string | null;
    created_at?: string | null;
    released_at?: string | null;
    released_by_user_id?: string | null;
    in_force?: boolean;
}

export interface PeriodLockState {
    institute_id?: string | null;
    /** Null when nothing is locked. */
    locked_through: string | null;
    current: PeriodLock | null;
    history: PeriodLock[];
}

const toLockState = (data: unknown): PeriodLockState => {
    const d = (isPlainObject(data) ? data : {}) as Partial<PeriodLockState>;
    return {
        institute_id: d.institute_id ?? null,
        locked_through: d.locked_through ?? null,
        current: d.current ?? null,
        history: Array.isArray(d.history) ? d.history : [],
    };
};

export const fetchPeriodLock = async (instituteId: string): Promise<PeriodLockState> => {
    const res = await authenticatedAxiosInstance.get(`${FEE_CONTROL_BASE}/period-lock`, {
        params: { instituteId },
    });
    return toLockState(res.data);
};

export const setPeriodLock = async (
    instituteId: string,
    lockedThrough: string,
    note?: string
): Promise<PeriodLockState> => {
    const res = await authenticatedAxiosInstance.post(`${FEE_CONTROL_BASE}/period-lock`, {
        institute_id: instituteId,
        locked_through: lockedThrough,
        note: note?.trim() || null,
    });
    return toLockState(res.data);
};

export const releasePeriodLock = async (instituteId: string): Promise<PeriodLockState> => {
    const res = await authenticatedAxiosInstance.post(`${FEE_CONTROL_BASE}/period-lock/release`, {
        institute_id: instituteId,
    });
    return toLockState(res.data);
};

// ── Day close ────────────────────────────────────────────────────────────────

export interface ModeTotal {
    /** Upper-cased payment mode; NOT_SET when the payment was recorded without one. */
    mode: string;
    amount: number;
    count: number;
}

export interface DayExpected {
    totals: ModeTotal[];
    total_amount: number;
    payment_count: number;
    expected_cash: number;
    currencies?: string[] | null;
    /** Present only on a day with a cash refund: expected cash = collected - refunded. */
    cash_collected?: number | null;
    cash_refunded?: number | null;
}

export interface DayPayment {
    payment_log_id: string;
    user_id?: string | null;
    learner_name?: string | null;
    amount: number;
    currency?: string | null;
    mode?: string | null;
    sub_mode?: string | null;
    reference?: string | null;
    recorded_by_user_id?: string | null;
    recorded_at?: string | null;
    payment_date?: string | null;
    status?: string | null;
    voided_at?: string | null;
    voided_by?: string | null;
    void_reason?: string | null;
}

export interface DayClose {
    id: string;
    institute_id?: string | null;
    sub_org_id?: string | null;
    business_date: string;
    status: 'CLOSED' | 'REOPENED' | string;
    expected?: DayExpected | null;
    expected_cash?: number | null;
    counted_cash?: number | null;
    variance?: number | null;
    deposit_amount?: number | null;
    deposit_reference?: string | null;
    note?: string | null;
    closed_by_user_id?: string | null;
    closed_at?: string | null;
    reopened_by_user_id?: string | null;
    reopened_at?: string | null;
    reopen_reason?: string | null;
}

export interface DayPreview {
    institute_id?: string | null;
    sub_org_id?: string | null;
    business_date: string;
    time_zone?: string | null;
    closed: boolean;
    close?: DayClose | null;
    expected: DayExpected;
    payments: DayPayment[];
    voided: DayPayment[];
}

export interface DayNotClosed {
    sub_org_id?: string | null;
    business_date: string;
    payment_count: number;
    total_amount: number;
}

export interface DayCloseList {
    institute_id?: string | null;
    from?: string | null;
    to?: string | null;
    closes: DayClose[];
    not_closed: DayNotClosed[];
}

/** The centre as the day close routes want it: an id, or NONE for the institute itself. */
const centreParam = (subOrgId: string | null | undefined): string =>
    subOrgId && subOrgId !== NO_CENTRE ? subOrgId : NO_CENTRE;

export const fetchDayPreview = async (
    instituteId: string,
    subOrgId: string | null,
    date: string
): Promise<DayPreview> => {
    const res = await authenticatedAxiosInstance.get(`${FEE_CONTROL_BASE}/day-close/preview`, {
        params: { instituteId, subOrgId: centreParam(subOrgId), date },
    });
    const d = (res.data ?? {}) as Partial<DayPreview>;
    return {
        ...d,
        business_date: d.business_date ?? date,
        closed: d.closed === true,
        expected: {
            totals: Array.isArray(d.expected?.totals) ? d.expected.totals : [],
            total_amount: amountOf(d.expected?.total_amount),
            payment_count: amountOf(d.expected?.payment_count),
            expected_cash: amountOf(d.expected?.expected_cash),
            currencies: d.expected?.currencies ?? [],
            cash_collected: d.expected?.cash_collected ?? null,
            cash_refunded: d.expected?.cash_refunded ?? null,
        },
        payments: Array.isArray(d.payments) ? d.payments : [],
        voided: Array.isArray(d.voided) ? d.voided : [],
    };
};

export interface CloseDayInput {
    instituteId: string;
    /** Null or NONE = the institute itself. */
    subOrgId: string | null;
    businessDate: string;
    countedCash: number | null;
    depositAmount: number | null;
    depositReference?: string;
    note?: string;
}

export const closeDay = async (input: CloseDayInput): Promise<DayClose> => {
    const res = await authenticatedAxiosInstance.post(`${FEE_CONTROL_BASE}/day-close/close`, {
        institute_id: input.instituteId,
        sub_org_id: input.subOrgId && input.subOrgId !== NO_CENTRE ? input.subOrgId : null,
        business_date: input.businessDate,
        counted_cash: input.countedCash,
        deposit_amount: input.depositAmount,
        deposit_reference: input.depositReference?.trim() || null,
        note: input.note?.trim() || null,
    });
    return res.data as DayClose;
};

export const reopenDay = async (closeId: string, reason: string): Promise<DayClose> => {
    const res = await authenticatedAxiosInstance.post(
        `${FEE_CONTROL_BASE}/day-close/${encodeURIComponent(closeId)}/reopen`,
        { reason: reason.trim() }
    );
    return res.data as DayClose;
};

export const fetchDayCloses = async (
    instituteId: string,
    options: { subOrgIds?: string[]; from?: string; to?: string } = {}
): Promise<DayCloseList> => {
    const res = await authenticatedAxiosInstance.get(`${FEE_CONTROL_BASE}/day-close/list`, {
        params: {
            instituteId,
            subOrgIds: options.subOrgIds?.length ? options.subOrgIds.join(',') : undefined,
            from: options.from || undefined,
            to: options.to || undefined,
        },
    });
    const d = (res.data ?? {}) as Partial<DayCloseList>;
    return {
        ...d,
        closes: Array.isArray(d.closes) ? d.closes : [],
        not_closed: Array.isArray(d.not_closed) ? d.not_closed : [],
    };
};

// ── Refunds and returned payments ────────────────────────────────────────────

export type RefundStatus = 'REQUESTED' | 'APPROVED' | 'REJECTED' | 'COMPLETED';
export type RefundKind = 'REFUND' | 'BOUNCE';

export interface RefundBill {
    student_fee_payment_id: string;
    amount: number;
    due_date?: string | null;
}

export interface FeeRefund {
    id: string;
    institute_id?: string | null;
    sub_org_id?: string | null;
    user_id?: string | null;
    payment_log_id: string;
    kind: RefundKind | string;
    amount: number;
    currency?: string | null;
    status: RefundStatus | string;
    reason?: string | null;
    reopen_bills?: RefundBill[] | null;
    refund_mode?: string | null;
    refund_reference?: string | null;
    refund_date?: string | null;
    bounce_charge_due_id?: string | null;
    requested_by?: string | null;
    decided_by?: string | null;
    decided_at?: string | null;
    decision_note?: string | null;
    completed_by?: string | null;
    completed_at?: string | null;
    created_at?: string | null;
}

export interface RefundablePayment {
    payment_log_id: string;
    user_id?: string | null;
    sub_org_id?: string | null;
    payment_amount: number;
    currency?: string | null;
    payment_status?: string | null;
    /** Already gone back (completed refunds). */
    refunded_amount: number;
    /** Held by requests that are not decided or not paid out yet. */
    pending_amount: number;
    /** What a new request may ask for. */
    refundable_balance: number;
    not_on_bills?: number | null;
    bills: RefundBill[];
    refunds: FeeRefund[];
}

export interface RefundTotal {
    refund_date?: string | null;
    sub_org_id?: string | null;
    refund_mode?: string | null;
    refunded: number;
    count: number;
}

export interface RefundSummary {
    institute_id?: string | null;
    from?: string | null;
    to?: string | null;
    refunded: number;
    count: number;
    by_centre: RefundTotal[];
    rows: RefundTotal[];
}

export interface PendingConcession {
    student_fee_payment_id: string;
    user_id?: string | null;
    learner_name?: string | null;
    sub_org_id?: string | null;
    user_plan_id?: string | null;
    amount: number;
    amount_expected?: number | null;
    reason?: string | null;
    requested_by?: string | null;
    requested_at?: string | null;
    /** False when the signed-in user raised this request. */
    can_decide: boolean;
}

export interface PendingApprovals {
    institute_id?: string | null;
    concessions: PendingConcession[];
    refunds: FeeRefund[];
}

/** How many requests wait for this user's decision. */
export const pendingApprovalCount = (pending: PendingApprovals | null | undefined): number =>
    (pending?.concessions?.length ?? 0) + (pending?.refunds?.length ?? 0);

const centreList = (subOrgIds?: string[]): string | undefined =>
    subOrgIds?.length ? subOrgIds.join(',') : undefined;

export const describeRefundablePayment = async (
    instituteId: string,
    paymentLogId: string
): Promise<RefundablePayment> => {
    const res = await authenticatedAxiosInstance.get(
        `${FEE_CONTROL_BASE}/refunds/payment/${encodeURIComponent(paymentLogId)}`,
        { params: { instituteId } }
    );
    const d = (res.data ?? {}) as Partial<RefundablePayment>;
    return {
        ...d,
        payment_log_id: d.payment_log_id ?? paymentLogId,
        payment_amount: amountOf(d.payment_amount),
        refunded_amount: amountOf(d.refunded_amount),
        pending_amount: amountOf(d.pending_amount),
        refundable_balance: amountOf(d.refundable_balance),
        bills: Array.isArray(d.bills) ? d.bills : [],
        refunds: Array.isArray(d.refunds) ? d.refunds : [],
    };
};

export const fetchRefunds = async (
    instituteId: string,
    filter: { status?: string; kind?: string; subOrgIds?: string[] } = {}
): Promise<FeeRefund[]> => {
    const res = await authenticatedAxiosInstance.get(`${FEE_CONTROL_BASE}/refunds`, {
        params: {
            instituteId,
            status: filter.status || undefined,
            kind: filter.kind || undefined,
            subOrgIds: centreList(filter.subOrgIds),
        },
    });
    return Array.isArray(res.data) ? (res.data as FeeRefund[]) : [];
};

export const fetchRefundSummary = async (
    instituteId: string,
    options: { subOrgIds?: string[]; from?: string; to?: string } = {}
): Promise<RefundSummary> => {
    const res = await authenticatedAxiosInstance.get(`${FEE_CONTROL_BASE}/refunds/summary`, {
        params: {
            instituteId,
            subOrgIds: centreList(options.subOrgIds),
            from: options.from || undefined,
            to: options.to || undefined,
        },
    });
    const d = (res.data ?? {}) as Partial<RefundSummary>;
    return {
        ...d,
        refunded: amountOf(d.refunded),
        count: amountOf(d.count),
        by_centre: Array.isArray(d.by_centre) ? d.by_centre : [],
        rows: Array.isArray(d.rows) ? d.rows : [],
    };
};

export const requestRefund = async (input: {
    instituteId: string;
    paymentLogId: string;
    amount: number;
    reason: string;
}): Promise<FeeRefund> => {
    const res = await authenticatedAxiosInstance.post(`${FEE_CONTROL_BASE}/refunds`, {
        institute_id: input.instituteId,
        payment_log_id: input.paymentLogId,
        amount: input.amount,
        reason: input.reason.trim(),
        // No bills are named: the server reopens the latest-due bills first.
    });
    return res.data as FeeRefund;
};

export const decideRefund = async (
    refundId: string,
    approve: boolean,
    note?: string
): Promise<FeeRefund> => {
    const res = await authenticatedAxiosInstance.post(
        `${FEE_CONTROL_BASE}/refunds/${encodeURIComponent(refundId)}/${approve ? 'approve' : 'reject'}`,
        { note: note?.trim() || null }
    );
    return res.data as FeeRefund;
};

export const completeRefund = async (
    refundId: string,
    how: { refundMode: string; refundReference?: string; refundDate: string }
): Promise<FeeRefund> => {
    const res = await authenticatedAxiosInstance.post(
        `${FEE_CONTROL_BASE}/refunds/${encodeURIComponent(refundId)}/complete`,
        {
            refund_mode: how.refundMode,
            refund_reference: how.refundReference?.trim() || null,
            refund_date: how.refundDate,
        }
    );
    return res.data as FeeRefund;
};

export const markPaymentReturned = async (input: {
    instituteId: string;
    paymentLogId: string;
    reason: string;
    chargeAmount?: number | null;
    chargeTitle?: string;
}): Promise<FeeRefund> => {
    const res = await authenticatedAxiosInstance.post(`${FEE_CONTROL_BASE}/bounces`, {
        institute_id: input.instituteId,
        payment_log_id: input.paymentLogId,
        reason: input.reason.trim(),
        charge_amount: input.chargeAmount && input.chargeAmount > 0 ? input.chargeAmount : null,
        charge_title: input.chargeTitle?.trim() || null,
    });
    return res.data as FeeRefund;
};

export const fetchPendingApprovals = async (
    instituteId: string,
    subOrgIds?: string[]
): Promise<PendingApprovals> => {
    const res = await authenticatedAxiosInstance.get(`${FEE_CONTROL_BASE}/approvals/pending`, {
        params: { instituteId, subOrgIds: centreList(subOrgIds) },
    });
    const d = (res.data ?? {}) as Partial<PendingApprovals>;
    return {
        ...d,
        concessions: Array.isArray(d.concessions) ? d.concessions : [],
        refunds: Array.isArray(d.refunds) ? d.refunds : [],
    };
};
