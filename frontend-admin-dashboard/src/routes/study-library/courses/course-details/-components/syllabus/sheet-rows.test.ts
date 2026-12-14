import { describe, expect, it } from 'vitest';
import {
    asAliases,
    missingColumns,
    rowsOf,
    START_DATE_COLUMNS,
    SYLLABUS_COLUMNS,
    templateCsv,
} from './sheet-rows';

describe('syllabus sheet rows', () => {
    it('maps columns by header name in any order and drops blank rows', () => {
        const cells = [
            ['Portion', 'Unit path', 'LEVEL', 'Length (weeks)'],
            ['Tatta adavu 1-4', 'Trimester 1 > Month 1 > Weeks 1-2', 'Adya', '2'],
            ['', '', '', ''],
            ['Natta adavu', 'Trimester 1 > Month 1 > Weeks 1-2', 'Adya', ''],
        ];
        expect(rowsOf(cells, asAliases(SYLLABUS_COLUMNS))).toEqual([
            { level: 'Adya', path: 'Trimester 1 > Month 1 > Weeks 1-2', length: '2', portion: 'Tatta adavu 1-4' },
            { level: 'Adya', path: 'Trimester 1 > Month 1 > Weeks 1-2', length: '', portion: 'Natta adavu' },
        ]);
    });

    it('names the required columns a sheet lacks', () => {
        const cells = [['Batch', 'End date']];
        expect(missingColumns(cells, asAliases(START_DATE_COLUMNS), ['batch', 'start_date'])).toEqual([
            'start_date',
        ]);
    });

    it('reads start-date headers with underscores', () => {
        const cells = [
            ['batch_name', 'start_date', 'week_offset'],
            ['TU11AM-TH11AM', '2026-01-01', '48'],
        ];
        expect(rowsOf(cells, asAliases(START_DATE_COLUMNS))).toEqual([
            { batch: 'TU11AM-TH11AM', start_date: '2026-01-01', end_date: '', week_offset: '48' },
        ]);
    });

    it('quotes template cells that need it', () => {
        expect(templateCsv(['a', 'b'], [['x, y', 'say "hi"']])).toBe('a,b\n"x, y","say ""hi"""');
    });
});
