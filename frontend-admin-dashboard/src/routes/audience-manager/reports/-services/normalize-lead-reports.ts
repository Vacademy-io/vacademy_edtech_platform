/**
 * Make a Reports response safe to read. The tabs read `summary.totals.*`,
 * `summary.by_status.length`, `performance.summary.total_counselors` and so on directly, so an
 * empty or partial body (an error page, an older backend) crashed the whole Reports Center
 * ("System Crashed"). Missing parts come back empty: zero counts, null rates, empty lists.
 */
import type { CounselorPerformance, LeadReportSummary, LeadReportTotals } from './get-lead-reports';

const list = <T>(v: unknown): T[] => (Array.isArray(v) ? (v as T[]) : []);
const record = (v: unknown): Record<string, unknown> =>
    v && typeof v === 'object' && !Array.isArray(v) ? (v as Record<string, unknown>) : {};

const EMPTY_TOTALS: LeadReportTotals = {
    total_leads: 0,
    converted_leads: 0,
    lost_leads: 0,
    active_leads: 0,
    conversion_rate: null,
    responded_leads: null,
    avg_response_minutes: null,
    tat_met_count: null,
    tat_met_rate: null,
    overdue_leads: 0,
};

export function normalizeLeadReportSummary(data: unknown): LeadReportSummary {
    const d = record(data) as Partial<LeadReportSummary>;
    return {
        ...d,
        from_date: d.from_date ?? '',
        to_date: d.to_date ?? '',
        totals: { ...EMPTY_TOTALS, ...(record(d.totals) as Partial<LeadReportTotals>) },
        by_status: list(d.by_status),
        by_source: list(d.by_source),
        by_tier: list(d.by_tier),
        trend_by_day: list(d.trend_by_day),
    };
}

export function normalizeCounselorPerformance(data: unknown): CounselorPerformance {
    const d = record(data) as Partial<CounselorPerformance>;
    return {
        ...d,
        from_date: d.from_date ?? '',
        to_date: d.to_date ?? '',
        tat_hours: d.tat_hours ?? null,
        rows: list(d.rows),
        summary: {
            total_counselors: 0,
            avg_response_minutes: null,
            avg_conversion_rate: null,
            ...(record(d.summary) as Partial<CounselorPerformance['summary']>),
        },
    };
}
