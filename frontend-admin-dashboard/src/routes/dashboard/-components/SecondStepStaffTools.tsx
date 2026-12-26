/**
 * Platform staff actions for two-step sign-in: reset a person's second step, or pause it for an
 * institute for a while. Shown only while the server has the step on (mode LOG or ENFORCE) and
 * only to platform staff (the server refuses everyone else anyway). With the server off, nothing
 * here renders and the staff check is not even made.
 */
import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import {
    Dialog,
    DialogContent,
    DialogDescription,
    DialogFooter,
    DialogHeader,
    DialogTitle,
} from '@/components/ui/dialog';
import {
    endInstituteSecondStepPause,
    getInstituteSecondStepPause,
    latestPauseEnd,
    MAX_PAUSE_HOURS,
    pauseInstituteSecondStep,
    probePlatformStaff,
    reasonIsValid,
    REASON_MAX,
    REASON_MIN,
    resetUserSecondStep,
    showSecondStepStaffTools,
} from '@/lib/auth/second-step-settings';
import { getTokenDecodedData, getTokenFromCookie } from '@/lib/auth/sessionUtility';
import { TokenKey } from '@/constants/auth/tokens';
import { useSecondStepStatus } from './SignInSecuritySection';

/** True only while the server has the step on and the signed-in person is platform staff. */
export function usePlatformStaff(): boolean {
    const status = useSecondStepStatus();
    const on = showSecondStepStaffTools(status.data);
    const probe = useQuery({
        queryKey: ['platform-staff', 'probe'],
        queryFn: probePlatformStaff,
        retry: false,
        staleTime: Infinity,
        enabled: on,
    });
    return on && probe.data === true;
}

const signedInUserId = (): string | undefined =>
    getTokenDecodedData(getTokenFromCookie(TokenKey.accessToken))?.user;

const inputClass =
    'w-full rounded-md border border-neutral-300 px-3 py-2 text-body outline-none focus:border-primary-500';

/** "2026-12-18T10:30" in local time, for a datetime-local input. */
const toLocalInput = (date: Date): string => {
    const pad = (n: number) => String(n).padStart(2, '0');
    return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(
        date.getHours()
    )}:${pad(date.getMinutes())}`;
};

function ReasonField({ value, onChange }: { value: string; onChange: (next: string) => void }) {
    return (
        <label className="flex flex-col gap-1 text-caption text-neutral-600">
            Reason
            <textarea
                value={value}
                onChange={(event) => onChange(event.target.value)}
                rows={3}
                className={inputClass}
                placeholder="Why, and who asked"
                maxLength={REASON_MAX}
            />
            <span className="text-neutral-500">At least {REASON_MIN} characters.</span>
        </label>
    );
}

export function ResetSecondStepButton({
    userId,
    name,
    className,
}: {
    userId: string;
    name?: string | null;
    className?: string;
}) {
    const isStaff = usePlatformStaff();
    const [open, setOpen] = useState(false);
    const [reason, setReason] = useState('');
    const reset = useMutation({
        mutationFn: () => resetUserSecondStep(userId, reason.trim()),
        onSuccess: () => {
            toast.success('Two-step sign-in reset');
            setOpen(false);
            setReason('');
        },
        onError: () => toast.error('Could not reset it. Please try again.'),
    });

    // The server does not let anyone reset their own second step.
    if (!isStaff || userId === signedInUserId()) return null;

    return (
        <>
            <MyButton
                buttonType="secondary"
                scale="small"
                className={className}
                onClick={() => setOpen(true)}
            >
                Reset two-step sign-in
            </MyButton>
            <Dialog open={open} onOpenChange={setOpen}>
                <DialogContent>
                    <DialogHeader>
                        <DialogTitle>Reset two-step sign-in</DialogTitle>
                        <DialogDescription>
                            {name ? `${name}'s` : 'Their'} authenticator app, recovery codes and
                            remembered devices are removed. They are asked for a code by email or WhatsApp next
                            time.
                        </DialogDescription>
                    </DialogHeader>
                    <ReasonField value={reason} onChange={setReason} />
                    <DialogFooter>
                        <MyButton buttonType="secondary" onClick={() => setOpen(false)}>
                            Cancel
                        </MyButton>
                        <MyButton
                            buttonType="primary"
                            disable={!reasonIsValid(reason) || reset.isPending}
                            onClick={() => reset.mutate()}
                        >
                            Reset
                        </MyButton>
                    </DialogFooter>
                </DialogContent>
            </Dialog>
        </>
    );
}

