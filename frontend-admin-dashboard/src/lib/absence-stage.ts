/**
 * Absence follow-up stages: UL1, UL2 … (classes missed in a row without telling the institute)
 * and F1, F2 … (missed since the very first class). Pure helpers, shared by the badge, the
 * Absence follow-ups page and its tests.
 */

export type StageTone = 'ul1' | 'ul2' | 'ul4' | 'first';

/** { first: true, n: 2 } for "F2"; null for anything that is not a stage label. */
export function parseStage(stage: string | null | undefined): { first: boolean; n: number } | null {
    const m = /^(UL|F)(\d+)$/i.exec((stage ?? '').trim());
    if (!m) return null;
    return { first: m[1]!.toUpperCase() === 'F', n: Number(m[2]) };
}

/** UL1 amber, UL2/UL3 deeper amber, UL4+ red, F stages their own colour. */
export function stageTone(stage: string | null | undefined): StageTone {
    const p = parseStage(stage);
    if (!p) return 'ul1';
    if (p.first) return 'first';
    if (p.n >= 4) return 'ul4';
    if (p.n >= 2) return 'ul2';
    return 'ul1';
}

/** Higher = more urgent: F stages first (never attended), then UL by number. */
export function stageWeight(stage: string | null | undefined): number {
    const p = parseStage(stage);
    if (!p) return 0;
    return (p.first ? 100 : 0) + p.n;
}

export const STAGE_TONE_CLASSES: Record<StageTone, string> = {
    ul1: 'bg-warning-50 text-warning-700 ring-warning-200',
    ul2: 'bg-warning-100 text-warning-700 ring-warning-400',
    ul4: 'bg-danger-50 text-danger-600 ring-danger-200',
    first: 'bg-info-50 text-info-700 ring-info-200',
};
