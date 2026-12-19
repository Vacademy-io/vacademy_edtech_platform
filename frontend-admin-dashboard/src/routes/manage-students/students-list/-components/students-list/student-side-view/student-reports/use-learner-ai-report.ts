import { useEffect, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
    getStudentReportFull,
    getStudentReports,
    initiateStudentAnalysis,
} from '@/services/student-analysis';
import type { V2ReportData } from '@/types/student-analysis';

const PENDING_KEY = 'student_analysis_processes';

/** The "Check status" button of the Reports tab picks up runs left behind from here. */
const rememberRun = (processId: string) => {
    let stored: string[] = [];
    try {
        stored = JSON.parse(sessionStorage.getItem(PENDING_KEY) || '[]');
    } catch {
        // Unreadable entry: start over.
    }
    sessionStorage.setItem(PENDING_KEY, JSON.stringify([...stored, processId]));
};

export interface LearnerAiScope {
    userId: string;
    instituteId: string;
    /** The picked batch; none means all of the learner batches. */
    batchId?: string;
    range: { start: string; end: string } | null;
}

export type LearnerAiStatus = 'LOADING' | 'NONE' | 'RUNNING' | 'FAILED' | 'NO_TEXT' | 'READY';

/**
 * The AI report of one learner, batch and dates. One that already exists is reused at no cost,
 * else the latest one of the same batch for other dates. A new one only starts from {@code run},
 * which uses AI credits.
 */
export const useLearnerAiReport = (
    { userId, instituteId, batchId, range }: LearnerAiScope,
    enabled: boolean,
    onFinished?: () => void
) => {
    const queryClient = useQueryClient();
    const scope = [userId, batchId ?? '', range?.start ?? '', range?.end ?? ''].join('|');
    const [started, setStarted] = useState<{ scope: string; processId: string } | null>(null);
    const startedId = started?.scope === scope ? started.processId : undefined;

    const existing = useQuery({
        queryKey: ['LEARNER_AI_REPORTS', userId],
        queryFn: () => getStudentReports(userId, instituteId, 0, 50),
        enabled: enabled && !!userId && !!range,
        staleTime: 60_000,
    });
    const match = existing.data?.reports.find(
        (r) =>
            r.report_version === 'v2' &&
            r.institute_id === instituteId &&
            r.start_date_iso === range?.start &&
            r.end_date_iso === range?.end &&
            (r.batch_id ?? '') === (batchId ?? '')
    );
    const latest = existing.data?.reports.find(
        (r) =>
            r.report_version === 'v2' &&
            r.institute_id === instituteId &&
            (r.batch_id ?? '') === (batchId ?? '')
    );
    // None for these dates: the latest one is used, and its own dates are shown and printed.
    const processId = startedId ?? match?.process_id ?? latest?.process_id;
    const usesEarlier = !startedId && !match && !!latest;
    const [failedScope, setFailedScope] = useState<string | null>(null);
    const runFailed = failedScope === scope;

    const report = useQuery({
        queryKey: ['LEARNER_AI_REPORT', processId],
        queryFn: () => getStudentReportFull(processId ?? ''),
        enabled: !!processId && (enabled || !!startedId),
        staleTime: 5 * 60_000,
        refetchInterval: (query) => {
            const status = query.state.data?.status;
            return status === 'COMPLETED' || status === 'FAILED' ? false : 5000;
        },
    });

    const finished =
        !!startedId && (report.data?.status === 'COMPLETED' || report.data?.status === 'FAILED');
    useEffect(() => {
        if (!finished) return;
        if (report.data?.status === 'FAILED') {
            // Back to the analysis that was there before this run.
            setFailedScope(scope);
            setStarted(null);
        }
        queryClient.invalidateQueries({ queryKey: ['LEARNER_AI_REPORTS', userId] });
        onFinished?.();
        // eslint-disable-next-line react-hooks/exhaustive-deps -- once per finished run
    }, [finished, startedId]);

    const start = useMutation({
        mutationFn: async () => {
            if (!range) throw new Error('No dates picked');
            const response = await initiateStudentAnalysis(
                {
                    user_id: userId,
                    start_date_iso: range.start,
                    end_date_iso: range.end,
                    report_version: 'v2',
                    // The admin reviews it in the popup first, so the learner is not told.
                    send_email: false,
                    notify_learner: false,
                    ...(batchId ? { batch_id: batchId, package_session_id: batchId } : {}),
                },
                instituteId
            );
            if (!response.process_id) throw new Error(response.message);
            return { scope, processId: response.process_id };
        },
        onMutate: () => setFailedScope(null),
        onError: () => setFailedScope(scope),
        onSuccess: (run) => {
            rememberRun(run.processId);
            setStarted(run);
        },
    });

    const data =
        report.data?.status === 'COMPLETED'
            ? (report.data.comprehensive_report as unknown as V2ReportData | null)
            : null;
    // Without credits, or when the AI fails, the backend fills the text in by rule. Only the
    // one-line headline is never filled in, so it tells whether the AI wrote this report.
    const written = !!data?.overview?.one_line?.trim();

    let status: LearnerAiStatus;
    if (start.isPending) status = 'RUNNING';
    else if (!processId && existing.isLoading) status = 'LOADING';
    else if (written) status = 'READY';
    else if (startedId && !data) status = 'RUNNING';
    else if (processId && !data && !report.isError && report.data?.status !== 'FAILED')
        status = 'LOADING';
    else if (runFailed) status = 'FAILED';
    // An earlier analysis that cannot be used is the same as none.
    else if (!processId || usesEarlier) status = 'NONE';
    else status = data ? 'NO_TEXT' : 'FAILED';

    return {
        status,
        data: status === 'READY' ? data : null,
        generatedAt: data?.meta?.generated_at,
        run: () => start.mutate(),
        /** The dates of the analysis, when it was made for others than the picked ones. */
        covers:
            status === 'READY' && usesEarlier && latest
                ? { start: latest.start_date_iso, end: latest.end_date_iso }
                : null,
        runFailed,
    };
};

export type LearnerAiReport = ReturnType<typeof useLearnerAiReport>;
