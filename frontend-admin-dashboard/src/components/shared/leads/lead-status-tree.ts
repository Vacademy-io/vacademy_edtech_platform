/**
 * Shared helpers that turn the flat lead-status catalog into the grouped (stage > sub-status)
 * shape every picker and filter renders. Without a hierarchy each helper returns the list as-is,
 * so institutes that never group statuses see exactly the flat UI they had before.
 */
import {
    buildStatusTree,
    hasHierarchy,
    type LeadStatus,
} from '@/hooks/use-lead-statuses';
import type { MultiSelectOption } from './multi-select-filter';

/** Native <option> text can't be padded with CSS: sub-statuses are indented with no-break spaces. */
export const STATUS_OPTION_INDENT = String.fromCharCode(160).repeat(4);

export interface GroupedStatusRow {
    status: LeadStatus;
    /** 0 = stage or standalone status, 1 = sub-status under {@link parent}. */
    depth: 0 | 1;
    parent?: LeadStatus;
    /** A stage that requires a reason: render it as a non-clickable header for manual picks. */
    headerOnly: boolean;
    /** Number of sub-statuses under this row (0 for a sub-status). */
    childCount: number;
}

/**
 * Rows for a grouped picker. `allowHeaderOnly` = automation pickers, where a stage that requires
 * a reason is still a valid target (the require-child rule only applies to manual changes).
 */
export function groupedStatusRows(
    statuses: LeadStatus[],
    options?: { allowHeaderOnly?: boolean }
): GroupedStatusRow[] {
    if (!hasHierarchy(statuses)) {
        return statuses.map((status) => ({
            status,
            depth: 0,
            headerOnly: false,
            childCount: 0,
        }));
    }
    const rows: GroupedStatusRow[] = [];
    for (const node of buildStatusTree(statuses)) {
        rows.push({
            status: node.status,
            depth: 0,
            headerOnly:
                !options?.allowHeaderOnly &&
                !!node.status.require_child &&
                node.children.length > 0,
            childCount: node.children.length,
        });
        for (const child of node.children) {
            rows.push({
                status: child,
                depth: 1,
                parent: node.status,
                headerOnly: false,
                childCount: 0,
            });
        }
    }
    return rows;
}

/** Whether a manual pick of this status would be refused (stage that needs a reason). */
export function requiresChildPick(status: LeadStatus, statuses: LeadStatus[]): boolean {
    return !!status.require_child && statuses.some((s) => s.parent_id === status.id);
}

/**
 * Status and stage as an export prints them. Kept as two cells so a spreadsheet can group by
 * stage, and so "Other" says whether it is a loss reason or a call-back reason. A lead with no
 * status of its own comes back with the raw profile key ("LEAD"), which is shown by its name.
 */
export function exportStatusCells(
    lead: { lead_status?: string | null; lead_stage?: string | null },
    statuses: LeadStatus[]
): { status: string; stage: string } {
    const name = (value?: string | null) =>
        statuses.find((s) => s.status_key === value)?.label ?? value ?? '';
    const status = name(lead.lead_status);
    if (lead.lead_stage) return { status, stage: name(lead.lead_stage) };
    // A server that does not send the stage yet: only a label used once can be placed safely.
    const matches = statuses.filter((s) => s.label === status);
    const only = matches.length === 1 ? matches[0] : undefined;
    const parent = only?.parent_id ? statuses.find((s) => s.id === only.parent_id) : undefined;
    return { status, stage: parent?.label ?? (only ? status : '') };
}

/** Active sub-statuses of a stage, in display order. */
export function childStatusesOf(stage: LeadStatus, statuses: LeadStatus[]): LeadStatus[] {
    return statuses
        .filter((s) => s.parent_id === stage.id)
        .sort((a, b) => (a.display_order ?? 0) - (b.display_order ?? 0));
}

/**
 * Options for a status FILTER (MultiSelectFilter). Sub-statuses carry `parent` so ticking a
 * stage shows its children as included — the server expands a stage key to its sub-statuses,
 * so only the stage key is ever sent. A sub-status whose stage is hidden from the filter
 * shows as a standalone option.
 */
export function leadStatusFilterOptions(statuses: LeadStatus[]): MultiSelectOption[] {
    return groupedStatusRows(statuses, { allowHeaderOnly: true }).map((row) => ({
        value: row.status.status_key,
        label: row.status.label,
        parent: row.parent?.status_key,
    }));
}
