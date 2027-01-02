/**
 * The syllabus editor's working copy. Each unit keeps its server id (null when new); portions are
 * edited as one line each and get their ids back on save: first by identical text, then by position,
 * so fixing a typo keeps a portion's taught marks while reordering lines does not swap them.
 */
import type { PortionNode, UnitNode } from '@/services/syllabus-tracking';

export interface EditUnit {
    key: string;
    id: string | null;
    title: string;
    length: string;
    children: EditUnit[];
    portionsText: string;
    /** The portions as loaded, for matching ids back on save. */
    original: PortionNode[];
}

let seq = 0;
export const newKey = () => `u${++seq}`;

export const toEdit = (units: UnitNode[]): EditUnit[] =>
    units.map((u) => ({
        key: newKey(),
        id: u.id,
        title: u.title,
        length: u.length == null ? '' : String(u.length),
        children: toEdit(u.children ?? []),
        portionsText: (u.portions ?? []).map((p) => p.text).join('\n'),
        original: u.portions ?? [],
    }));

export const blankUnit = (title = ''): EditUnit => ({
    key: newKey(),
    id: null,
    title,
    length: '1',
    children: [],
    portionsText: '',
    original: [],
});

/** Lines → portions, reusing ids by identical text first, then by position. */
export function matchPortions(text: string, original: PortionNode[]): PortionNode[] {
    const lines = text
        .split('\n')
        .map((l) => l.trim())
        .filter(Boolean);
    const free = original.filter((p) => p.id);
    const used = new Set<string>();
    const out: PortionNode[] = lines.map((line) => {
        const same = free.find((p) => p.text.trim() === line && p.id && !used.has(p.id));
        if (same?.id) {
            used.add(same.id);
            return { id: same.id, text: line };
        }
        return { id: null, text: line };
    });
    out.forEach((p, i) => {
        if (p.id) return;
        const atIndex = free[i];
        if (atIndex?.id && !used.has(atIndex.id) && !lines.includes(atIndex.text.trim())) {
            used.add(atIndex.id);
            p.id = atIndex.id;
        }
    });
    return out;
}

export const toSave = (units: EditUnit[]): UnitNode[] =>
    units.map((u) => {
        const leaf = u.children.length === 0;
        const n = Number(u.length);
        return {
            id: u.id,
            title: u.title.trim(),
            length: leaf ? (Number.isFinite(n) && n >= 1 ? Math.round(n) : 1) : null,
            children: toSave(u.children),
            portions: leaf ? matchPortions(u.portionsText, u.original) : [],
        };
    });

/** Portions that were marked taught somewhere and are no longer listed (they will be archived). */
export function droppedTaught(before: UnitNode[], after: UnitNode[]): string[] {
    const kept = new Set<string>();
    const walk = (us: UnitNode[], f: (p: PortionNode) => void) =>
        us.forEach((u) => {
            u.portions.forEach(f);
            walk(u.children, f);
        });
    walk(after, (p) => p.id && kept.add(p.id));
    const out: string[] = [];
    walk(before, (p) => {
        if (p.id && !kept.has(p.id) && (p.taught_batches ?? 0) > 0) out.push(p.text);
    });
    return out;
}

/** The first problem that would stop a save, or null. */
export function treeProblem(units: EditUnit[], depth = 1): string | null {
    for (const u of units) {
        if (!u.title.trim()) return 'Every unit needs a name';
        if (depth > 3) return 'A syllabus has at most 3 levels of units';
        if (u.children.length === 0) {
            const n = Number(u.length);
            if (!Number.isInteger(n) || n < 1 || n > 520) return `"${u.title}" needs a length from 1 to 520`;
        }
        const inner = treeProblem(u.children, depth + 1);
        if (inner) return inner;
    }
    return null;
}

/** Immutable updates by key. */
export function updateUnit(units: EditUnit[], key: string, f: (u: EditUnit) => EditUnit): EditUnit[] {
    return units.map((u) => (u.key === key ? f(u) : { ...u, children: updateUnit(u.children, key, f) }));
}

export function removeUnit(units: EditUnit[], key: string): EditUnit[] {
    return units.filter((u) => u.key !== key).map((u) => ({ ...u, children: removeUnit(u.children, key) }));
}

export function moveUnit(units: EditUnit[], key: string, by: -1 | 1): EditUnit[] {
    const i = units.findIndex((u) => u.key === key);
    if (i >= 0) {
        const j = i + by;
        if (j < 0 || j >= units.length) return units;
        const next = [...units];
        const a = next[i] as EditUnit;
        next[i] = next[j] as EditUnit;
        next[j] = a;
        return next;
    }
    return units.map((u) => ({ ...u, children: moveUnit(u.children, key, by) }));
}

export const countLeaves = (units: EditUnit[]): { leaves: number; portions: number; length: number } =>
    units.reduce(
        (acc, u) => {
            if (u.children.length === 0) {
                const lines = u.portionsText.split('\n').filter((l) => l.trim()).length;
                acc.leaves += 1;
                acc.portions += Math.max(1, lines);
                acc.length += Number(u.length) || 1;
            } else {
                const c = countLeaves(u.children);
                acc.leaves += c.leaves;
                acc.portions += c.portions;
                acc.length += c.length;
            }
            return acc;
        },
        { leaves: 0, portions: 0, length: 0 }
    );
