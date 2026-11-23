/** A register's numbering that starts above 1 needs a reason, as on the series screen (the server asks too). */
import { describe, expect, it } from 'vitest';
import { type RegisterForm, registerFormProblem, startsAboveOne } from './RegisterDialog';

const form = (over: Partial<RegisterForm> = {}): RegisterForm => ({
    location_id: 'loc-1',
    code: 'C1',
    name: 'Front counter',
    invoice_prefix: 'C1',
    invoice_next_value: '',
    ...over,
});

describe('registerFormProblem', () => {
    it('a numbering from 1 (or no first number) needs no reason', () => {
        expect(registerFormProblem(form(), true)).toBeNull();
        expect(registerFormProblem(form({ invoice_next_value: '1' }), true)).toBeNull();
        expect(startsAboveOne(form({ invoice_next_value: '1' }))).toBe(false);
    });

    it('a numbering above 1 needs a reason of up to 200 characters', () => {
        expect(registerFormProblem(form({ invoice_next_value: '812' }), true)).toBe('reason');
        expect(registerFormProblem(form({ invoice_next_value: '812', invoice_reason: '  ' }), true)).toBe('reason');
        expect(registerFormProblem(form({ invoice_next_value: '812', invoice_reason: 'x'.repeat(201) }), true)).toBe(
            'reason'
        );
        expect(
            registerFormProblem(form({ invoice_next_value: '812', invoice_reason: 'Continuing the paper book' }), true)
        ).toBeNull();
    });

    it('editing a register asks for nothing about its numbering', () => {
        expect(registerFormProblem(form({ invoice_next_value: '812' }), false)).toBeNull();
    });
});