export function SecondStepPauseCard({ instituteId }: { instituteId?: string | null }) {
    const isStaff = usePlatformStaff();
    const [open, setOpen] = useState(false);
    const [until, setUntil] = useState('');
    const [reason, setReason] = useState('');
    const queryClient = useQueryClient();
    const pauseKey = ['second-step', 'institute-pause', instituteId];
    const current = useQuery({
        queryKey: pauseKey,
        queryFn: () => getInstituteSecondStepPause(instituteId ?? ''),
        enabled: isStaff && !!instituteId,
        retry: false,
        staleTime: 0,
    });
    const readAgain = () => queryClient.invalidateQueries({ queryKey: pauseKey });

    const close = () => {
        setOpen(false);
        setReason('');
    };
    const pause = useMutation({
        mutationFn: () =>
            pauseInstituteSecondStep(instituteId ?? '', new Date(until), reason.trim()),
        onSuccess: (answer) => {
            const until = answer.paused_until ? new Date(answer.paused_until) : null;
            toast.success(
                until && !Number.isNaN(until.getTime())
                    ? `Two-step sign-in paused until ${until.toLocaleString()}`
                    : 'Two-step sign-in paused'
            );
            close();
            void readAgain();
        },
        onError: () => toast.error('Could not pause it. Please try again.'),
    });
    const end = useMutation({
        mutationFn: () => endInstituteSecondStepPause(instituteId ?? '', reason.trim()),
        onSuccess: (answer) => {
            toast.success(answer.was_paused ? 'Pause ended' : 'There was no pause to end');
            close();
            void readAgain();
        },
        onError: () => toast.error('Could not end the pause. Please try again.'),
    });

    if (!isStaff || !instituteId) return null;

    const now = new Date();
    const latest = latestPauseEnd(now);
    const untilDate = until ? new Date(until) : null;
    const untilValid =
        !!untilDate && !Number.isNaN(untilDate.getTime()) && untilDate > now && untilDate <= latest;
    const busy = pause.isPending || end.isPending;
    // Without a readable answer the card says nothing about the current state.
    const read = !current.isError && current.data?.paused ? current.data : null;
    // A pause whose end has passed since it was read is over.
    const live = read && !(read.until && new Date(read.until) <= now) ? read : null;

    return (
        <section className="flex flex-col gap-3 rounded-lg border border-neutral-200 bg-white p-4">
            <div>
                <h3 className="text-subtitle font-semibold text-neutral-700">
                    Two-step sign-in (platform staff)
                </h3>
                <p className="text-caption text-neutral-500">
                    Pause the second sign-in step for everyone in this institute, for up to{' '}
                    {MAX_PAUSE_HOURS} hours.
                </p>
            </div>
            {live?.until && (
                <p role="status" className="break-words text-body text-neutral-700">
                    Paused until {new Date(live.until).toLocaleString()}
                    {live.reason && (
                        <span className="block text-caption text-neutral-500">
                            Reason: {live.reason}
                        </span>
                    )}
                </p>
            )}
            <div>
                <MyButton
                    buttonType="secondary"
                    scale="small"
                    onClick={() => {
                        setUntil(toLocalInput(new Date(now.getTime() + 24 * 60 * 60 * 1000)));
                        setOpen(true);
                    }}
                >
                    Pause two-step sign-in for this institute
                </MyButton>
            </div>
            <Dialog open={open} onOpenChange={(next) => (next ? setOpen(true) : close())}>
                <DialogContent>
                    <DialogHeader>
                        <DialogTitle>Pause two-step sign-in</DialogTitle>
                        <DialogDescription>
                            Staff sign in with only their password until the time below. At most{' '}
                            {MAX_PAUSE_HOURS} hours from now.
                        </DialogDescription>
                    </DialogHeader>
                    <label className="flex flex-col gap-1 text-caption text-neutral-600">
                        Until
                        <input
                            type="datetime-local"
                            value={until}
                            min={toLocalInput(now)}
                            max={toLocalInput(latest)}
                            onChange={(event) => setUntil(event.target.value)}
                            className={inputClass}
                        />
                    </label>
                    {until && !untilValid && (
                        <p className="text-caption text-danger-600">
                            Pick a time in the next {MAX_PAUSE_HOURS} hours.
                        </p>
                    )}
                    <ReasonField value={reason} onChange={setReason} />
                    <DialogFooter className="gap-2">
                        <MyButton
                            buttonType="secondary"
                            disable={busy}
                            onClick={() => end.mutate()}
                        >
                            End pause now
                        </MyButton>
                        <MyButton
                            buttonType="primary"
                            disable={!reasonIsValid(reason) || !untilValid || busy}
                            onClick={() => pause.mutate()}
                        >
                            Pause
                        </MyButton>
                    </DialogFooter>
                </DialogContent>
            </Dialog>
        </section>
    );
}

export { ReasonField };
