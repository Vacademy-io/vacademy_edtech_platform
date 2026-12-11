/** One person's exam: where they stand, marks of a paper exam, and what to do below the pass mark. */
import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { Label } from '@/components/ui/label';
import { formatDateTime, formatNumber } from '@/lib/formatters';
import { completeStepInstance } from '@/routes/audience-manager/onboarding/-services/onboarding-service';
import { serverMessage } from '@/routes/audience-manager/onboarding/-services/step-types';
import {
    fetchOnboardingExam,
    giveAnotherAttempt,
    onboardingExamKey,
    recordExamMarks,
    type OnboardingExam,
} from '@/routes/audience-manager/onboarding/-services/step-work-types';
import {
    StateBadge,
    StepDialogShell,
    StopOnboardingDialog,
    type BadgeTone,
    type StepDialogProps,
} from './onboarding-step-dialog-parts';

const TONE: Record<OnboardingExam['state'], BadgeTone> = {
    PREPARING: 'neutral',
    NOT_TAKEN: 'warning',
    MARKING: 'info',
    BELOW_PASS: 'danger',
    PASSED: 'success',
    LET_THROUGH: 'info',
};

export function OnboardingExamDialog({
    stepInstanceId,
    stepName,
    onClose,
    onChanged,
}: StepDialogProps) {
    const { t } = useTranslation('audienceManagerOnboardingStepTypes');
    const queryClient = useQueryClient();
    const { data: exam, ...query } = useQuery({
        queryKey: onboardingExamKey(stepInstanceId),
        queryFn: () => fetchOnboardingExam(stepInstanceId),
        // They are put on the assessment a moment after reaching the step.
        refetchInterval: (q) =>
            q.state.data?.state === 'PREPARING' && !q.state.data.registration_failed ? 4000 : false,
    });
    const [marks, setMarks] = useState('');
    const [max, setMax] = useState<string | null>(null);
    const [reason, setReason] = useState<string | null>(null);
    const [stopping, setStopping] = useState(false);

    const changed = () => {
        queryClient.invalidateQueries({ queryKey: onboardingExamKey(stepInstanceId) });
        onChanged();
    };
    const onError = (error: unknown) => toast.error(serverMessage(error, t('common.failed')));

    const total = max ?? (exam?.max_marks ? String(exam.max_marks) : '');
    const record = useMutation({
        mutationFn: () =>
            recordExamMarks(stepInstanceId, { marks: Number(marks), max_marks: Number(total) }),
        onSuccess: () => {
            toast.success(t('staffExam.recorded'));
            setMarks('');
            changed();
        },
        onError,
    });
    const another = useMutation({
        mutationFn: () => giveAnotherAttempt(stepInstanceId),
        onSuccess: () => {
            toast.success(t('staffExam.anotherGiven'));
            changed();
        },
        onError,
    });
    const letThrough = useMutation({
        mutationFn: () =>
            completeStepInstance(stepInstanceId, { let_through: true, reason: reason?.trim() }),
        onSuccess: () => {
            toast.success(t('staffExam.letThroughDone'));
            setReason(null);
            changed();
        },
        onError,
    });

    const open = !!exam && exam.can_edit && exam.state !== 'PASSED' && exam.state !== 'LET_THROUGH';
    const isAmount = (v: string) => /^\d+(\.\d{1,2})?$/.test(v.trim());
    const marksOk =
        isAmount(marks) && isAmount(total) && Number(total) > 0 && Number(marks) <= Number(total);
    const busy = record.isPending || another.isPending || letThrough.isPending;

    return (
        <StepDialogShell heading={stepName} onClose={onClose} query={query} loaded={!!exam}>
            {exam && (
                <>
                    <div className="flex items-start justify-between gap-3">
                        <div className="min-w-0">
                            <p className="text-body font-semibold text-neutral-900">
                                {exam.mode === 'ONLINE'
                                    ? exam.assessment_name
                                    : t('exam.modes.IN_PERSON')}
                            </p>
                            {(exam.opens_at || exam.closes_at) && (
                                <p className="text-caption text-neutral-500">
                                    {[
                                        exam.opens_at &&
                                            t('staffExam.opens', {
                                                date: formatDateTime(exam.opens_at),
                                            }),
                                        exam.closes_at &&
                                            t('staffExam.closes', {
                                                date: formatDateTime(exam.closes_at),
                                            }),
                                    ]
                                        .filter(Boolean)
                                        .join(' · ')}
                                </p>
                            )}
                        </div>
                        <StateBadge tone={TONE[exam.state]}>
                            {t(`examState.${exam.state}`)}
                        </StateBadge>
                    </div>

                    {exam.percent !== undefined && exam.state !== 'NOT_TAKEN' && (
                        <p className="text-h3 font-semibold text-neutral-900">
                            {formatNumber(exam.marks ?? 0)} / {formatNumber(exam.max_marks ?? 0)}
                            <span className="ms-2 text-body font-normal text-neutral-500">
                                {formatNumber(exam.percent)}%
                                {exam.pass_percent !== undefined &&
                                    ` · ${t('summary.pass', { percent: exam.pass_percent })}`}
                            </span>
                        </p>
                    )}
                    {exam.let_through_reason && (
                        <p className="text-body text-neutral-600">{exam.let_through_reason}</p>
                    )}
                    {exam.state === 'PREPARING' && (
                        <p className="text-caption text-neutral-500">
                            {t(
                                exam.registration_failed
                                    ? 'staffExam.notAdded'
                                    : 'staffExam.preparing'
                            )}
                        </p>
                    )}

                    {open && exam.mode === 'IN_PERSON' && (
                        <div className="flex flex-wrap items-end gap-3 rounded-lg border border-neutral-200 p-4">
                            <div className="flex w-28 flex-col gap-1.5">
                                <Label htmlFor="exam-marks">{t('staffExam.marks')}</Label>
                                <MyInput
                                    id="exam-marks"
                                    inputType="text"
                                    inputMode="decimal"
                                    inputPlaceholder=""
                                    input={marks}
                                    onChangeFunction={(e) => setMarks(e.target.value)}
                                    className="sm:w-full"
                                />
                            </div>
                            <div className="flex w-28 flex-col gap-1.5">
                                <Label htmlFor="exam-total">{t('staffExam.outOf')}</Label>
                                <MyInput
                                    id="exam-total"
                                    inputType="text"
                                    inputMode="decimal"
                                    inputPlaceholder=""
                                    input={total}
                                    onChangeFunction={(e) => setMax(e.target.value)}
                                    className="sm:w-full"
                                />
                            </div>
                            <MyButton
                                buttonType="primary"
                                scale="medium"
                                disable={!marksOk || busy}
                                onClick={() => record.mutate()}
                            >
                                {t('staffExam.saveMarks')}
                            </MyButton>
                        </div>
                    )}

                    {open && reason === null && (
                        <div className="flex flex-wrap gap-2 border-t border-neutral-100 pt-3">
                            {exam.state === 'BELOW_PASS' && (
                                <MyButton
                                    buttonType="secondary"
                                    scale="small"
                                    disable={busy}
                                    onClick={() => another.mutate()}
                                >
                                    {t('staffExam.another')}
                                </MyButton>
                            )}
                            <MyButton
                                buttonType="secondary"
                                scale="small"
                                disable={busy}
                                onClick={() => setReason('')}
                            >
                                {t('staffExam.letThrough')}
                            </MyButton>
                            <MyButton
                                buttonType="text"
                                scale="small"
                                disable={busy}
                                onClick={() => setStopping(true)}
                            >
                                {t('stop.action')}
                            </MyButton>
                        </div>
                    )}
                    {open && reason !== null && (
                        <div className="flex flex-col gap-3 rounded-lg border border-neutral-200 p-4">
                            <Label htmlFor="let-through">{t('staffExam.letThroughReason')}</Label>
                            <MyInput
                                id="let-through"
                                inputType="text"
                                inputPlaceholder={t('staffExam.letThroughPlaceholder')}
                                input={reason}
                                onChangeFunction={(e) => setReason(e.target.value)}
                                className="sm:w-full"
                                maxLength={500}
                            />
                            <div className="flex justify-end gap-2">
                                <MyButton
                                    buttonType="secondary"
                                    scale="small"
                                    onClick={() => setReason(null)}
                                >
                                    {t('common.cancel')}
                                </MyButton>
                                <MyButton
                                    buttonType="primary"
                                    scale="small"
                                    disable={!reason.trim() || busy}
                                    onClick={() => letThrough.mutate()}
                                >
                                    {t('staffExam.letThrough')}
                                </MyButton>
                            </div>
                        </div>
                    )}
                    {stopping && (
                        <StopOnboardingDialog
                            stepInstanceId={stepInstanceId}
                            reason={exam.state === 'BELOW_PASS' ? t('stop.belowPass') : ''}
                            onClose={() => setStopping(false)}
                            onChanged={() => {
                                onChanged();
                                onClose();
                            }}
                        />
                    )}
                </>
            )}
        </StepDialogShell>
    );
}
