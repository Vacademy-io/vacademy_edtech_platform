import { describe, expect, it } from 'vitest';
import { normalizeCounselorPerformance, normalizeLeadReportSummary } from './normalize-lead-reports';

const EMPTY_BODIES: unknown[] = [undefined, null, '', '<html>error</html>', [], {}];

describe('normalizeLeadReportSummary', () => {
    it('turns an empty or non-object body into an empty summary', () => {
        for (const body of EMPTY_BODIES) {
            const s = normalizeLeadReportSummary(body);
            expect(s.totals.total_leads).toBe(0);
            expect(s.totals.conversion_rate).toBeNull();
            expect(s.by_status).toEqual([]);
            expect(s.by_source).toEqual([]);
            expect(s.by_tier).toEqual([]);
            expect(s.trend_by_day).toEqual([]);
        }
    });

    it('keeps what the server sent and fills only the gaps', () => {
        const s = normalizeLeadReportSummary({
            from_date: '2026-11-01',
            totals: { total_leads: 412, conversion_rate: 15.3 },
            by_status: [{ status_key: 'NEW', label: 'New', color: null, count: 5 }],
            by_tier: 'not a list',
            excludes_converted: true,
        });
        expect(s.from_date).toBe('2026-11-01');
        expect(s.totals.total_leads).toBe(412);
        expect(s.totals.conversion_rate).toBe(15.3);
        expect(s.totals.converted_leads).toBe(0);
        expect(s.by_status).toHaveLength(1);
        expect(s.by_tier).toEqual([]);
        expect(s.excludes_converted).toBe(true);
    });
});

describe('normalizeCounselorPerformance', () => {
    it('turns an empty body into no rows and a zero summary', () => {
        for (const body of EMPTY_BODIES) {
            const p = normalizeCounselorPerformance(body);
            expect(p.rows).toEqual([]);
            expect(p.summary.total_counselors).toBe(0);
            expect(p.summary.avg_conversion_rate).toBeNull();
            expect(p.tat_hours).toBeNull();
        }
    });

    it('keeps the rows and the summary the server sent', () => {
        const p = normalizeCounselorPerformance({
            rows: [{ counselor_id: 'c1', counselor_name: 'Priya' }],
            summary: { total_counselors: 5 },
            tat_hours: 2,
        });
        expect(p.rows).toHaveLength(1);
        expect(p.summary.total_counselors).toBe(5);
        expect(p.summary.avg_response_minutes).toBeNull();
        expect(p.tat_hours).toBe(2);
    });
});
