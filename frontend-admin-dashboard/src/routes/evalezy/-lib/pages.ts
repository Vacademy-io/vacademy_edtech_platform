/**
 * Evalezy talks to customers in pages and copies. Billing is by the page (1 credit checks
 * 1 page); a "copy" is shown as 12 pages so people can picture what a plan covers.
 */
export const PAGES_PER_COPY = 12;

/** About how many 12-page copies a number of pages checks, rounded down so it never over-promises. */
export const copiesFor = (pages: number | null | undefined): number => {
    const n = Number(pages);
    if (!Number.isFinite(n) || n <= 0) return 0;
    const copies = Math.floor(n / PAGES_PER_COPY);
    if (copies >= 1000) return Math.floor(copies / 100) * 100;
    if (copies >= 100) return Math.floor(copies / 10) * 10;
    return copies;
};

export const formatCount = (value: number | null | undefined): string => {
    const n = Number(value);
    return (Number.isFinite(n) ? Math.floor(n) : 0).toLocaleString('en-IN');
};

/** Rupees, whole when whole: ₹25,000, ₹8,214.50. */
export const inr = (amount: number | null | undefined): string =>
    amount == null || !Number.isFinite(Number(amount))
        ? ''
        : new Intl.NumberFormat('en-IN', {
              style: 'currency',
              currency: 'INR',
              maximumFractionDigits: 2,
              minimumFractionDigits: 0,
          }).format(Number(amount));

/** A plan's price for one page, to the paisa: ₹0.71. Empty when the plan has no pages. */
export const perPagePrice = (
    priceInr: number | null | undefined,
    pages: number | null | undefined
): string => {
    const price = Number(priceInr);
    const count = Number(pages);
    if (!Number.isFinite(price) || !Number.isFinite(count) || count <= 0 || price <= 0) return '';
    return new Intl.NumberFormat('en-IN', {
        style: 'currency',
        currency: 'INR',
        maximumFractionDigits: 2,
        minimumFractionDigits: 2,
    }).format(price / count);
};
