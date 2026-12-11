import { describe, expect, it, vi } from 'vitest';

vi.mock('@/components/common/layout-container/sidebar/utils', () => ({
    getTerminology: (_key: string, fallback: string) => fallback,
    getTerminologyPlural: (_key: string, fallback: string) => `${fallback}s`,
}));

import { describeAudience, describeStart, toOptions, type FlowRuleOptions } from './flow-rules';

const t = ((key: string, vars?: Record<string, unknown>) =>
    vars ? `${key}:${Object.values(vars).join('|')}` : key) as never;

const options: FlowRuleOptions = {
    lists: {
        course_ids: [],
        level_ids: toOptions([
            { value: 'c10', label: 'Class 10' },
            { value: 'c9', label: 'Class 9' },
            { value: 'c9', label: 'Class 9' },
            { value: 'c11', label: 'Class 11' },
            { value: null, label: 'Nobody' },
        ]),
        session_ids: [],
        package_session_ids: [],
        sub_org_ids: [],
        audience_ids: [{ value: 'l1', label: 'Open day' }],
    },
    statuses: [{ value: 'ADMITTED', label: 'Admitted' }],
    isLoading: false,
};

describe('flow rules', () => {
    it('lists each option once, in reading order', () => {
        expect(options.lists.level_ids.map((o) => o.label)).toEqual([
            'Class 9',
            'Class 10',
            'Class 11',
        ]);
    });

    it('says nothing for a flow that is for everyone', () => {
        expect(describeAudience(null, options, t)).toEqual([]);
        expect(describeAudience({ course_ids: [] }, options, t)).toEqual([]);
    });

    it('names the first two and counts the rest', () => {
        expect(
            describeAudience(
                { learner_type: 'NEW', level_ids: ['c9', 'c10', 'c11'], audience_ids: ['l1'] },
                options,
                t
            )
        ).toEqual(['who.newOnly', 'Level: Class 9, Class 10 +1', 'who.leadList: Open day']);
    });

    it('still counts a level that was deleted', () => {
        expect(describeAudience({ level_ids: ['gone'] }, options, t)).toEqual([
            'Level: who.selectedCount:1',
        ]);
    });

    it('describes the start', () => {
        expect(describeStart(null, options, t)).toBe('when.manual');
        expect(describeStart({ on: 'ENROLLED' }, options, t)).toBe('when.events.ENROLLED:batch');
        expect(
            describeStart({ on: 'LEAD_STATUS_CHANGED', lead_status_keys: ['ADMITTED'] }, options, t)
        ).toBe('when.leadStatusIs:Admitted');
    });
});
