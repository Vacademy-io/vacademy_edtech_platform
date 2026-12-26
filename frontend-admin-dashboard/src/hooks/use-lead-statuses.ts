/**
 * useLeadStatuses — table-backed lead pipeline statuses (replaces the customStatuses
 * that used to live in the LEAD_SETTING JSON).
 *
 * Reads/writes the per-institute status catalog via the lead-status CRUD endpoints so
 * statuses are queryable/reportable, and exposes a reconcile helper for the settings UI.
 */
import { useMemo } from 'react';
import { useQuery } from '@tanstack/react-query';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { BASE_URL } from '@/constants/urls';

// authenticatedAxiosInstance has no baseURL and there's no Vite dev proxy for
// /admin-core-service, so the endpoint must include the backend host or it hits
// the frontend origin and returns no statuses.
// authenticatedAxiosInstance has no baseURL, so endpoints must include the backend host.
const BASE = `${BASE_URL}/admin-core-service/v1/lead-status`;

export interface LeadStatus {
    id: string;
    institute_id?: string;
    status_key: string;
    label: string;
    color: string;
    display_order: number;
    is_default: boolean;
    is_active: boolean;
    /** Offered in the Lead Status filter dropdowns. Independent of is_active. Absent = shown. */
    show_in_filter?: boolean;
    /** System default (New/Converted/Lost) — editable but not deletable. */
    is_system: boolean;
    /** The stage this status sits under; null/absent for a stage or a standalone status. */
    parent_id?: string | null;
    /** Own key for a top-level status, the parent's key for a sub-status. Absent on old payloads. */
    group_key?: string;
    /** Manual status changes must pick a sub-status of this stage. */
    require_child?: boolean;
    /** Ask the user to confirm before a lead is moved into or out of this status. */
    warn_on_change?: boolean;
}

/** Draft row used by the editor before it's persisted (no id yet for new rows). */
export interface LeadStatusDraft {
    id?: string;
    status_key?: string;
    label: string;
    color: string;
    display_order: number;
    is_default: boolean;
    show_in_filter?: boolean;
    is_system?: boolean;
    /**
     * Stage of this row. On update: undefined = unchanged, '' = move to top level, an id = move
     * under that stage. A new row may reference a stage that is itself new via `parent_draft_ref`.
     */
    parent_id?: string | null;
    /** Editor-only: a new sub-status under a stage that has no id yet (the stage's `draft_ref`). */
    parent_draft_ref?: string;
    /** Editor-only stable ref for a new row, so new children can point at it before it is saved. */
    draft_ref?: string;
    require_child?: boolean;
    warn_on_change?: boolean;
}

/** A status with its sub-statuses, for grouped pickers, settings and report rollups. */
export interface LeadStatusNode {
    status: LeadStatus;
    children: LeadStatus[];
}

/** The status's stage key (its own key when top-level or on payloads from before the hierarchy). */
export function groupKeyOf(status: Pick<LeadStatus, 'status_key' | 'group_key'>): string {
    return status.group_key || status.status_key;
}

/**
 * Stages (and standalone statuses) with their sub-statuses, in display order. A sub-status whose
 * stage is missing from the list (e.g. filtered out) is shown as top-level so it never disappears.
 */
export function buildStatusTree(statuses: LeadStatus[]): LeadStatusNode[] {
    const byOrder = (a: LeadStatus, b: LeadStatus) =>
        (a.display_order ?? 0) - (b.display_order ?? 0) || a.label.localeCompare(b.label);
    const ids = new Set(statuses.map((s) => s.id));
    const children = new Map<string, LeadStatus[]>();
    const roots: LeadStatus[] = [];
    for (const s of statuses) {
        if (s.parent_id && ids.has(s.parent_id)) {
            const list = children.get(s.parent_id) ?? [];
            list.push(s);
            children.set(s.parent_id, list);
        } else {
            roots.push(s);
        }
    }
    return [...roots].sort(byOrder).map((status) => ({
        status,
        children: [...(children.get(status.id) ?? [])].sort(byOrder),
    }));
}

