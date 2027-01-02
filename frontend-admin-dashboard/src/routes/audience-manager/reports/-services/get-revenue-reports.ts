/**
 * Data layer for the Reports Center money tabs:
 *
 *   GET /admin-core-service/v1/reports/revenue           (Revenue tab)
 *   GET /admin-core-service/v1/reports/cohort-analysis   (Cohort tab)
 *   GET /admin-core-service/v1/reports/revenue-forecast  (Forecast tab)
 *
 * Revenue counts only PAID payments from CONVERTED leads ("revenue comes after the lead is
 * converted"), attributed to the lead's source/counsellor. Same instituteId + optional
 * fromDate/toDate (yyyy-MM-dd, institute TZ) + teamId/counsellorUserId narrowing as the rest of the
 * suite; every endpoint is RBAC-scoped server-side. All payloads are snake_case.
 */
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BASE_URL } from '@/constants/urls';
import type { CrmReportParams } from './get-crm-reports';

const REVENUE_URL = `${BASE_URL}/admin-core-service/v1/reports/revenue`;
const COHORT_URL = `${BASE_URL}/admin-core-service/v1/reports/cohort-analysis`;
const FORECAST_URL = `${BASE_URL}/admin-core-service/v1/reports/revenue-forecast`;

function toRequestParams(p: CrmReportParams) {
    return {
        instituteId: p.instituteId,
        fromDate: p.fromDate,
        toDate: p.toDate,
        teamId: p.teamId,
        counsellorUserId: p.counsellorUserId,
    };
}

const paramsKey = (p: CrmReportParams) =>
    [p.instituteId, p.fromDate, p.toDate, p.teamId, p.counsellorUserId] as const;

// ── GET /v1/reports/revenue ────────────────────────────────────────────

export interface RevenueTotals {
    revenue: number;
    paying_leads: number;
    payments: number;
    avg_deal_value: number | null;
}

export interface RevenueSourceRow {
    source_type: string;
    revenue: number;
    paying_leads: number;
    payments: number;
    avg_deal_value: number | null;
}

export interface RevenueCounsellorRow {
    user_id: string;
    name: string | null;
    revenue: number;
    paying_leads: number;
    payments: number;
    avg_deal_value: number | null;
}

export interface RevenueDayPoint {
    date: string;
    revenue: number;
    payments: number;
}

export interface RevenueReport {
    currency: string;
    totals: RevenueTotals | null;
    by_source: RevenueSourceRow[];
    by_counsellor: RevenueCounsellorRow[];
    trend: RevenueDayPoint[];
}

export const revenueQueryKey = (p: CrmReportParams) =>
    ['crm-reports-revenue', ...paramsKey(p)] as const;

export async function fetchRevenue(p: CrmReportParams): Promise<RevenueReport> {
    const { data } = await authenticatedAxiosInstance.get(REVENUE_URL, {
        params: toRequestParams(p),
    });
    return {
        currency: data?.currency ?? 'INR',
        totals: data?.totals ?? null,
        by_source: Array.isArray(data?.by_source) ? data.by_source : [],
        by_counsellor: Array.isArray(data?.by_counsellor) ? data.by_counsellor : [],
        trend: Array.isArray(data?.trend) ? data.trend : [],
    };
}

// ── GET /v1/reports/revenue/payments ───────────────────────────────────

/** One payment behind a Collected number (same rows the Revenue tab sums). */
export interface RevenuePaymentRow {
    payment_id: string;
    user_id: string;
    student_name: string | null;
    phone: string | null;
    /** yyyy-MM-dd — the day the payment counts on. */
    payment_date: string;
    /** yyyy-MM-dd — the day it was entered. */
    entered_on: string | null;
    amount: number;
    payment_mode: string | null;
    payment_sub_mode: string | null;
    payment_reference: string | null;
    receipt_number: string | null;
    courses: string | null;
    source_type: string | null;
    counsellor_id: string | null;
    counsellor_name: string | null;
}

export interface RevenuePayments {
    currency: string;
    total: number;
    count: number;
    truncated: boolean;
    payments: RevenuePaymentRow[];
}

