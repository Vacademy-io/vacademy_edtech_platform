import { createFileRoute } from '@tanstack/react-router';

/** A link can open the page on one batch or centre, e.g. /financial-management/student-fees?batch=<id>. */
export interface StudentFeesSearch {
    batch?: string;
    centre?: string;
}

const idOf = (value: unknown): string | undefined =>
    typeof value === 'string' && /^[A-Za-z0-9-]{1,64}$/.test(value) ? value : undefined;

export const Route = createFileRoute('/financial-management/student-fees/')({
    validateSearch: (search: Record<string, unknown>): StudentFeesSearch => ({
        batch: idOf(search.batch),
        centre: idOf(search.centre),
    }),
});
