import type { MeritRow } from '@/components/shared/applications/applications';

/**
 * The best people still without a decision, or waiting, up to the seats that are left. Nobody is
 * proposed where the seats are unknown or gone. Expects the rows best first.
 */
export function nextInLine(rows: MeritRow[], seats: number | null): string[] {
    if (seats === null || seats <= 0) return [];
    return rows
        .filter((r) => r.ready && (r.decision === 'PENDING' || r.decision === 'WAITLISTED'))
        .slice(0, seats)
        .map((r) => r.application_id);
}
