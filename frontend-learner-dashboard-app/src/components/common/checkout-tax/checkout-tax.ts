/**
 * Tax added on top of a course price at checkout, for an institute that turned it on
 * (admin Settings > Invoice > "Add tax at checkout", INVOICE_SETTING.addTaxAtCheckout).
 *
 * The server decides what is charged. This only shows the learner the same sum before paying,
 * so it mirrors the server: the total is the net price plus the summed rate, to the paisa,
 * and the last component takes the rounding remainder so the lines add up to the total.
 */
export interface TaxComponent {
    label: string;
    /** Percent, e.g. 9. */
    rate: number;
}

export interface CheckoutTax {
    components: TaxComponent[];
}

export const NO_CHECKOUT_TAX: CheckoutTax = { components: [] };

export interface TaxBreakup {
    net: number;
    lines: { label: string; rate: number; amount: number }[];
    total: number;
}

const round2 = (value: number): number => Math.round((value + Number.EPSILON) * 100) / 100;

/** The tax setting out of the institute settings JSON, or none when it is off or has no rate. */
export const readCheckoutTax = (settings: unknown): CheckoutTax => {
    const data = (settings as { setting?: Record<string, { data?: Record<string, unknown> }> } | null)
        ?.setting?.INVOICE_SETTING?.data;
    if (!data || data.addTaxAtCheckout !== true) return NO_CHECKOUT_TAX;
    const raw = (data.country as { taxComponents?: unknown } | undefined)?.taxComponents;
    if (!Array.isArray(raw)) return NO_CHECKOUT_TAX;
    const components: TaxComponent[] = [];
    for (const item of raw) {
        const label = typeof item?.label === 'string' ? item.label.trim() : '';
        const rate = Number(item?.rate);
        if (label && Number.isFinite(rate) && rate > 0) components.push({ label, rate });
    }
    return { components };
};

/** What to show for paying {@code net} (the price after any discount). Null when no tax applies. */
export const taxBreakup = (net: number, tax: CheckoutTax): TaxBreakup | null => {
    if (!(net > 0) || tax.components.length === 0) return null;
    const totalRate = tax.components.reduce((sum, c) => sum + c.rate, 0);
    const total = round2(net * (1 + totalRate / 100));
    const taxAmount = round2(total - net);
    let allocated = 0;
    const lines = tax.components.map((c, i) => {
        const amount =
            i === tax.components.length - 1 ? round2(taxAmount - allocated) : round2((net * c.rate) / 100);
        allocated += amount;
        return { label: c.label, rate: c.rate, amount };
    });
    return { net, lines, total };
};
