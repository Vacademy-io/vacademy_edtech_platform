import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { getInstituteId } from '@/constants/helper';
import { asRecord, instituteParams, num, str } from '@/routes/commerce/-shared/commerce-api';
import { COMMERCE_BASE } from '@/routes/commerce/-shared/commerce-urls';

/**
 * The client of `GET/PUT /shipping-rule` (the shop's delivery charge). Store manager writes,
 * accountant reads. A save never edits a rule: the server archives the live one and inserts a
 * new one, and refuses with 409 `SHIPPING_RULE_CHANGED` when `replaces_id` is not the live rule
 * any more. The GET is a replica read, so after a save the screen keeps the PUT answer. No React.
 */
export const COMMERCE_SHIPPING_RULE = `${COMMERCE_BASE}/shipping-rule`;

export const shippingRuleKeys = {
    all: () => ['commerce', getInstituteId() ?? 'none', 'shipping-rule'] as const,
};

export const SHIPPING_BASES = ['FLAT', 'ORDER_VALUE', 'WEIGHT'] as const;
export type ShippingBasis = (typeof SHIPPING_BASES)[number];

export interface ShippingTier {
    /** Rupees (ORDER_VALUE) or grams (WEIGHT), inclusive; null = "and above". */
    up_to: number | null;
    charge: number;
}

export interface ShippingRule {
    /** Null when the shop has saved no rule (the cart charges no delivery). */
    id: string | null;
    basis: ShippingBasis | null;
    tiers: ShippingTier[];
    free_above: number | null;
    cod_charge: number | null;
    tax_class_id: string | null;
    status: string | null;
}

export interface ShippingRuleSave {
    basis: ShippingBasis;
    tiers: ShippingTier[];
    free_above: number | null;
    cod_charge: number | null;
    tax_class_id: string | null;
    /** The id of the rule the screen loaded; null when there was none. */
    replaces_id: string | null;
}

const isBasis = (value: unknown): value is ShippingBasis =>
    typeof value === 'string' && (SHIPPING_BASES as readonly string[]).includes(value);

export function normalizeShippingRule(data: unknown): ShippingRule {
    const r = asRecord(data) ?? {};
    const tiers: ShippingTier[] = [];
    if (Array.isArray(r.tiers)) {
        for (const item of r.tiers) {
            const row = asRecord(item);
            const charge = row ? num(row.charge) : null;
            if (!row || charge === null) continue;
            tiers.push({ up_to: num(row.up_to), charge });
        }
    }
    return {
        id: str(r.id),
        basis: isBasis(r.basis) ? r.basis : null,
        tiers,
        free_above: num(r.free_above),
        cod_charge: num(r.cod_charge),
        tax_class_id: str(r.tax_class_id),
        status: str(r.status),
    };
}

export async function fetchShippingRule(): Promise<ShippingRule> {
    const { data } = await authenticatedAxiosInstance.get(COMMERCE_SHIPPING_RULE, { params: instituteParams() });
    return normalizeShippingRule(data);
}

export async function saveShippingRule(body: ShippingRuleSave): Promise<ShippingRule> {
    const { data } = await authenticatedAxiosInstance.put(COMMERCE_SHIPPING_RULE, body, {
        params: instituteParams(),
    });
    return normalizeShippingRule(data);
}
