import { useQuery } from '@tanstack/react-query';
import { ClipboardText, Warning } from '@phosphor-icons/react';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { SCORM_LEARNER_ANSWERS_BASE } from '@/constants/urls';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import { StatusChip, type StatusType } from '@/components/design-system/status-chips';
import { Badge } from '@/components/ui/badge';
import { cn } from '@/lib/utils';

/**
 * A learner's answers inside an uploaded SCORM lesson, question by question, in the
 * admin activity-log dialog. The lesson reports them through SCORM cmi.interactions;
 * the learner player saves them and the backend parses them. Read-only.
 */
interface ScormInteraction {
    index: number;
    id: string | null;
    type: string | null;
    description: string | null;
    learner_response: string | null;
    correct_responses: string[] | null;
    result: string | null;
    tries: number | null;
}

interface ScormAttempt {
    attempt_number: number | null;
    completion_status: string | null;
    success_status: string | null;
    score_raw: number | null;
    score_min: number | null;
    score_max: number | null;
    score_scaled: number | null;
    total_time: string | null;
    updated_at: number | null;
    interactions: ScormInteraction[] | null;
}

const resultChip = (result: string | null): { text: string; status: StatusType } | null => {
    if (!result) return null;
    if (result === 'correct') return { text: 'Correct', status: 'SUCCESS' };
    if (result === 'incorrect') return { text: 'Incorrect', status: 'DANGER' };
    if (result === 'neutral') return { text: 'Not graded', status: 'INFO' };
    if (result === 'unanticipated') return { text: 'Unexpected answer', status: 'WARNING' };
    return { text: result, status: 'INFO' };
};

const formatScore = (a: ScormAttempt): string | null => {
    if (a.score_raw != null && a.score_max != null && a.score_max > 0) {
        return `${a.score_raw} / ${a.score_max}`;
    }
    if (a.score_raw != null) return String(a.score_raw);
    if (a.score_scaled != null) return `${Math.round(a.score_scaled * 100)}%`;
    return null;
};

/** The lesson has reported a result, so missing answers mean it does not report them. */
const isFinished = (a: ScormAttempt): boolean =>
    a.score_raw != null ||
    a.score_scaled != null ||
    a.success_status === 'passed' ||
    a.success_status === 'failed' ||
    a.completion_status === 'completed' ||
    a.completion_status === 'passed' ||
    a.completion_status === 'failed';

const humanStatus = (s: string | null): string | null =>
    s && s !== 'unknown' && s !== 'not attempted' ? s.charAt(0).toUpperCase() + s.slice(1) : null;

const SummaryTile = ({ label, value, tone }: { label: string; value: string; tone?: string }) => (
    <div className="flex flex-col gap-0.5 rounded-md border border-neutral-200 bg-white px-3 py-2">
        <span className="text-caption text-neutral-500">{label}</span>
        <span className={cn('text-subtitle font-semibold text-neutral-900', tone)}>{value}</span>
    </div>
);

