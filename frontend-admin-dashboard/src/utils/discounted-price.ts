/**
 * A price worked out from a discount is stored and charged as it is, so it has to be a
 * clean amount: 99 less 10% is 89.10000000000001 in floating point. Rupees go to the
 * nearest whole rupee; other currencies keep two decimals.
 */
export const roundDiscountedPrice = (price: number, currency?: string): number =>
    currency?.toUpperCase() === 'INR' ? Math.round(price) : Math.round(price * 100) / 100;
