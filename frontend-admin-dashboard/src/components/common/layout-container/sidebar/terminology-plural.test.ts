import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { StorageKey } from '@/constants/storage/storage';
import { getTerminologyPlural } from './utils';

// Node >= 25 ships its own global localStorage, undefined unless started with a file.
const store = new Map<string, string>();
const memoryStorage = {
    getItem: (key: string) => store.get(key) ?? null,
    setItem: (key: string, value: string) => void store.set(key, value),
    removeItem: (key: string) => void store.delete(key),
};
const original = globalThis.localStorage;

const setNaming = (customValue: string, customPluralValue?: string) =>
    memoryStorage.setItem(
        StorageKey.NAMING_SETTINGS,
        JSON.stringify([{ key: 'Subject', customValue, customPluralValue }])
    );

describe('plural of an institute term', () => {
    beforeEach(() => {
        store.clear();
        Object.defineProperty(globalThis, 'localStorage', {
            value: memoryStorage,
            configurable: true,
        });
    });
    afterEach(() => {
        Object.defineProperty(globalThis, 'localStorage', { value: original, configurable: true });
    });

    it('does not pluralise a term already saved as the plural system word', () => {
        setNaming('Subjects');
        expect(getTerminologyPlural('Subject', 'Subject')).toBe('Subjects');
    });

    it('still pluralises ordinary and renamed terms', () => {
        setNaming('Subject');
        expect(getTerminologyPlural('Subject', 'Subject')).toBe('Subjects');
        setNaming('Paper');
        expect(getTerminologyPlural('Subject', 'Subject')).toBe('Papers');
        setNaming('Class');
        expect(getTerminologyPlural('Subject', 'Subject')).toBe('Classes');
    });

    it('keeps a saved plural', () => {
        setNaming('Subjects', 'Learning Areas');
        expect(getTerminologyPlural('Subject', 'Subject')).toBe('Learning Areas');
    });
});