const AttemptSection = ({ attempt, showAttemptNo }: { attempt: ScormAttempt; showAttemptNo: boolean }) => {
    const rows = attempt.interactions ?? [];
    const correct = rows.filter((r) => r.result === 'correct').length;
    const incorrect = rows.filter((r) => r.result === 'incorrect').length;
    const score = formatScore(attempt);
    const status = humanStatus(attempt.success_status) ?? humanStatus(attempt.completion_status);

    return (
        <div className="flex flex-col gap-3">
            {showAttemptNo && (
                <p className="text-body font-semibold text-neutral-700">
                    Attempt {attempt.attempt_number ?? ''}
                </p>
            )}
            <div className="grid grid-cols-2 gap-2 sm:grid-cols-4">
                <SummaryTile label="Score" value={score ?? '—'} />
                <SummaryTile label="Status" value={status ?? '—'} />
                <SummaryTile label="Correct" value={String(correct)} tone="text-success-600" />
                <SummaryTile label="Incorrect" value={String(incorrect)} tone="text-danger-600" />
            </div>

            {rows.length === 0 && !isFinished(attempt) ? (
                <p className="text-body text-neutral-500">
                    This student has not answered any questions in this lesson yet.
                </p>
            ) : rows.length === 0 ? (
                <div className="flex items-start gap-2 rounded-md border border-warning-400 bg-warning-50 p-3 text-body text-neutral-700">
                    <Warning size={18} className="mt-0.5 shrink-0 text-warning-600" />
                    <span>
                        This lesson sent only the total score, not the answers question by
                        question. To see them, turn on reporting of quiz interactions in the
                        authoring tool (for example Storyline, iSpring or Captivate) and export
                        and upload the SCORM package again.
                    </span>
                </div>
            ) : (
                <div className="overflow-x-auto rounded-md border border-neutral-200">
                    <table className="w-full text-left text-body">
                        <thead className="bg-neutral-50 text-caption uppercase text-neutral-500">
                            <tr>
                                <th className="px-3 py-2 font-medium">#</th>
                                <th className="px-3 py-2 font-medium">Question</th>
                                <th className="px-3 py-2 font-medium">Student answer</th>
                                <th className="px-3 py-2 font-medium">Correct answer</th>
                                <th className="px-3 py-2 font-medium">Result</th>
                            </tr>
                        </thead>
                        <tbody>
                            {rows.map((r, i) => {
                                const chip = resultChip(r.result);
                                const correctAnswer = (r.correct_responses ?? []).join(' or ');
                                return (
                                    <tr
                                        key={`${r.id ?? 'q'}-${r.index}`}
                                        className="border-t border-neutral-100 align-top"
                                    >
                                        <td className="px-3 py-2 text-neutral-500">{i + 1}</td>
                                        <td className="px-3 py-2 text-neutral-900">
                                            <div className="flex flex-col gap-0.5">
                                                <span className="break-words">
                                                    {r.description || r.id || `Question ${i + 1}`}
                                                </span>
                                                {r.description && r.id && (
                                                    <span className="break-all text-caption text-neutral-400">
                                                        {r.id}
                                                    </span>
                                                )}
                                                {r.type && (
                                                    <span className="text-caption text-neutral-400">
                                                        {r.type}
                                                    </span>
                                                )}
                                            </div>
                                        </td>
                                        <td className="break-words px-3 py-2 text-neutral-900">
                                            {r.learner_response || (
                                                <span className="text-neutral-400">No answer</span>
                                            )}
                                            {(r.tries ?? 1) > 1 && (
                                                <Badge variant="outline" className="ml-2">
                                                    {r.tries} tries
                                                </Badge>
                                            )}
                                        </td>
                                        <td className="break-words px-3 py-2 text-neutral-700">
                                            {correctAnswer || <span className="text-neutral-400">—</span>}
                                        </td>
                                        <td className="px-3 py-2">
                                            {chip ? (
                                                <StatusChip
                                                    text={chip.text}
                                                    status={chip.status}
                                                    textSize="text-caption"
                                                    showIcon={false}
                                                />
                                            ) : (
                                                <span className="text-neutral-400">—</span>
                                            )}
                                        </td>
                                    </tr>
                                );
                            })}
                        </tbody>
                    </table>
                </div>
            )}
        </div>
    );
};

const ScormAnswersPanel = ({ slideId, userId }: { slideId: string; userId: string }) => {
    const { data, isLoading, isError } = useQuery({
        queryKey: ['scorm-learner-answers', slideId, userId],
        queryFn: async () => {
            const res = await authenticatedAxiosInstance.get(
                `${SCORM_LEARNER_ANSWERS_BASE}/${encodeURIComponent(slideId)}/admin/learner-answers`,
                { params: { userId } }
            );
            return (Array.isArray(res.data) ? res.data : []) as ScormAttempt[];
        },
        enabled: Boolean(slideId && userId),
        staleTime: 30_000,
    });

    if (isLoading) {
        return (
            <div className="flex items-center justify-center p-8">
                <DashboardLoader />
            </div>
        );
    }
    if (isError) {
        return (
            <div className="px-6 py-16 text-center text-body text-danger-600">
                Could not load this student&apos;s SCORM answers. Please try again.
            </div>
        );
    }
    if (!data || data.length === 0) {
        return (
            <div className="flex flex-1 flex-col items-center justify-center gap-2 px-6 py-16 text-neutral-500">
                <ClipboardText size={36} className="text-neutral-300" weight="duotone" />
                <p className="text-body font-medium">No activity yet</p>
                <p className="text-caption">This student hasn&apos;t opened this lesson</p>
            </div>
        );
    }

    return (
        <div className="flex flex-col gap-6 p-4 sm:p-6">
            {data.map((attempt) => (
                <AttemptSection
                    key={attempt.attempt_number ?? 0}
                    attempt={attempt}
                    showAttemptNo={data.length > 1}
                />
            ))}
        </div>
    );
};

export default ScormAnswersPanel;