/** Whether any status in the list has a parent — lets UIs stay flat until an institute uses groups. */
export function hasHierarchy(statuses: LeadStatus[]): boolean {
    return statuses.some((s) => !!s.parent_id);
}

/** status_key → the stage row it rolls up into (itself for a top-level status). */
export function stageByKey(statuses: LeadStatus[]): Map<string, LeadStatus> {
    const byId = new Map(statuses.map((s) => [s.id, s]));
    const out = new Map<string, LeadStatus>();
    for (const s of statuses) {
        const parent = s.parent_id ? byId.get(s.parent_id) : undefined;
        out.set(s.status_key, parent ?? s);
    }
    return out;
}

/** "Lost › Fees too high" for a sub-status, the plain label otherwise. */
export function statusPathLabel(status: LeadStatus, statuses: LeadStatus[]): string {
    if (!status.parent_id) return status.label;
    const parent = statuses.find((s) => s.id === status.parent_id);
    return parent ? `${parent.label} › ${status.label}` : status.label;
}

/** One rolled-up report row: a stage with its total and the per-sub-status counts inside it. */
export interface StatusRollupRow<T> {
    /** The stage key, or the raw key when it is not in the catalog (legacy values, __NO_STATUS__). */
    key: string;
    label: string;
    color?: string;
    order: number;
    /** Sum over the stage itself and all its sub-statuses. */
    total: number;
    /** Leads sitting on the bare stage (rendered as "<Stage> (no sub-status)" when it has children). */
    direct: number;
    /** One entry per sub-status that has rows, in display order. */
    children: Array<{ key: string; label: string; color?: string; count: number; row: T }>;
    /** The original rows that rolled into this stage. */
    rows: T[];
}

/**
 * Rolls per-status report rows up into their stages. Reports always return LEAF counts (one row
 * per status_key) and this is the only place they are summed, so a stage is never counted twice.
 * Pass `includeInactive` statuses (useLeadStatuses({ includeInactive: true })) so leads parked on
 * a retired sub-status still land in their stage.
 */
export function rollUpByStage<T>(
    rows: T[],
    statuses: LeadStatus[],
    keyOf: (row: T) => string,
    countOf: (row: T) => number
): StatusRollupRow<T>[] {
    const stages = stageByKey(statuses);
    const byKey = new Map(statuses.map((s) => [s.status_key, s]));
    const out = new Map<string, StatusRollupRow<T>>();
    for (const row of rows) {
        const key = keyOf(row);
        const status = byKey.get(key);
        const stage = stages.get(key);
        const stageKey = stage?.status_key ?? key;
        let agg = out.get(stageKey);
        if (!agg) {
            agg = {
                key: stageKey,
                label: stage?.label ?? key,
                color: stage?.color,
                order: stage?.display_order ?? Number.MAX_SAFE_INTEGER,
                total: 0,
                direct: 0,
                children: [],
                rows: [],
            };
            out.set(stageKey, agg);
        }
        const n = countOf(row) || 0;
        agg.total += n;
        agg.rows.push(row);
        if (status && status.parent_id && stage && stage.id !== status.id) {
            agg.children.push({ key, label: status.label, color: status.color, count: n, row });
        } else {
            agg.direct += n;
        }
    }
    for (const agg of out.values()) {
        agg.children.sort(
            (a, b) =>
                (byKey.get(a.key)?.display_order ?? 0) - (byKey.get(b.key)?.display_order ?? 0)
        );
    }
    return [...out.values()].sort((a, b) => a.order - b.order);
}

export const LEAD_STATUSES_QUERY_KEY = ['lead-statuses'];

/**
 * Sentinel accepted by the leads-list `lead_status_id` filter (backend
 * LeadFilterDTO): matches leads with NO status at all — no lead_status_id and
 * no profile conversion_status to fall back on. Not a real catalog row; it can
 * be filtered on but never assigned to a lead.
 */
export const NO_STATUS_KEY = '__NO_STATUS__';

