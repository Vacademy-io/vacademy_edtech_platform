/**
 * 'YYYY-MM-DD' for an <input type="date">, in local time. toISOString() gives the UTC date,
 * which east of UTC (India is UTC+5:30) turns local midnight into the previous day.
 */
export function toDateInputValue(d: Date): string {
    const pad = (n: number) => String(n).padStart(2, '0');
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
}
