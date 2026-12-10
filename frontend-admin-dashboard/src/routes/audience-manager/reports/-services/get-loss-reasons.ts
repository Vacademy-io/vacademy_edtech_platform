/**
 * GET /admin-core-service/v1/reports/loss-reasons — why leads landed in a stage (default Lost),
 * by the sub-status picked under it. Same scope params as /v1/reports/dispositions
 * (instituteId, fromDate, toDate, teamId, counsellorUserId, audienceId) plus groupBy + stageKey.
 * RBAC-scoped server-side; payload is snake_case.
 */
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BASE_URL } from '@/constants/urls';
import type { CrmReportParams } from './get-crm-reports';

// authenticatedAxiosInstance has no baseURL, so the endpoint must include the backend host.
const LOSS_REASONS_URL = `${BASE_URL}/admin-core-service/v1/reports/loss-reasons`;

export type LossReasonsGroupBy = 'NONE' | 'COUNSELLOR' | 'SOURCE' | 'AUDIENCE';

export interface LossReasonsParams extends CrmReportParams {
    groupBy: LossReasonsGroupBy;
    /** The stage whose sub-statuses are the reasons. Defaults to LOST server-side. */
    stageKey: string;
}

export interface LossReason {
    status_key: string;
    label: string;
    color: string | null;
    count: number;
}

export interface LossReasonBreakdownRow {
    dimension_id: string;
    dimension_label: string | null;
    /** A reason's status_key, or the stage key itself when no reason was given. */
    status_key: string;
    count: number;
}

export interface LossReasonsReport {
    stage_key: string;
    stage_label: string;
    group_by: LossReasonsGroupBy;
    /** Leads in the stage, reasons and no-reason together. */
    total: number;
    /** Leads on the bare stage (no reason picked). */
    no_reason: number;
    reasons: LossReason[];
    breakdown: LossReasonBreakdownRow[];
}

export const lossReasonsQueryKey = (p: LossReasonsParams) =>
    [
        'crm-reports-loss-reasons',
        p.instituteId,
        p.fromDate,
        p.toDate,
        p.teamId,
        p.counsellorUserId,
        p.audienceId,
        p.groupBy,
        p.stageKey,
    ] as const;

export async function fetchLossReasons(p: LossReasonsParams): Promise<LossReasonsReport> {
    const { data } = await authenticatedAxiosInstance.get(LOSS_REASONS_URL, {
        params: {
            instituteId: p.instituteId,
            fromDate: p.fromDate,
            toDate: p.toDate,
            teamId: p.teamId,
            counsellorUserId: p.counsellorUserId,
            audienceId: p.audienceId,
            groupBy: p.groupBy,
            stageKey: p.stageKey,
        },
    });
    return {
        stage_key: data?.stage_key ?? p.stageKey,
        stage_label: data?.stage_label ?? p.stageKey,
        group_by: data?.group_by ?? p.groupBy,
        total: Number(data?.total) || 0,
        no_reason: Number(data?.no_reason) || 0,
        reasons: Array.isArray(data?.reasons) ? data.reasons : [],
        breakdown: Array.isArray(data?.breakdown) ? data.breakdown : [],
    };
}
