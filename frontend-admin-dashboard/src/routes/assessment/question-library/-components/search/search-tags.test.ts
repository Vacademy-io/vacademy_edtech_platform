import { describe, expect, it } from 'vitest';
import { isPicked, tagsOfTopic, withoutPhrase, withoutTag, withTag } from './search-tags';

describe('search tags', () => {
    it('takes a typed tag off by taking its words out', () => {
        expect(withoutPhrase('electricity Class 10 video', 'class 10')).toBe('electricity video');
        expect(withoutPhrase('class 10', 'class 10')).toBe('');
        expect(withoutPhrase('heart', 'class 10')).toBe('heart');
    });

    it('knows a tag whether it was clicked or typed', () => {
        const typed = [{ group: 'CLASS' as const, value: '10', phrase: 'class 10' }];
        expect(isPicked('CLASS', '10', {}, typed)).toBe(true);
        expect(isPicked('CLASS', '9', {}, typed)).toBe(false);
        const tags = withTag({}, 'SUBJECT', 'Science');
        expect(isPicked('SUBJECT', 'science', tags)).toBe(true);
        expect(withoutTag(tags, 'SUBJECT', 'SCIENCE')).toEqual({ SUBJECT: [] });
    });

    it('narrows to one chapter', () => {
        const topic = { id: 't', name: 'Electricity', counts: {} };
        expect(tagsOfTopic({ ...topic, path: 'NCERT › Class 10 › Science › Electricity' })).toEqual(
            { BOARD: ['NCERT'], CLASS: ['10'], TOPIC: ['Electricity'] }
        );
        expect(tagsOfTopic({ ...topic, path: 'STEM › Physics › Electricity' })).toEqual({
            BOARD: ['STEM'],
            TOPIC: ['Electricity'],
        });
    });
});
