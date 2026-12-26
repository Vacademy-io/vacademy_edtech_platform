import type { InboxLead, InboxLeadEntry, InboxLeads } from '../-services/inbox-leads-api';

/** The entry to show first; the server puts it at the front. */
export const mainEntry = (lead: InboxLead | undefined): InboxLeadEntry | undefined =>
    lead?.entries?.[0];

/** The tier a person set on this lead, in whichever of its lists. */
export const markedTier = (lead: InboxLead | undefined): string | undefined =>
    lead?.entries?.find((e) => e.lead_tier)?.lead_tier;

/** Still to be sorted by whoever is looking. Someone else's lead is not theirs to mark. */
const needsMark = (lead: InboxLead | undefined): boolean =>
    !!lead && lead.state !== 'ASSIGNED_ELSEWHERE' && !markedTier(lead);

/** The next chat nobody has marked: below the open one first, then from the top. */
export function nextToMark(
    phones: string[],
    openPhone: string | null,
    leads: InboxLeads
): string | null {
    const at = openPhone ? phones.indexOf(openPhone) : -1;
    const order = [...phones.slice(at + 1), ...phones.slice(0, Math.max(at, 0))];
    return order.find((phone) => phone !== openPhone && needsMark(leads[phone])) ?? null;
}

/** The same leads with a new tier on every entry of one person (the tier belongs to them). */
export function withTier(leads: InboxLeads, userId: string, tier: string): InboxLeads {
    return Object.fromEntries(
        Object.entries(leads).map(([phone, lead]) => [
            phone,
            lead.entries?.some((e) => e.user_id === userId)
                ? {
                      ...lead,
                      entries: lead.entries.map((e) =>
                          e.user_id === userId ? { ...e, lead_tier: tier } : e
                      ),
                  }
                : lead,
        ])
    );
}
