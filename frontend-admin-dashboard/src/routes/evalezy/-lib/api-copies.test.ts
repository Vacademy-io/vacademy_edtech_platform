import { describe, expect, it } from 'vitest';
import { anyRunning, knownStatus, marksText, statusTone, type ApiCopy } from './api-copies';

const copy = (over: Partial<ApiCopy> = {}): ApiCopy => ({
    attempt_id: 'a',
    candidate_name: 'Janaki',
    roll_number: '20',
    external_id: 'NX0020',
    status: 'graded',
    pages: 8,
    marks: 23,
    max_marks: 40,
    needs_review: false,
    checked_copy_available: true,
    submitted_at: null,
    graded_at: null,
    error_message: null,
    source: 'API',
    ...over,
});

describe('api copies helpers', () => {
    it('tones a status', () => {
        expect(statusTone('graded')).toBe('SUCCESS');
        expect(statusTone('partially_graded')).toBe('WARNING');
        expect(statusTone('failed')).toBe('DANGER');
        expect(statusTone('grading')).toBe('INFO');
    });

    it('keeps polling only while something is running', () => {
        expect(anyRunning([copy(), copy({ status: 'failed' })])).toBe(false);
        expect(anyRunning([copy(), copy({ status: 'grading' })])).toBe(true);
    });

    it('formats marks, hiding them before the check', () => {
        expect(marksText(copy())).toEqual({ marks: '23', max: '40' });
        expect(marksText(copy({ marks: 7.456, max_marks: null }))).toEqual({
            marks: '7.46',
            max: null,
        });
        expect(marksText(copy({ marks: null }))).toBeNull();
    });

    it('falls back to a known label for a new status', () => {
        expect(knownStatus('graded')).toBe('graded');
        expect(knownStatus('something_new')).toBe('processing');
    });
});
