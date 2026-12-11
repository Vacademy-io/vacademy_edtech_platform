/** One person's interview: set or move the time, then record how it went. */
import { useEffect, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { Label } from '@/components/ui/label';
import { Textarea } from '@/components/ui/textarea';
import { formatDateTime, formatNumber } from '@/lib/formatters';
import {
    completeStepInstance,
    saveStepInstanceProgress,
} from '@/routes/audience-manager/onboarding/-services/onboarding-service';
import { serverMessage } from '@/routes/audience-manager/onboarding/-services/step-types';
import {
    bookInterview,
    cancelInterviewTime,
    fetchInterviewSlots,
    fetchOnboardingInterview,
    onboardingInterviewKey,
    setInterviewTime,
    type OnboardingInterview,
} from '@/routes/audience-manager/onboarding/-services/step-work-types';
import { SlotPicker, useSlotWeek } from '@/routes/mentorship/-components/MentorSlotPicker';
import { browserTimezone } from '@/routes/mentorship/-utils/slot-window';
import {
    StateBadge,
    StepDialogShell,
    StopOnboardingDialog,
    type BadgeTone,
    type StepDialogProps,
} from './onboarding-step-dialog-parts';

const TONE: Record<OnboardingInterview['state'], BadgeTone> = {
    TO_BOOK: 'warning',
    SCHEDULED: 'info',
    AWAITING_DECISION: 'warning',
    DECIDED: 'success',
};

type Mode = 'view' | 'pick' | 'byHand' | 'decide';

export function OnboardingInterviewDialog({
    stepInstanceId,
    stepName,
    onClose,
    onChanged,
}: StepDialogProps) {
    const { t } = useTranslation('audienceManagerOnboardingStepTypes');
    const queryClient = useQueryClient();
    const { data: interview, ...query } = useQuery({
        queryKey: onboardingInterviewKey(stepInstanceId),
        queryFn: () => fetchOnboardingInterview(stepInstanceId),
        refetchOnWindowFocus: false,
    });
    const [mode, setMode] = useState<Mode>('view');
    const [slot, setSlot] = useState<string | null>(null);
    const week = useSlotWeek();
    const slots = useQuery({
        queryKey: ['onboarding-interview-slots', stepInstanceId, week.params],
        queryFn: () => fetchInterviewSlots(stepInstanceId, week.params),
        enabled: mode === 'pick',
        staleTime: 15 * 1000,
    });
    const [at, setAt] = useState('');
    const [place, setPlace] = useState('');
    const [link, setLink] = useState('');
    const [score, setScore] = useState('');
    const [note, setNote] = useState('');
    const [notSelected, setNotSelected] = useState(false);

    useEffect(() => {
        if (!interview) return;
        setScore(interview.score === undefined ? '' : String(interview.score));
        setNote(interview.note ?? '');
        setPlace(interview.place ?? '');
    }, [interview]);

    const changed = () => {
        queryClient.invalidateQueries({ queryKey: onboardingInterviewKey(stepInstanceId) });
        queryClient.invalidateQueries({ queryKey: ['onboarding-interview-slots', stepInstanceId] });
        onChanged();
    };
    const onError = (error: unknown) => toast.error(serverMessage(error, t('common.failed')));
    const timezone = browserTimezone();

    const setTime = useMutation({
        mutationFn: (): Promise<unknown> => {
            if (mode === 'pick') {
                return bookInterview(stepInstanceId, { start_time: slot ?? '', timezone });
            }
            return setInterviewTime(stepInstanceId, {
                start_time: new Date(at).toISOString(),
                timezone,
                place: place.trim(),
                link: link.trim(),
            });
        },
        onSuccess: () => {
            toast.success(t('staffInterview.timeSet'));
            setMode('view');
            setSlot(null);
            changed();
        },
        onError,
    });
    const cancelTime = useMutation({
        mutationFn: () => cancelInterviewTime(stepInstanceId),
        onSuccess: () => {
            toast.success(t('staffInterview.timeCancelled'));
            changed();
        },
        onError,
    });
    const outcome = { score: score.trim(), note: note.trim() };
    const select = useMutation({
        mutationFn: () => completeStepInstance(stepInstanceId, outcome),
        onSuccess: () => {
            toast.success(t('staffInterview.selectedDone'));
            changed();
            onClose();
        },
        onError,
    });

    const open = !!interview?.can_edit && interview.state !== 'DECIDED';
    const deciding =
        open &&
        (mode === 'decide' || (mode === 'view' && interview?.state === 'AWAITING_DECISION'));
    const maxScore = interview?.max_score;
    const scoreOk =
        !outcome.score ||
        (/^\d+(\.\d{1,2})?$/.test(outcome.score) && Number(outcome.score) <= (maxScore ?? 1000));
    const atOk = !!at && !Number.isNaN(new Date(at).getTime());

    return (
        <StepDialogShell heading={stepName} onClose={onClose} query={query} loaded={!!interview}>
            {interview && (
                <>
                    <div className="flex items-start justify-between gap-3">
                        <div className="min-w-0">
                            <p className="text-body font-semibold text-neutral-900">
                                {interview.starts_at
                                    ? formatDateTime(interview.starts_at)
                                    : t(
                                          interview.can_pick_time
                                              ? 'staffInterview.familyPicks'
                                              : 'staffInterview.noTime'
                                      )}
                            </p>
                            <p className="text-caption text-neutral-500">
                                {[interview.host_name, interview.place].filter(Boolean).join(' · ')}
                            </p>
                            {interview.link && /^https?:/i.test(interview.link) && (
                                <a
                                    href={interview.link}
                                    target="_blank"
                                    rel="noreferrer"
                                    className="break-all text-caption text-primary-500 underline"
                                >
                                    {interview.link}
                                </a>
                            )}
                            {interview.awaiting_approval && (
                                <p className="text-caption text-warning-700">
                                    {t('staffInterview.awaitingApproval')}
                                </p>
                            )}
                        </div>
                        <StateBadge tone={TONE[interview.state]}>
                            {t(`interviewState.${interview.state}`)}
                        </StateBadge>
                    </div>

                    {interview.state === 'DECIDED' && (
                        <>
                            {interview.score !== undefined && (
                                <p className="text-body text-neutral-700">
                                    {t('staffInterview.score')}: {formatNumber(interview.score)}
                                    {maxScore !== undefined && ` / ${formatNumber(maxScore)}`}
                                </p>
                            )}
                            {interview.note && (
                                <p className="whitespace-pre-line text-body text-neutral-600">
                                    {interview.note}
                                </p>
                            )}
                        </>
                    )}

                    {open && mode === 'pick' && (
                        <SlotPicker week={week} query={slots} value={slot} onChange={setSlot} />
                    )}
                    {open && mode === 'byHand' && (
                        <div className="flex flex-col gap-3">
                            <div className="flex flex-col gap-1.5">
                                <Label htmlFor="interview-at">{t('staffInterview.when')}</Label>
                                <MyInput
                                    id="interview-at"
                                    inputType="datetime-local"
                                    inputPlaceholder=""
                                    input={at}
                                    onChangeFunction={(e) => setAt(e.target.value)}
                                    className="sm:w-full"
                                />
                            </div>
                            <div className="flex flex-col gap-1.5">
                                <Label htmlFor="interview-where">{t('interview.place')}</Label>
                                <MyInput
                                    id="interview-where"
                                    inputType="text"
                                    inputPlaceholder={t('interview.placePlaceholder')}
                                    input={place}
                                    onChangeFunction={(e) => setPlace(e.target.value)}
                                    className="sm:w-full"
                                    maxLength={300}
                                />
                            </div>
                            <div className="flex flex-col gap-1.5">
                                <Label htmlFor="interview-link">{t('staffInterview.link')}</Label>
                                <MyInput
                                    id="interview-link"
                                    inputType="text"
                                    inputPlaceholder="https://"
                                    input={link}
                                    onChangeFunction={(e) => setLink(e.target.value)}
                                    className="sm:w-full"
                                    maxLength={1000}
                                />
                            </div>
                        </div>
                    )}
                    {open && (mode === 'pick' || mode === 'byHand') && (
                        <div className="flex justify-end gap-2">
                            <MyButton
                                buttonType="secondary"
                                scale="medium"
                                onClick={() => setMode('view')}
                            >
                                {t('common.cancel')}
                            </MyButton>
                            <MyButton
                                buttonType="primary"
                                scale="medium"
                                disable={(mode === 'pick' ? !slot : !atOk) || setTime.isPending}
                                onClick={() => setTime.mutate()}
                            >
                                {t('staffInterview.setTime')}
                            </MyButton>
                        </div>
                    )}

                    {deciding && (
                        <div className="flex flex-col gap-3 rounded-lg border border-neutral-200 p-4">
                            {maxScore !== undefined && (
                                <div className="flex w-40 flex-col gap-1.5">
                                    <Label htmlFor="interview-given">
                                        {t('staffInterview.score')} (0–{formatNumber(maxScore)})
                                    </Label>
                                    <MyInput
                                        id="interview-given"
                                        inputType="text"
                                        inputMode="decimal"
                                        inputPlaceholder=""
                                        input={score}
                                        onChangeFunction={(e) => setScore(e.target.value)}
                                        className="sm:w-full"
                                    />
                                </div>
                            )}
                            <div className="flex flex-col gap-1.5">
                                <Label htmlFor="interview-said">{t('common.staffNote')}</Label>
                                <Textarea
                                    id="interview-said"
                                    value={note}
                                    onChange={(e) => setNote(e.target.value)}
                                    rows={3}
                                    maxLength={2000}
                                />
                            </div>
                            <div className="flex flex-wrap justify-end gap-2">
                                <MyButton
                                    buttonType="secondary"
                                    scale="medium"
                                    disable={!scoreOk || select.isPending}
                                    onClick={() => setNotSelected(true)}
                                >
                                    {t('staffInterview.notSelected')}
                                </MyButton>
                                <MyButton
                                    buttonType="primary"
                                    scale="medium"
                                    disable={!scoreOk || select.isPending}
                                    onClick={() => select.mutate()}
                                >
                                    {t('staffInterview.selected')}
                                </MyButton>
                            </div>
                        </div>
                    )}

                    {open && (mode === 'view' || mode === 'decide') && (
                        <div className="flex flex-wrap gap-2 border-t border-neutral-100 pt-3">
                            {interview.can_pick_time && (
                                <MyButton
                                    buttonType="secondary"
                                    scale="small"
                                    onClick={() => setMode('pick')}
                                >
                                    {t(
                                        interview.starts_at
                                            ? 'staffInterview.pickAnother'
                                            : 'staffInterview.pickForThem'
                                    )}
                                </MyButton>
                            )}
                            <MyButton
                                buttonType="secondary"
                                scale="small"
                                onClick={() => setMode('byHand')}
                            >
                                {t('staffInterview.typeTime')}
                            </MyButton>
                            {interview.state === 'SCHEDULED' && (
                                <MyButton
                                    buttonType="text"
                                    scale="small"
                                    disable={cancelTime.isPending}
                                    onClick={() => cancelTime.mutate()}
                                >
                                    {t('staffInterview.cancelTime')}
                                </MyButton>
                            )}
                            {!deciding && (
                                <MyButton
                                    buttonType="text"
                                    scale="small"
                                    onClick={() => setMode('decide')}
                                >
                                    {t('staffInterview.decide')}
                                </MyButton>
                            )}
                        </div>
                    )}
                    {notSelected && (
                        <StopOnboardingDialog
                            stepInstanceId={stepInstanceId}
                            reason={t('stop.notSelected')}
                            beforeStop={() => saveStepInstanceProgress(stepInstanceId, outcome)}
                            onClose={() => setNotSelected(false)}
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