/**
 * Pass it to a query as `() => fetchLeadStatuses()`, never bare: react-query hands its own context
 * to the function, which would read as "include deleted statuses".
 */
export async function fetchLeadStatuses(includeInactive = false): Promise<LeadStatus[]> {
    const instituteId = getCurrentInstituteId();
    if (!instituteId) return [];
    try {
        const { data } = await authenticatedAxiosInstance.get(BASE, {
            params: includeInactive ? { instituteId, includeInactive: true } : { instituteId },
        });
        return Array.isArray(data) ? data : [];
    } catch {
        return [];
    }
}

const NO_STATUSES: LeadStatus[] = [];

/**
 * The institute's statuses in tree order (each stage followed by its sub-statuses).
 * `includeInactive` is for report rollups only: it also returns deleted rows so leads still on a
 * retired sub-status keep their stage. Pickers and filters must use the default (active only).
 */
export function useLeadStatuses(options?: { skip?: boolean; includeInactive?: boolean }): {
    statuses: LeadStatus[];
    filterStatuses: LeadStatus[];
    isLoading: boolean;
} {
    const includeInactive = !!options?.includeInactive;
    const { data, isLoading } = useQuery({
        queryKey: includeInactive
            ? [...LEAD_STATUSES_QUERY_KEY, 'with-inactive']
            : LEAD_STATUSES_QUERY_KEY,
        queryFn: () => fetchLeadStatuses(includeInactive),
        staleTime: 5 * 60 * 1000,
        gcTime: 10 * 60 * 1000,
        enabled: !options?.skip,
    });
    // Same array on every render until the data changes: callers sync state from these in
    // effects, and a fresh `[]` each render while loading made Lead Settings loop and freeze.
    const statuses = data ?? NO_STATUSES;
    // Statuses an institute chose to offer in the Lead Status FILTER. A status kept
    // out of here is still assignable and still renders on the leads carrying it —
    // only the filter list drops it. Undefined (pre-migration payloads) means shown.
    const filterStatuses = useMemo(
        () => statuses.filter((s) => s.show_in_filter !== false),
        [statuses]
    );
    return { statuses, filterStatuses, isLoading };
}

/** Editor-only fields that must never reach the API. */
function toApiPayload(s: LeadStatusDraft): LeadStatusDraft {
    // eslint-disable-next-line @typescript-eslint/no-unused-vars
    const { parent_draft_ref, draft_ref, ...rest } = s;
    return rest;
}

async function createLeadStatus(payload: LeadStatusDraft): Promise<LeadStatus> {
    const instituteId = getCurrentInstituteId();
    const { data } = await authenticatedAxiosInstance.post(BASE, toApiPayload(payload), {
        params: { instituteId },
    });
    return data;
}

async function updateLeadStatus(id: string, payload: LeadStatusDraft): Promise<void> {
    await authenticatedAxiosInstance.put(`${BASE}/${id}`, toApiPayload(payload));
}

/** Create one status (e.g. a sub-status added from a suggestion). */
export async function createLeadStatusRow(payload: LeadStatusDraft): Promise<LeadStatus> {
    return createLeadStatus(payload);
}

/**
 * Move a status under a stage (`parentId`) or back to top level (`null`). Leads and history are
 * untouched; reports regroup immediately. Moving into / out of Lost or Converted re-points the
 * profile status of people on it (server side).
 */
export async function moveLeadStatus(id: string, parentId: string | null): Promise<void> {
    await authenticatedAxiosInstance.put(`${BASE}/${id}`, { parent_id: parentId ?? '' });
}

/** A status with the number of active leads on it (for move / delete confirmations). */
export async function fetchLeadStatusUsage(id: string): Promise<LeadStatus & { lead_count: number }> {
    const { data } = await authenticatedAxiosInstance.get(`${BASE}/${id}/usage`);
    return data;
}

export interface LeadStatusStarterPack {
    code: string;
    title: string;
    description: string;
    labels: string[];
    /** Labels the institute does not have yet; 0 = already fully applied. */
    missing_count: number;
}

