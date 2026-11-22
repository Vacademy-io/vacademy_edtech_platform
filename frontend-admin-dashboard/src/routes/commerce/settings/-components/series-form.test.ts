import { describe, expect, it } from 'vitest';
import {
    MAX_NUMBER_LENGTH,
    SERIES_PREFIX,
    emptySeriesForm,
    formForCase,
    sampleNumber,
    saleDocumentType,
    seriesProblems,
    seriesRequest,
    yearToken,
} from './series-form';

const YEAR = '2026-27';
const form = (patch: Partial<ReturnType<typeof emptySeriesForm>> = {}) => ({ ...emptySeriesForm('INVOICE'), prefix: 'TS', ...patch });

describe('series form', () => {
    it('takes the prefix rule of the server', () => {
        for (const ok of ['TS', 'A', 'INV/', 'CN-26', '9X']) expect(SERIES_PREFIX.test(ok)).toBe(true);
        for (const bad of ['', '/TS', '-A', 'ts', 'ABCDEFG', 'A B', 'A_B']) expect(SERIES_PREFIX.test(bad)).toBe(false);
        expect(seriesProblems(form({ prefix: '/TS' }), YEAR)).toContain('prefix');
    });

    it('shows the number the series will print', () => {
        expect(yearToken('2026-27')).toBe('2627');
        expect(yearToken('2026')).toBe('2026');
        expect(yearToken('26-27')).toBeNull();
        expect(sampleNumber('TS', YEAR, 1)).toBe('TS2627-00001');
        expect(sampleNumber('INV/', '2026', 812)).toBe('INV/2026-00812');
    });

    it('refuses a number longer than 16 characters', () => {
        // 6 + 4 + 1 + 5 = 16: the longest allowed.
        const longest = sampleNumber('ABCDEF', YEAR, 99_999);
        expect(longest?.length).toBe(MAX_NUMBER_LENGTH);
        expect(seriesProblems(form({ prefix: 'ABCDEF', start: '99999', reason: 'earlier numbering' }), YEAR)).toEqual([]);
        // A calendar year with a six-character prefix still fits; a sixth digit does not.
        expect(seriesProblems(form({ prefix: 'ABCDEF', start: '100000', reason: 'x' }), YEAR)).toContain('too_long');
    });

    it('needs a reason and the current year for a start above 1', () => {
        expect(seriesProblems(form({ start: '812' }), YEAR)).toEqual(['reason']);
        expect(seriesProblems(form({ start: '812', reason: 'continues the old book' }), YEAR)).toEqual([]);
        expect(seriesProblems(form({ start: '812', reason: 'x', financial_year: '2027-28' }), YEAR)).toEqual(['start_year']);
        expect(seriesProblems(form({ start: '0' }), YEAR)).toEqual(['start']);
        expect(seriesProblems(form({ start: '2', reason: 'x'.repeat(201) }), YEAR)).toEqual(['reason_length']);
    });

    it('checks the register and the GSTIN', () => {
        expect(seriesProblems(form({ register_id: 'reg-1' }), YEAR)).toContain('register_location');
        expect(seriesProblems(form({ register_id: 'reg-1', location_id: 'loc-1', channel: 'ONLINE' }), YEAR)).toContain(
            'register_channel'
        );
        expect(seriesProblems(form({ seller_gstin: '08ABC' }), YEAR)).toContain('seller_gstin');
        expect(seriesProblems(form({ seller_gstin: '08ABCDE1234F1Z5' }), YEAR)).toEqual([]);
    });

    it('sends only what was filled in, and the reason only with a start above 1', () => {
        expect(seriesRequest(form({ reason: 'ignored' }))).toEqual({
            kind: 'SYSTEM',
            document_type: 'INVOICE',
            prefix: 'TS',
            channel: 'ALL',
        });
        expect(
            seriesRequest(
                form({ location_id: 'loc-1', register_id: 'reg-1', channel: 'POS', start: '40', reason: ' old book ' })
            )
        ).toEqual({
            kind: 'SYSTEM',
            document_type: 'INVOICE',
            prefix: 'TS',
            channel: 'POS',
            location_id: 'loc-1',
            register_id: 'reg-1',
            next_value: 40,
            reason: 'old book',
        });
    });

    it('presets the dialog from a readiness row and the tax mode', () => {
        expect(saleDocumentType('REGULAR')).toBe('TAX_INVOICE');
        expect(saleDocumentType('COMPOSITION')).toBe('BILL_OF_SUPPLY');
        expect(saleDocumentType(null)).toBe('INVOICE');
        const preset = formForCase(
            { document_type: 'CREDIT_NOTE', channel: 'POS', location_id: 'loc-2', register_id: 'reg-1' },
            'INVOICE'
        );
        expect(preset).toMatchObject({ document_type: 'CREDIT_NOTE', channel: 'POS', location_id: 'loc-2', register_id: 'reg-1' });
        expect(formForCase({ document_type: 'ODD', channel: 'ONLINE', location_id: null, register_id: null }, 'TAX_INVOICE'))
            .toMatchObject({ document_type: 'TAX_INVOICE', channel: 'ONLINE', location_id: '' });
    });
});
