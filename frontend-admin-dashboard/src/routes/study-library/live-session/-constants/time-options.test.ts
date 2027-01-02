import { describe, expect, it } from 'vitest';
import { timeOptions } from './helper';

describe('weekly class start times', () => {
    it('offers every five minutes of the day', () => {
        expect(timeOptions).toHaveLength(288);
        expect(timeOptions[0]).toBe('00:00');
        expect(timeOptions[timeOptions.length - 1]).toBe('23:55');
    });

    it('covers school periods that do not start on a quarter hour', () => {
        for (const start of ['11:10', '12:10', '12:40', '12:50', '13:10', '13:40', '14:20']) {
            expect(timeOptions).toContain(start);
        }
    });
});
