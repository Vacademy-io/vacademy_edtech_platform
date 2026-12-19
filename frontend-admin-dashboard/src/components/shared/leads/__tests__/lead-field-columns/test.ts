import { describe, expect, it } from 'vitest';
import {
    buildLeadFieldColumns,
    hiddenLeadFieldColumns,
    leadFieldColumnValue,
} from '../../lead-field-columns';

const defs = [
    { id: 'n', name: 'Full Name' },
    { id: 'p', name: 'Phone Number' },
    { id: 'blood', name: 'Blood Group' },
    { id: 'roll', name: 'Roll Number' },
    { id: 'nick', name: 'Nickname' },
    { id: 'nick-form-copy', name: ' nickname ' },
];

describe('lead form-field columns', () => {
    it('skips identity fields and merges fields that share a name', () => {
        const columns = buildLeadFieldColumns(defs, []);
        expect(columns.map((c) => c.label)).toEqual(['Blood Group', 'Roll Number', 'Nickname']);
        expect(columns[2]!.fieldIds).toEqual(['nick', 'nick-form-copy']);
    });

    it('puts the institute defaults first, in configured order, and only ticks those', () => {
        const columns = buildLeadFieldColumns(defs, ['nick', 'roll']);
        expect(columns.map((c) => c.label)).toEqual(['Nickname', 'Roll Number', 'Blood Group']);
        expect(hiddenLeadFieldColumns(columns, {})).toEqual(['cf:blood group']);
    });

    it('keeps every field off when the institute configured none', () => {
        const columns = buildLeadFieldColumns(defs, []);
        expect(hiddenLeadFieldColumns(columns, {})).toHaveLength(columns.length);
    });

    it("lets the user's own choice win over the default", () => {
        const columns = buildLeadFieldColumns(defs, ['nick']);
        const hidden = hiddenLeadFieldColumns(columns, {
            'cf:nickname': false,
            'cf:roll number': true,
        });
        expect(hidden).toContain('cf:nickname');
        expect(hidden).not.toContain('cf:roll number');
    });

    it('reads the first filled id behind a column', () => {
        const [nick] = buildLeadFieldColumns(defs, ['nick']);
        expect(leadFieldColumnValue(nick!, { nick: '', 'nick-form-copy': 'Asha' })).toBe('Asha');
        expect(leadFieldColumnValue(nick!, undefined)).toBeNull();
    });
});
