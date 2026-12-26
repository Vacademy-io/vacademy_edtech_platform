/**
 * Editor model for the grouped Lead Statuses settings: a list of stages, each with its
 * sub-statuses. Kept as a tree so reordering stays inside a group by construction, and flattened
 * to drafts in TREE order for saveLeadStatuses.
 */
import { buildStatusTree, type LeadStatus, type LeadStatusDraft } from '@/hooks/use-lead-statuses';

/** A draft plus a stable editor id (the status id once saved, a local ref before that). */
export interface EditorRow extends LeadStatusDraft {
    uid: string;
}

export interface EditorNode {
    row: EditorRow;
    children: EditorRow[];
}

/** Stage keys whose sub-statuses count as closed outcomes. */
export const LOST_KEY = 'LOST';
export const NEW_KEY = 'LEAD';
export const CONVERTED_KEY = 'CONVERTED';

let seq = 0;
export function newUid(): string {
    seq += 1;
    return `draft-${Date.now().toString(36)}-${seq}`;
}

function toRow(s: LeadStatus): EditorRow {
    return {
        uid: s.id,
        id: s.id,
        status_key: s.status_key,
        label: s.label,
        color: s.color,
        display_order: s.display_order,
        is_default: s.is_default,
        show_in_filter: s.show_in_filter !== false,
        is_system: s.is_system,
        require_child: !!s.require_child,
        warn_on_change: !!s.warn_on_change,
    };
}

export function treeFromStatuses(statuses: LeadStatus[]): EditorNode[] {
    return buildStatusTree(statuses).map((n) => ({
        row: toRow(n.status),
        children: n.children.map(toRow),
    }));
}

/** Drops the editor-only uid; the hook strips draft refs itself. */
function strip(row: EditorRow): LeadStatusDraft {
    // eslint-disable-next-line @typescript-eslint/no-unused-vars
    const { uid, ...rest } = row;
    return rest;
}

/**
 * Drafts in tree order (stage, its sub-statuses, next stage). Saved rows never carry parent_id
 * here: moving a saved status goes through the confirm dialog and the move endpoint, so a plain
 * save must leave every saved parent untouched.
 */
export function draftsFromTree(tree: EditorNode[]): LeadStatusDraft[] {
    const out: LeadStatusDraft[] = [];
    for (const node of tree) {
        const stage = node.row;
        out.push({
            ...strip(stage),
            parent_id: undefined,
            draft_ref: stage.id ? undefined : stage.uid,
            require_child: node.children.length > 0 ? !!stage.require_child : false,
        });
        for (const child of node.children) {
            const base: LeadStatusDraft = { ...strip(child), require_child: undefined };
            if (child.id) {
                out.push({ ...base, parent_id: undefined });
            } else if (stage.id) {
                out.push({ ...base, parent_id: stage.id });
            } else {
                out.push({ ...base, parent_id: undefined, parent_draft_ref: stage.uid });
            }
        }
    }
    return out;
}

/** The server's own words for a refused request, if it gave any. */
export function serverMessage(error: unknown): string | null {
    const data = (error as { response?: { data?: { ex?: string; message?: string } } })?.response
        ?.data;
    const msg = data?.ex ?? data?.message;
    return typeof msg === 'string' && msg.trim() ? msg : null;
}