export const revenuePaymentsQueryKey = (p: CrmReportParams) =>
    ['crm-reports-revenue-payments', ...paramsKey(p)] as const;

/** Pass the clicked counsellor as counsellorUserId to list exactly that row's payments. */
export async function fetchRevenuePayments(p: CrmReportParams): Promise<RevenuePayments> {
    const { data } = await authenticatedAxiosInstance.get(`${REVENUE_URL}/payments`, {
        params: toRequestParams(p),
    });
    return {
        currency: data?.currency ?? 'INR',
        total: data?.total ?? 0,
        count: data?.count ?? 0,
        truncated: !!data?.truncated,
        payments: Array.isArray(data?.payments) ? data.payments : [],
    };
}

// ── GET /v1/reports/revenue/collections ────────────────────────────────

/** Money received from one branch's students into one account. */
export interface CollectionRow {
    /** Value of the report's custom field (e.g. Branch); null when the student has none. */
    field_value: string | null;
    mode: string | null;
    /** Account picked under the payment mode; null when none was. */
    account: string | null;
    amount: number;
    payments: number;
    students: number;
}

export interface CollectionReport {
    currency: string;
    field_name: string | null;
    rows: CollectionRow[];
}

export const collectionsQueryKey = (p: CrmReportParams) =>
    ['crm-reports-collections', ...paramsKey(p)] as const;

/** Every paid payment in the range, also of students who never had an enquiry. */
export async function fetchCollections(p: CrmReportParams): Promise<CollectionReport> {
    const { data } = await authenticatedAxiosInstance.get(`${REVENUE_URL}/collections`, {
        params: toRequestParams(p),
    });
    return {
        currency: data?.currency ?? 'INR',
        field_name: data?.field_name ?? null,
        rows: Array.isArray(data?.rows) ? data.rows : [],
    };
}

// ── GET /v1/reports/cohort-analysis ────────────────────────────────────

export interface CohortRow {
    cohort: string; // yyyy-MM
    leads: number;
    converted: number;
    conversion_rate: number | null;
    revenue: number;
    avg_deal_value: number | null;
    revenue_per_lead: number | null;
    median_days_to_convert: number | null;
}

export interface CohortAnalysisReport {
    currency: string;
    cohorts: CohortRow[];
}

export const cohortQueryKey = (p: CrmReportParams) =>
    ['crm-reports-cohort', ...paramsKey(p)] as const;

export async function fetchCohortAnalysis(p: CrmReportParams): Promise<CohortAnalysisReport> {
    const { data } = await authenticatedAxiosInstance.get(COHORT_URL, {
        params: toRequestParams(p),
    });
    return {
        currency: data?.currency ?? 'INR',
        cohorts: Array.isArray(data?.cohorts) ? data.cohorts : [],
    };
}

// ── GET /v1/reports/revenue-forecast ───────────────────────────────────

export interface ForecastAssumptions {
    trailing_days: number;
    trailing_revenue: number;
    avg_daily_revenue: number;
    trailing_leads: number;
    trailing_conversions: number;
    historical_conversion_rate: number | null;
    avg_deal_value: number | null;
    open_pipeline_leads: number;
}

export interface ForecastHorizon {
    days: number;
    run_rate_revenue: number;
    pipeline_revenue: number;
    blended_revenue: number;
}

export interface RevenueForecast {
    currency: string;
    assumptions: ForecastAssumptions | null;
    horizons: ForecastHorizon[];
}

export const forecastQueryKey = (p: CrmReportParams) =>
    ['crm-reports-forecast', ...paramsKey(p)] as const;

export async function fetchRevenueForecast(p: CrmReportParams): Promise<RevenueForecast> {
    const { data } = await authenticatedAxiosInstance.get(FORECAST_URL, {
        params: toRequestParams(p),
    });
    return {
        currency: data?.currency ?? 'INR',
        assumptions: data?.assumptions ?? null,
        horizons: Array.isArray(data?.horizons) ? data.horizons : [],
    };
}
