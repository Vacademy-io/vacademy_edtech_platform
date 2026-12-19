import { describe, expect, it } from 'vitest';
import type { NamingSettingsType } from '@/routes/settings/-constants/terms';
import { suggestedWordChanges, withSuggestedWords } from './words';

const term = (key: string, systemValue: string, customValue = systemValue): NamingSettingsType => ({
    key,
    systemValue,
    customValue,
    systemPluralValue: `${systemValue}s`,
    customPluralValue: `${customValue}s`,
});

describe('suggested words', () => {
    it('suggests only for terms the institute has not renamed', () => {
        const settings = [
            term('Course', 'Course'),
            term('Session', 'Session', 'Term'),
            term('Batch', 'Batch'),
            term('Learner', 'Learner'),
        ];
        expect(
            suggestedWordChanges('SCHOOL', settings).map((w) => `${w.from}>${w.singular}`)
        ).toEqual(['Course>Class', 'Batch>Section', 'Learner>Student']);
    });

    it('fills them in and leaves everything else as it was', () => {
        const settings = [
            term('Course', 'Course'),
            term('Session', 'Session', 'Term'),
            term('Slide', 'Slide'),
        ];
        const result = withSuggestedWords('UNIVERSITY', settings);
        expect(result.changed).toBe(true);
        expect(result.settings.map((s) => [s.key, s.customValue, s.customPluralValue])).toEqual([
            ['Course', 'Programme', 'Programmes'],
            ['Session', 'Term', 'Terms'],
            ['Slide', 'Slide', 'Slides'],
        ]);
    });

    it('has nothing to do once the words are in place', () => {
        const settings = [term('Learner', 'Learner', 'Student')];
        expect(withSuggestedWords('COACHING', settings).changed).toBe(false);
    });

    it('copes with saved terms that have a value missing', () => {
        const broken = [
            { key: 'Course', systemValue: 'Course', customValue: null },
            { key: 'Learner', systemValue: null, customValue: null },
        ] as unknown as NamingSettingsType[];
        expect(suggestedWordChanges('SCHOOL', broken).map((w) => w.key)).toEqual(['Course']);
        expect(withSuggestedWords('SCHOOL', broken).changed).toBe(true);
    });
});
