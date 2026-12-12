import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { getInstituteId } from '@/constants/helper';
import { asRecord, instituteParams, num, str } from '@/routes/commerce/-shared/commerce-api';
import { COMMERCE_BASE, COMMERCE_POS_SETTINGS } from '@/routes/commerce/-shared/commerce-urls';
import { normalizeSettings } from '@/routes/commerce/pos/-shared/pos-api';
import { enabledTenderModes } from '@/routes/commerce/pos/-shared/pos-tenders';
import { type PosSettings, type PosTenderMode, TENDER_MODES_POS } from '@/routes/commerce/pos/-shared/pos-types';

/**
 * The Payments settings card's reads and its one write. `GET /payment-setup` is a status read:
 * whether the online gateway is set up (never a key: the institute admin enters keys in the
 * institute settings and the server sends back only the last four characters of the public key
 * id), the COD summary, the counter's payment modes and whether money accounts are on. The
 * counter modes are saved through `PUT /pos/settings` with only `tenders` and `version`. No React.
 */
export const COMMERCE_PAYMENT_SETUP = `${COMMERCE_BASE}/payment-setup`;

export const paymentSetupKeys = {
    all: () => ['commerce', getInstituteId() ?? 'none', 'payment-setup'] as const,
};

export const GATEWAY_STATUSES = ['ACTIVE', 'INACTIVE', 'NOT_SET'] as const;
export type GatewayStatus = (typeof GATEWAY_STATUSES)[number];
export const KEY_MODES = ['LIVE', 'TEST', 'UNKNOWN'] as const;
export type KeyMode = (typeof KEY_MODES)[number];

export interface PaymentSetup {
    online: {
        vendor: string;
        status: GatewayStatus;
        /** "…" + the last four characters of the public key id, or null. */
        key_hint: string | null;
        mode: KeyMode;
    };
    cod: {
        enabled: boolean;
        platform_enabled: boolean;
        max_order_value: number | null;
        staff_confirm_threshold: number | null;
    };
    pos: {
        tenders_all: PosTenderMode[];
        tenders_on: PosTenderMode[];
        tenders_configured: boolean;
    };
    accounts_on: boolean;
}

const oneOf = <T extends string>(value: unknown, allowed: readonly T[], fallback: T): T => {
    const text = str(value);
    return text && (allowed as readonly string[]).includes(text) ? (text as T) : fallback;
};

/** Fail-safe: anything unreadable shows as "not set up" / COD off / all counter modes on. */
export function normalizePaymentSetup(data: unknown): PaymentSetup {
    const r = asRecord(data) ?? {};
    const online = asRecord(r.online) ?? {};
    const cod = asRecord(r.cod) ?? {};
    const pos = asRecord(r.pos) ?? {};
    const hint = str(online.key_hint);
    return {
        online: {
            vendor: str(online.vendor) ?? '',
            status: oneOf(online.status, GATEWAY_STATUSES, 'NOT_SET'),
            // Only a short hint is ever shown; anything longer is not a hint and is dropped.
            key_hint: hint && hint.length <= 5 ? hint : null,
            mode: oneOf(online.mode, KEY_MODES, 'UNKNOWN'),
        },
        cod: {
            enabled: cod.enabled === true,
            platform_enabled: cod.platform_enabled === true,
            max_order_value: num(cod.max_order_value) ?? null,
            staff_confirm_threshold: num(cod.staff_confirm_threshold) ?? null,
        },
        pos: {
            tenders_all: [...TENDER_MODES_POS],
            tenders_on: enabledTenderModes(pos.tenders_on),
            tenders_configured: pos.tenders_configured === true,
        },
        accounts_on: r.accounts_on === true,
    };
}

export async function fetchPaymentSetup(): Promise<PaymentSetup> {
    const res = await authenticatedAxiosInstance.get<unknown>(COMMERCE_PAYMENT_SETUP, {
        params: instituteParams(),
    });
    return normalizePaymentSetup(res.data);
}

/** Saves only the counter modes (CASH always among them); the limits keep their stored values. */
export async function saveCounterTenders(tenders: PosTenderMode[], version: string | null): Promise<PosSettings> {
    const body: { tenders: PosTenderMode[]; version?: string } = { tenders };
    if (version) body.version = version;
    const res = await authenticatedAxiosInstance.put<unknown>(COMMERCE_POS_SETTINGS, body, {
        params: instituteParams(),
    });
    return normalizeSettings(res.data);
}

/** The modes a save sends: the switches that are on, CASH always, in the fixed order. */
export function tendersToSave(on: ReadonlySet<PosTenderMode>): PosTenderMode[] {
    return TENDER_MODES_POS.filter((mode) => mode === 'CASH' || on.has(mode));
}

/** True when the switches differ from what is stored. */
export function tendersChanged(stored: readonly PosTenderMode[], on: ReadonlySet<PosTenderMode>): boolean {
    const next = tendersToSave(on);
    return next.length !== stored.length || next.some((mode, i) => stored[i] !== mode);
}
