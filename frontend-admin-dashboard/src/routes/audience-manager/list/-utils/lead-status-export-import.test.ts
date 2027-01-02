import { describe, expect, it } from 'vitest';
import type { TFunction } from 'i18next';
import type { LeadStatus } from '@/hooks/use-lead-statuses';
import { exportStatusCells } from '@/components/shared/leads/lead-status-tree';
import { buildStatusResolver, detectStageHeader, resolveStatus } from './lead-bulk-import-utils';

const status = (id: string, status_key: string, label: string, parent_id?: string): LeadStatus => ({
    id,
    status_key,
    label,
    parent_id,
    color: '#000', // design-lint-ignore: test data
    display_order: 1,
    is_default: status_key === 'LEAD',
    is_active: true,
    is_system: false,
});

// Two stages with a sub-status of the same name.
const statuses = [
    status('new', 'LEAD', 'New'),
    status('cb', 'CALL_BACK', 'Call back'),
    status('cb-o', 'CALL_BACK_OTHER', 'Other', 'cb'),
    status('lost', 'LOST', 'Lost'),
    status('lost-f', 'LOST_FEES', 'Fees too high', 'lost'),
    status('lost-o', 'LOST_OTHER', 'Other', 'lost'),
];
const t = ((key: string, o?: Record<string, unknown>) =>
    `${key}:${o?.options ?? ''}`) as unknown as TFunction;

describe('lead status in exports', () => {
    it('names the stage beside the sub-status', () => {
        expect(exportStatusCells({ lead_status: 'Other', lead_stage: 'Lost' }, statuses)).toEqual({
            status: 'Other',
            stage: 'Lost',
        });
    });

    it('prints a new lead by name, not by its internal key', () => {
        expect(exportStatusCells({ lead_status: 'LEAD', lead_stage: 'LEAD' }, statuses)).toEqual({
            status: 'New',
            stage: 'New',
        });
    });

    it('never guesses a stage for a shared name when the server sends none', () => {
        expect(exportStatusCells({ lead_status: 'Fees too high' }, statuses).stage).toBe('Lost');
        expect(exportStatusCells({ lead_status: 'Other' }, statuses).stage).toBe('');
    });
});

describe('lead status in imports', () => {
    const resolver = buildStatusResolver(statuses);

    it('reads back what the export wrote', () => {
        expect(detectStageHeader(['Name', 'Lead Status', 'Lead stage'])).toBe('Lead stage');
        for (const s of statuses) {
            const stage = statuses.find((p) => p.id === s.parent_id)?.label ?? s.label;
            expect(resolveStatus(s.label, resolver, t, stage)).toEqual({
                leadStatusKey: s.status_key,
            });
        }
    });

    it('accepts "Stage > Sub-status" in the status cell', () => {
        expect(resolveStatus('lost > other', resolver, t)).toEqual({ leadStatusKey: 'LOST_OTHER' });
        expect(resolveStatus('Call back › Other', resolver, t)).toEqual({
            leadStatusKey: 'CALL_BACK_OTHER',
        });
    });

    it('refuses a shared name without its stage, listing the choices', () => {
        const result = resolveStatus('Other', resolver, t);
        expect(result.leadStatusKey).toBeUndefined();
        expect(result.error).toContain('Call back > Other, Lost > Other');
    });

    it('still takes plain labels and fills blanks with the default', () => {
        expect(resolveStatus('Fees too high', resolver, t)).toEqual({ leadStatusKey: 'LOST_FEES' });
        expect(resolveStatus('', resolver, t)).toEqual({ leadStatusKey: 'LEAD' });
    });
});
