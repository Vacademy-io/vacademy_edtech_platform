import { describe, expect, it, vi } from 'vitest';

vi.mock('@/lib/auth/axiosInstance', () => ({ default: {} }));
vi.mock('@/constants/urls', () => ({ BASE_URL: '' }));

import { electivesOf, toggleElective, unfinishedGroup, type ElectiveGroup } from './electives';

const group = (id: string, choose_count: number, subject_ids: string[]): ElectiveGroup => ({
    id,
    name: id,
    choose_count,
    subject_ids,
    takers: {},
});
const language = group('language', 1, ['sanskrit', 'french', 'german']);
const options = group('options', 2, ['cs', 'pe', 'eco']);

describe('electives', () => {
    it('swaps the subject in a choose-one group', () => {
        expect(toggleElective(language, ['french', 'cs'], 'german')).toEqual(['cs', 'german']);
    });
    it('stops at the number a bigger group asks for, and always lets go', () => {
        expect(toggleElective(options, ['cs'], 'pe')).toEqual(['cs', 'pe']);
        expect(toggleElective(options, ['cs', 'pe'], 'eco')).toEqual(['cs', 'pe']);
        expect(toggleElective(options, ['cs', 'pe'], 'cs')).toEqual(['pe']);
    });
    it('treats an untouched group as undecided, and a half-filled one as unfinished', () => {
        expect(unfinishedGroup([language, options], [])).toBeNull();
        expect(unfinishedGroup([language, options], ['french'])).toBeNull();
        expect(unfinishedGroup([language, options], ['french', 'cs'])?.id).toBe('options');
        expect(unfinishedGroup([language, options], ['french', 'cs', 'pe'])).toBeNull();
    });
    it('drops choices that belong to another batch', () => {
        expect(electivesOf([language], ['french', 'cs', 'unknown'])).toEqual(['french']);
    });
});
