import { describe, expect, it } from 'vitest';
import { applyLinkScope, findChangedLinkSlot, type ScopedDay } from './linkScope';

const day = (name: string, links: string[], select = true): ScopedDay => ({
    day: name,
    isSelect: select,
    sessions: links.map((link, i) => ({ id: `${name}-${i}`, link })),
});

const original = [day('MONDAY', ['a', 'b']), day('TUESDAY', ['c'])];

describe('findChangedLinkSlot', () => {
    it('finds the slot whose link was edited', () => {
        const current = [day('MONDAY', ['a', 'NEW']), day('TUESDAY', ['c'])];
        expect(findChangedLinkSlot(current, original)).toEqual({ dayIndex: 0, sessionIndex: 1 });
    });

    it('returns null when no link changed, or a slot is new', () => {
        expect(findChangedLinkSlot(original, original)).toBeNull();
        const added = [day('MONDAY', ['a', 'b']), { ...day('TUESDAY', ['c']), sessions: [{ id: 'x', link: 'c' }, { link: 'new' }] }];
        expect(findChangedLinkSlot(added, original)).toBeNull();
    });

    it('treats a missing link and an empty link as the same', () => {
        const noLink: ScopedDay[] = [{ day: 'MONDAY', isSelect: true, sessions: [{ id: 'MONDAY-0' }] }];
        const emptyLink: ScopedDay[] = [day('MONDAY', [''])];
        expect(findChangedLinkSlot(noLink, emptyLink.map((d) => ({ ...d, sessions: [{ id: 'MONDAY-0', link: '' }] })))).toBeNull();
    });
});

describe('applyLinkScope', () => {
    const edited = [day('MONDAY', ['NEW', 'b']), day('TUESDAY', ['c'])];
    const slot = { dayIndex: 0, sessionIndex: 0 };

    it('"only this" and "this slot on upcoming dates" leave the other slots alone', () => {
        expect(applyLinkScope(edited, 'ONLY_THIS', slot)).toBe(edited);
        expect(applyLinkScope(edited, 'ALL_FUTURE', slot)).toBe(edited);
    });

    it('"all sessions" copies the edited link to every slot of that weekday only', () => {
        for (const scope of ['CURRENT_DAY_ALL_SESSIONS', 'ALL_FUTURE_ALL_SESSIONS'] as const) {
            const out = applyLinkScope(edited, scope, slot);
            expect(out[0]?.sessions.map((s) => s.link)).toEqual(['NEW', 'NEW']);
            expect(out[1]?.sessions.map((s) => s.link)).toEqual(['c']);
            expect(out[0]?.sessions.map((s) => s.id)).toEqual(['MONDAY-0', 'MONDAY-1']);
        }
    });

    it('does not change the input, and does nothing without a known slot', () => {
        applyLinkScope(edited, 'ALL_FUTURE_ALL_SESSIONS', slot);
        expect(edited[0]?.sessions.map((s) => s.link)).toEqual(['NEW', 'b']);
        expect(applyLinkScope(edited, 'ALL_FUTURE_ALL_SESSIONS', null)).toBe(edited);
    });
});
