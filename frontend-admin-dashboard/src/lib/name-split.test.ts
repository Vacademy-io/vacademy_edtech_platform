import { describe, expect, it } from 'vitest';
import { findNameFields } from './name-split';

describe('findNameFields', () => {
    const setting = { enabled: true, first_name_field_id: 'f1', last_name_field_id: 'l1' };

    it('picks the configured First Name over an older name field listed before it', () => {
        const fields = [
            { id: 'n0', fieldKey: 'name', fieldName: 'name' },
            { id: 'f1', fieldKey: 'full_name_inst_x', fieldName: 'First Name' },
            { id: 'l1', fieldKey: 'last_name_inst_x', fieldName: 'Last Name' },
        ];
        const { first, last } = findNameFields(fields, setting);
        expect(first?.id).toBe('f1');
        expect(last?.id).toBe('l1');
    });

    it('prefers a full_name key over a bare name key when no setting is given', () => {
        const fields = [
            { id: 'n0', fieldKey: 'name' },
            { id: 'f9', fieldKey: 'full_name_inst_x' },
        ];
        expect(findNameFields(fields).first?.id).toBe('f9');
    });
});
