import type { ShippingBasis, ShippingRule, ShippingRuleSave, ShippingTier } from './shipping-api';

/**
 * The delivery charge form (pure): API rule ↔ form, the problems that block Save, the PUT body,
 * the example quote and the tiers a free-delivery limit makes useless. The server checks the
 * same rules (at most 50 tiers, exactly one open last tier, charges ≥ 0 with two decimals, a
 * flat rule has one tier, a charged rule needs a tax class in REGULAR tax mode) and prices with
 * the same arithmetic (`CommerceShippingCalculator`): a tier's limit is inclusive, delivery is
 * free when the goods reach the free limit.
 */

export const MAX_TIERS = 50;
const MONEY = /^\d{1,10}(\.\d{1,2})?$/;
const GRAMS = /^\d{1,9}$/;

export interface TierRow {
    /** Stable React key; never sent. */
    key: string;
    /** Typed limit; ignored on the last row ("and above"). */
    up_to: string;
    charge: string;
}

export interface ShippingRuleForm {
    basis: ShippingBasis;
    tiers: TierRow[];
    /** Blank = no free-delivery limit. */
    free_above: string;
    /** Blank = no COD charge. */
    cod_charge: string;
    /** Blank = none. */
    tax_class_id: string;
}

export type ShippingProblemCode =
    | 'tierCharge'
    | 'tierUpTo'
    | 'tierOrder'
    | 'tooManyTiers'
    | 'freeAbove'
    | 'codCharge'
    | 'taxClassRequired';

export interface ShippingProblem {
    code: ShippingProblemCode;
    /** The tier row (0-based) the problem is on. */
    row?: number;
}

let rowSeq = 0;
export const newTierRow = (up_to = '', charge = ''): TierRow => ({ key: `tier-${++rowSeq}`, up_to, charge });

const text = (value: number | null | undefined) => (value === null || value === undefined ? '' : String(value));

export function formOf(rule: ShippingRule | null | undefined): ShippingRuleForm {
    if (!rule || !rule.id || !rule.basis) {
        return { basis: 'FLAT', tiers: [newTierRow()], free_above: '', cod_charge: '', tax_class_id: '' };
    }
    const sorted = [...rule.tiers].sort((a, b) =>
        a.up_to === null ? 1 : b.up_to === null ? -1 : a.up_to - b.up_to
    );
    return {
        basis: rule.basis,
        tiers: (sorted.length > 0 ? sorted : [{ up_to: null, charge: 0 }]).map((tier) =>
            newTierRow(text(tier.up_to), text(tier.charge))
        ),
        free_above: text(rule.free_above),
        cod_charge: rule.cod_charge && rule.cod_charge > 0 ? text(rule.cod_charge) : '',
        tax_class_id: rule.tax_class_id ?? '',
    };
}

/** Switching basis: FLAT keeps one row (the first charge); a tiered basis starts with two rows. */
export function withBasis(form: ShippingRuleForm, basis: ShippingBasis): ShippingRuleForm {
    if (basis === form.basis) return form;
    if (basis === 'FLAT') {
        return { ...form, basis, tiers: [newTierRow('', form.tiers[0]?.charge ?? '')] };
    }
    const rows = form.basis === 'FLAT' ? [newTierRow('', form.tiers[0]?.charge ?? ''), newTierRow()] : form.tiers;
    // The limits mean something else (rupees or grams): clear them.
    return { ...form, basis, tiers: rows.map((row) => ({ ...row, up_to: '' })) };
}

const money = (value: string): number | null => {
    const v = value.trim();
    return MONEY.test(v) ? Number(v) : null;
};

const limit = (basis: ShippingBasis, value: string): number | null => {
    const v = value.trim();
    if (basis === 'WEIGHT') return GRAMS.test(v) && Number(v) > 0 ? Number(v) : null;
    const amount = money(v);
    return amount !== null && amount > 0 ? amount : null;
};

/** The tiers as the server stores them, or null when a row is not valid. */
function tiersOf(form: ShippingRuleForm): ShippingTier[] | null {
    const rows = form.basis === 'FLAT' ? form.tiers.slice(0, 1) : form.tiers;
    const out: ShippingTier[] = [];
    for (let i = 0; i < rows.length; i++) {
        const charge = money(rows[i]!.charge);
        if (charge === null) return null;
        const last = i === rows.length - 1;
        const upTo = last ? null : limit(form.basis, rows[i]!.up_to);
        if (!last && upTo === null) return null;
        out.push({ up_to: upTo, charge });
    }
    return out;
}

export function isCharged(form: ShippingRuleForm): boolean {
    const rows = form.basis === 'FLAT' ? form.tiers.slice(0, 1) : form.tiers;
    return rows.some((row) => (money(row.charge) ?? 0) > 0) || (money(form.cod_charge) ?? 0) > 0;
}

