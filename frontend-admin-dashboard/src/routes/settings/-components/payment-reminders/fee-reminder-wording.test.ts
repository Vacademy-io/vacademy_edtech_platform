import { describe, expect, it } from 'vitest';
import { messagesToSave, sameWording } from './fee-reminder-wording';

const defaults = { BEFORE_SINGLE: 'Hello {{name}}', POPUP_DUE: 'Due today' };

describe('messagesToSave', () => {
    it('saves only wording that differs from the default', () => {
        expect(
            messagesToSave(
                { BEFORE_SINGLE: 'Hi {{name}}, please pay', POPUP_DUE: 'Due today' },
                defaults,
                {}
            )
        ).toEqual({ BEFORE_SINGLE: 'Hi {{name}}, please pay' });
    });

    it('drops empty text and text equal to the default (reset)', () => {
        expect(
            messagesToSave({ BEFORE_SINGLE: '  ', POPUP_DUE: 'Due today\r\n' }, defaults, {
                BEFORE_SINGLE: 'old',
                POPUP_DUE: 'old',
            })
        ).toEqual({});
    });

    it('keeps keys this screen does not know, and messages it did not show', () => {
        expect(
            messagesToSave({ POPUP_DUE: 'Due today' }, defaults, {
                SOMETHING_NEW: 'x',
                BEFORE_SINGLE: 'old',
                POPUP_DUE: 'old',
            })
        ).toEqual({ SOMETHING_NEW: 'x', BEFORE_SINGLE: 'old' });
    });

    it('treats line-ending and edge-space changes as the same wording', () => {
        expect(sameWording('a\r\nb ', 'a\nb')).toBe(true);
        expect(sameWording('a b', 'a  b')).toBe(false);
    });
});
