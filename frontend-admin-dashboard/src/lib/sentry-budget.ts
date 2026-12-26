import type { ErrorEvent } from '@sentry/react';

/**
  * Caps how many error events one browser tab sends to Sentry, so a bug that
  * fires on every render, poll or request cannot spend the month's errors
  * quota (our Sentry plan has no per-project rate limits). Per tab, per clock
  * hour: at most PER_KIND_PER_HOUR events of one kind (same exception type +
  * message, or same message, ignoring ids, emails and numbers) and at most
  * TOTAL_PER_HOUR in all. The first copies still reach Sentry, so the issue
  * and its trend stay visible.
  */
export const PER_KIND_PER_HOUR = 5;
export const TOTAL_PER_HOUR = 30;
const HOUR_MS = 60 * 60 * 1000;

let windowStart = -1;
let total = 0;
const perKind = new Map<string, number>();

export function normalizeForBudget(text: string | undefined): string {
    return (text ?? '')
        .replace(/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/gi, '<id>')
        .replace(/[^\s@"'[\]]+@[^\s@"'[\]]+/g, '<email>')
        .replace(/\d+/g, '#')
        .slice(0, 160);
}

export function eventKind(event: ErrorEvent): string {
    const exc = event.exception?.values?.[event.exception.values.length - 1];
    if (exc) return `${exc.type ?? 'Error'}:${normalizeForBudget(exc.value)}`;
    return `msg:${normalizeForBudget(event.message)}`;
}

/** True when this event may be sent; call first in beforeSend, before any message is changed. */
export function withinSentryBudget(event: ErrorEvent, now = Date.now()): boolean {
    const window = Math.floor(now / HOUR_MS);
    if (window !== windowStart) {
        windowStart = window;
        total = 0;
        perKind.clear();
    }
    if (total >= TOTAL_PER_HOUR) return false;
    const kind = eventKind(event);
    const seen = (perKind.get(kind) ?? 0) + 1;
    perKind.set(kind, seen);
    if (seen > PER_KIND_PER_HOUR) return false;
    total += 1;
    return true;
}