/**
 * Problems that block Save. `taxMode` is the shop's tax mode; in REGULAR a rule that charges
 * anything needs a tax class (unknown mode: the server decides).
 */
export function shippingProblems(form: ShippingRuleForm, taxMode: string | null | undefined): ShippingProblem[] {
    const problems: ShippingProblem[] = [];
    const rows = form.basis === 'FLAT' ? form.tiers.slice(0, 1) : form.tiers;
    if (rows.length === 0) problems.push({ code: 'tierCharge', row: 0 });
    if (rows.length > MAX_TIERS) problems.push({ code: 'tooManyTiers' });
    let previous: number | null = null;
    rows.forEach((row, i) => {
        if (money(row.charge) === null) problems.push({ code: 'tierCharge', row: i });
        if (i === rows.length - 1) return;
        const upTo = limit(form.basis, row.up_to);
        if (upTo === null) {
            problems.push({ code: 'tierUpTo', row: i });
            return;
        }
        if (previous !== null && upTo <= previous) problems.push({ code: 'tierOrder', row: i });
        previous = upTo;
    });
    if (form.free_above.trim() !== '' && money(form.free_above) === null) problems.push({ code: 'freeAbove' });
    if (form.cod_charge.trim() !== '' && money(form.cod_charge) === null) problems.push({ code: 'codCharge' });
    if (taxMode === 'REGULAR' && isCharged(form) && form.tax_class_id.trim() === '') {
        problems.push({ code: 'taxClassRequired' });
    }
    return problems;
}

/** The PUT body; call only when there are no problems. */
export function shippingRuleBody(form: ShippingRuleForm, replacesId: string | null): ShippingRuleSave {
    return {
        basis: form.basis,
        tiers: tiersOf(form) ?? [],
        free_above: form.free_above.trim() === '' ? null : money(form.free_above),
        cod_charge: form.cod_charge.trim() === '' ? null : money(form.cod_charge),
        tax_class_id: form.tax_class_id.trim() === '' ? null : form.tax_class_id.trim(),
        replaces_id: replacesId,
    };
}

/** Whether saving would change the stored rule (always true when none is stored). */
export function shippingChanged(rule: ShippingRule | null | undefined, form: ShippingRuleForm): boolean {
    if (!rule || !rule.id) return true;
    const stored = shippingRuleBody(formOf(rule), rule.id);
    const next = shippingRuleBody(form, rule.id);
    return JSON.stringify({ ...stored, cod_charge: stored.cod_charge ?? 0 }) !==
        JSON.stringify({ ...next, cod_charge: next.cod_charge ?? 0 });
}

export interface ExampleQuote {
    /** The tier's charge. */
    base: number;
    /** What the shopper pays. */
    charge: number;
    free: boolean;
}

/**
 * What a cart of `goods` rupees and `weightGrams` grams would pay for delivery, with the same
 * arithmetic as the server; null while the form has a problem in its tiers.
 */
export function exampleQuote(form: ShippingRuleForm, goods: number, weightGrams = 0): ExampleQuote | null {
    const tiers = tiersOf(form);
    if (!tiers || tiers.length === 0) return null;
    const measure = form.basis === 'FLAT' ? 0 : form.basis === 'ORDER_VALUE' ? goods : Math.max(0, weightGrams);
    const sorted = [...tiers].sort((a, b) => (a.up_to === null ? 1 : b.up_to === null ? -1 : a.up_to - b.up_to));
    const tier = sorted.find((item) => item.up_to === null || measure <= item.up_to) ?? sorted[sorted.length - 1]!;
    const freeAbove = form.free_above.trim() === '' ? null : money(form.free_above);
    const free = freeAbove !== null && goods >= freeAbove;
    return { base: tier.charge, charge: free ? 0 : tier.charge, free: free && tier.charge > 0 };
}

/**
 * Rows (0-based) of an order-value rule that can never charge because every cart they cover
 * already gets free delivery: a row whose lower end (the previous row's limit) is at or above
 * the free limit. Other bases measure weight, so nothing is said.
 */
export function unreachableTiers(form: ShippingRuleForm): number[] {
    if (form.basis !== 'ORDER_VALUE') return [];
    const freeAbove = form.free_above.trim() === '' ? null : money(form.free_above);
    if (freeAbove === null) return [];
    const out: number[] = [];
    for (let i = 1; i < form.tiers.length; i++) {
        const lower = limit('ORDER_VALUE', form.tiers[i - 1]!.up_to);
        if (lower !== null && lower >= freeAbove) out.push(i);
    }
    return out;
}