export async function fetchLeadStatusStarterPacks(): Promise<LeadStatusStarterPack[]> {
    const instituteId = getCurrentInstituteId();
    if (!instituteId) return [];
    const { data } = await authenticatedAxiosInstance.get(`${BASE}/starter-packs`, {
        params: { instituteId },
    });
    return Array.isArray(data) ? data : [];
}

/** Adds a starter pack; idempotent (existing statuses are skipped). */
export async function applyLeadStatusStarterPack(
    code: string
): Promise<{ code: string; created: number; skipped: number }> {
    const instituteId = getCurrentInstituteId();
    const { data } = await authenticatedAxiosInstance.post(
        `${BASE}/starter-packs/${encodeURIComponent(code)}`,
        null,
        { params: { instituteId } }
    );
    return data;
}

export interface LeadStatusGroupSuggestion {
    /** The shared stage label, e.g. "Not Interested". */
    stage_label: string;
    /** An existing top-level status with that label, or null when the stage must be created. */
    existing_stage_id: string | null;
    children: Array<{ id: string; label: string; suggested_label: string }>;
}

/** Statuses whose labels already encode a stage ("Not Interested - Fees"). Read-only. */
export async function fetchLeadStatusGroupSuggestions(): Promise<LeadStatusGroupSuggestion[]> {
    const instituteId = getCurrentInstituteId();
    if (!instituteId) return [];
    const { data } = await authenticatedAxiosInstance.get(`${BASE}/group-suggestions`, {
        params: { instituteId },
    });
    return Array.isArray(data) ? data : [];
}

/** Set a single lead's current status (manual change from the leads UI). */
export async function setLeadStatusForLead(
    audienceResponseId: string,
    statusId: string,
    source: 'MANUAL' | 'WORKFLOW' | 'AUTO' = 'MANUAL'
): Promise<void> {
    await authenticatedAxiosInstance.post(`${BASE}/lead/${audienceResponseId}`, null, {
        params: { statusId, source },
    });
}

/**
 * Reconcile an edited list against the server: create new rows and update changed
 * ones. Statuses are never deleted from the settings UI so historical
 * `audience_response.lead_status_id` values stay meaningful — the `original`
 * param is kept for API compatibility but no longer drives deletions.
 */
export async function saveLeadStatuses(
    _original: LeadStatus[],
    edited: LeadStatusDraft[]
): Promise<void> {
    // `edited` must be in TREE order (stage, its sub-statuses, next stage). display_order is
    // numbered over that order so it stays one global sequence: every consumer that compares
    // display_order across the whole catalog keeps working, and children sort inside their stage.
    const rows = edited.filter((s) => s.label.trim());
    const numbered = rows.map((s, idx) => ({ ...s, display_order: idx + 1 }));

    // Pass 1: top-level rows and sub-statuses of already-saved stages. New stages return their
    // ids, which pass 2 needs for sub-statuses created under them in the same save.
    const idByDraftRef = new Map<string, string>();
    const deferred: LeadStatusDraft[] = [];
    await Promise.all(
        numbered.map(async (s) => {
            if (!s.id && s.parent_draft_ref) {
                deferred.push(s);
                return;
            }
            if (s.id) {
                await updateLeadStatus(s.id, s);
                return;
            }
            const created = await createLeadStatus(s);
            if (s.draft_ref && created?.id) idByDraftRef.set(s.draft_ref, created.id);
        })
    );
    // Pass 2: new sub-statuses under stages created in pass 1.
    await Promise.all(
        deferred.map((s) => {
            const parentId = s.parent_draft_ref ? idByDraftRef.get(s.parent_draft_ref) : undefined;
            return createLeadStatus({ ...s, parent_id: parentId ?? null });
        })
    );
}

/**
 * Partial update of one status: only the fields given are changed (e.g. rename and move under a
 * stage in a single PUT when applying a group suggestion).
 */
export async function updateLeadStatusRow(
    id: string,
    payload: Partial<LeadStatusDraft>
): Promise<void> {
    await authenticatedAxiosInstance.put(`${BASE}/${id}`, toApiPayload(payload as LeadStatusDraft));
}
