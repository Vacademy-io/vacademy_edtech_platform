import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { getInstituteId } from '@/constants/helper';
import { asRecord, instituteParams, num, str } from '@/routes/commerce/-shared/commerce-api';
import { COMMERCE_BASE } from '@/routes/commerce/-shared/commerce-urls';
import { RETURN_REASONS } from '@/routes/commerce/orders/-shared/order-types';

/**
 * The one client of `GET/PUT /checkout-settings` (the shop's checkout, COD, order-desk and
 * return-policy keys of COMMERCE_SETTING). Store manager writes, accountant reads. A key left
 * out of the PUT keeps its stored value; the PUT answers the whole settings view, which the
 * screens put straight into the query cache (a refetch right after a save may hit the replica
 * and show the old value). Shared by the Returns and the Shipping settings screens: do not add
 * a second client for this endpoint. No React.
 */
export const COMMERCE_CHECKOUT_SETTINGS = `${COMMERCE_BASE}/checkout-settings`;

export const checkoutSettingsKeys = {
    all: () => ['commerce', getInstituteId() ?? 'none', 'checkout-settings'] as const,
};

export type ReturnReason = (typeof RETURN_REASONS)[number];
export const RETURN_SHIPPING_PAYERS = ['SELLER', 'BUYER'] as const;
export type ReturnShippingPayer = (typeof RETURN_SHIPPING_PAYERS)[number];

export interface LocaleTexts {
    hi: string;
    en: string;
}

export interface ReturnPolicy {
    /** 0 = the shop takes no returns. */
    window_days: number;
    allowed_reasons: ReturnReason[];
    photo_required: boolean;
    return_shipping_paid_by: ReturnShippingPayer;
    policy_text: LocaleTexts;
}

export interface CodSettings {
    enabled: boolean;
    max_order_value: number | null;
    staff_confirm_threshold: number | null;
    max_open_orders_per_phone: number | null;
    max_refusals: number | null;
    confirm_within_hours: number | null;
    blocked_pincodes: string[];
    /** The deployment switch; null when the server does not say (older servers). */
    platform_enabled: boolean | null;
}

export interface CheckoutSettings {
    buyer_identity: string | null;
    otp_institute_hourly_cap: number | null;
    cod: CodSettings;
    orders: { refund_shipping_on_rto: boolean };
    returns: ReturnPolicy;
    /** Null when the server does not send these keys yet. */
    dispatch_promise: LocaleTexts | null;
    hold_minutes: number | null;
    /** Optimistic version of the stored values; null when the server does not send one. */
    version: string | null;
}

/** The PUT body: every key optional; a key left out keeps its value. */
export interface CheckoutSettingsUpdate {
    buyer_identity?: string;
    otp_institute_hourly_cap?: number;
    cod?: Partial<Omit<CodSettings, 'platform_enabled'>>;
    orders?: { refund_shipping_on_rto?: boolean };
    returns?: Partial<ReturnPolicy>;
    dispatch_promise?: Partial<LocaleTexts> | null;
    hold_minutes?: number;
    version?: string;
}

const DEFAULT_RETURN_REASONS: ReturnReason[] = ['DEFECTIVE', 'WRONG_ITEM', 'DAMAGED_IN_TRANSIT'];

const isReason = (value: unknown): value is ReturnReason =>
    typeof value === 'string' && (RETURN_REASONS as readonly string[]).includes(value);

const texts = (value: unknown): LocaleTexts => {
    const r = asRecord(value) ?? {};
    return {
        hi: typeof r.hi === 'string' ? r.hi : '',
        en: typeof r.en === 'string' ? r.en : '',
    };
};

export function normalizeReturnPolicy(value: unknown): ReturnPolicy {
    const r = asRecord(value) ?? {};
    const window = num(r.window_days);
    const reasons = Array.isArray(r.allowed_reasons) ? r.allowed_reasons.filter(isReason) : null;
    return {
        window_days: window !== null && Number.isInteger(window) && window >= 0 ? window : 7,
        allowed_reasons: reasons ?? DEFAULT_RETURN_REASONS,
        photo_required: r.photo_required === true,
        return_shipping_paid_by: r.return_shipping_paid_by === 'BUYER' ? 'BUYER' : 'SELLER',
        policy_text: texts(r.policy_text),
    };
}

export function normalizeCheckoutSettings(data: unknown): CheckoutSettings {
    const r = asRecord(data) ?? {};
    const cod = asRecord(r.cod) ?? {};
    const orders = asRecord(r.orders) ?? {};
    return {
        buyer_identity: str(r.buyer_identity),
        otp_institute_hourly_cap: num(r.otp_institute_hourly_cap),
        cod: {
            enabled: cod.enabled === true,
            max_order_value: num(cod.max_order_value),
            staff_confirm_threshold: num(cod.staff_confirm_threshold),
            max_open_orders_per_phone: num(cod.max_open_orders_per_phone),
            max_refusals: num(cod.max_refusals),
            confirm_within_hours: num(cod.confirm_within_hours),
            blocked_pincodes: Array.isArray(cod.blocked_pincodes)
                ? cod.blocked_pincodes.filter((v): v is string => typeof v === 'string')
                : [],
            platform_enabled: typeof cod.platform_enabled === 'boolean' ? cod.platform_enabled : null,
        },
        orders: { refund_shipping_on_rto: orders.refund_shipping_on_rto === true },
        returns: normalizeReturnPolicy(r.returns),
        dispatch_promise: asRecord(r.dispatch_promise) ? texts(r.dispatch_promise) : null,
        hold_minutes: num(r.hold_minutes),
        version: str(r.version),
    };
}

export async function fetchCheckoutSettings(): Promise<CheckoutSettings> {
    const { data } = await authenticatedAxiosInstance.get(COMMERCE_CHECKOUT_SETTINGS, {
        params: instituteParams(),
    });
    return normalizeCheckoutSettings(data);
}

export async function updateCheckoutSettings(body: CheckoutSettingsUpdate): Promise<CheckoutSettings> {
    const { data } = await authenticatedAxiosInstance.put(COMMERCE_CHECKOUT_SETTINGS, body, {
        params: instituteParams(),
    });
    return normalizeCheckoutSettings(data);
}
