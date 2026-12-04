/**
 * Dropdown label for a batch nobody named. Such batches share their level (or course) name, so
 * the position and the creation date are what tell them apart.
 */
export function unnamedBatchLabel(
    baseName: string,
    position: number,
    createdAt?: string | number | null,
    locale?: string
): string {
    const label = `${baseName} (${position})`;
    const created = createdAt ? new Date(createdAt) : null;
    if (!created || Number.isNaN(created.getTime())) return label;
    const date = new Intl.DateTimeFormat(locale, {
        day: 'numeric',
        month: 'short',
        year: 'numeric',
    }).format(created);
    return `${label} · ${date}`;
}
