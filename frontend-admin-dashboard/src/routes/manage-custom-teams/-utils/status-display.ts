import type { StatusTone } from '@/components/design-system/status-chips';

/**
 * Generic status display helpers for the Manage-VLEs / registration surfaces.
 * Both the label and the colour are DERIVED from the raw enum value — nothing is
 * hardcoded per status — so new backend statuses render sensibly with no changes here.
 */

/** Title-case a backend enum value for display: PENDING_PAYMENT -> "Pending Payment". */
export const humanizeStatus = (value?: string | null): string =>
    value
        ? value
              .split(/[_\s]+/)
              .filter(Boolean)
              .map((w) => w.charAt(0).toUpperCase() + w.slice(1).toLowerCase())
              .join(' ')
        : '';

/**
 * The status a sub-org row shows: its admin's plan status when there is one, otherwise the
 * sub-org's own status. A sub-org set up without a ROOT_ADMIN has no plan at all, yet the
 * sub-org itself is still ACTIVE — showing that beats a blank cell. Null only when neither
 * is known (the list's "No plan" bucket).
 *
 * The sub-org's own status wins whenever it is not ACTIVE: a deactivated sub-org must read
 * Inactive even while its admin's plan is still ACTIVE.
 */
export const subOrgDisplayStatus = (row: {
    plan_status?: string | null;
    status?: string | null;
}): string | null => {
    const own = row.status?.trim() || null;
    if (own && own.toUpperCase() !== 'ACTIVE') return own;
    return row.plan_status || own;
};

/**
 * The tone of any status, read from its words, so a new status is coloured without a list
 * to maintain.
 */
export const statusTone = (value?: string | null): StatusTone => {
    const v = (value || '').toUpperCase();
    // Negatives are checked FIRST on purpose: e.g. "INACTIVE" contains the substring
    // "ACTIVE", so the success rule must not get to claim it.
    if (/FAIL|EXPIR|CANCEL|TERMINAT|DENIED|REJECT|INACTIVE|DISABLED|ERROR/.test(v)) {
        return 'danger';
    }
    if (/COMPLETED|ACTIVE|VERIFIED|SUCCESS|APPROVED|PAID|ENABLED/.test(v)) return 'success';
    if (/PENDING|PROCESS|REVIEW|WAIT|PARTIAL/.test(v)) return 'warning';
    return 'neutral';
};
