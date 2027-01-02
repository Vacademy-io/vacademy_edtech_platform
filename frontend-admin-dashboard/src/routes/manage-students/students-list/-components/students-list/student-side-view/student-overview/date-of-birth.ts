/** A stored date of birth (ISO date, ISO date-time or epoch millis) as a date input's value. */
export const toDateInputValue = (raw: unknown): string => {
    if (raw === null || raw === undefined || raw === '') return '';
    if (typeof raw === 'string' && /^\d{4}-\d{2}-\d{2}/.test(raw)) return raw.slice(0, 10);
    const date = new Date(raw as string | number);
    return Number.isNaN(date.getTime()) ? '' : date.toISOString().slice(0, 10);
};
