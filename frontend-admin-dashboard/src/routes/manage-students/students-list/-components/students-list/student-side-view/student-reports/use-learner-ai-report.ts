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

/** The latest AI analysis made for other dates, offered when there is none for these dates. */
export interface EarlierAiReport {
    id: string;
    generatedAt: string;
    start: string;
    end: string;
}

export type LearnerAiStatus = 'LOADING' | 'NONE' | 'RUNNING' | 'FAILED' | 'NO_TEXT' | 'READY';

/**
 * The AI report of one learner, batch and dates. One that already exists is reused at no cost;
 * a new one only starts from {@code run}, which uses AI credits.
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
    const [chosen, setChosen] = useState<{ scope: string; processId: string } | null>(null);
    const chosenId = chosen?.scope === scope ? chosen.processId : undefined;
    const processId = startedId ?? match?.process_id ?? chosenId;
    const earlier: EarlierAiReport | null =
        !processId && latest
            ? {
                  id: latest.process_id,
                  generatedAt: latest.created_at,
                  start: latest.start_date_iso,
                  end: latest.end_date_iso,
              }
            : null;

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
    else if (start.isError) status = 'FAILED';
    else if (!processId) status = existing.isLoading ? 'LOADING' : 'NONE';
    else if (report.data?.status === 'FAILED') status = 'FAILED';
    else if (data) status = written ? 'READY' : 'NO_TEXT';
    else if (startedId) status = 'RUNNING';
    else status = report.isError ? 'FAILED' : 'LOADING';

    return {
        status,
        data: status === 'READY' ? data : null,
        generatedAt: data?.meta?.generated_at,
        run: () => start.mutate(),
        earlier,
        pickEarlier: () => {
            if (earlier) setChosen({ scope, processId: earlier.id });
        },
    };
};

export type LearnerAiReport = ReturnType<typeof useLearnerAiReport>;
