/**
 * A strip above the page for staff: signing in asks for a code after the password from a day the
 * server announces. Shows where the code will go and lets the person prove it arrives. Nothing
 * renders until the server announces a start, for people it does not apply to, or once the
 * address is confirmed or an authenticator app is on.
 */
import { useEffect, useId, useRef, useState, type FormEvent, type ReactNode } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ShieldCheck, WarningCircle } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { Sheet, SheetContent, SheetTitle } from '@/components/ui/sheet';
import { getDefaultAdminDisplaySettings } from '@/constants/display-settings/admin-defaults';
import { getDefaultTeacherDisplaySettings } from '@/constants/display-settings/teacher-defaults';
import {
    getActiveRoleDisplaySettingsKey,
    getCurrentInstituteId,
    getRolesForCurrentInstitute,
} from '@/lib/auth/instituteUtils';
import {
    isRemindLaterActive,
    remindLater,
    secondStepNotice,
    type SecondStepNoticeContent,
} from '@/lib/auth/second-step-notice';
import {
    confirmSecondStepAddress,
    getSecondStepStatus,
    sendOwnCode,
    type SecondStepStatus,
} from '@/lib/auth/second-step-settings';
import { SignInStepError, type SecondStepChannel } from '@/lib/auth/sign-in-step';
import {
    messageOf,
    SECOND_STEP_STATUS_KEY,
    SIGN_IN_SECURITY_TEXT,
    SignInSecuritySection,
} from '@/routes/dashboard/-components/SignInSecuritySection';
import { getDisplaySettingsFromCache } from '@/services/display-settings';
import { handleGetAdminDetails } from '@/services/student-list-section/getAdminDetails';
import { cn } from '@/lib/utils';
import { getUserId } from '@/utils/userDetails';

type Channel = SecondStepChannel;
const where = (channel: Channel, hint: string) =>
    channel === 'EMAIL' ? hint : `${hint} on WhatsApp`;

export const SECOND_STEP_NOTICE_TEXT = {
    title: 'A code when you sign in',
    before: (date: string, channel: Channel, hint: string) =>
        `From ${date}, signing in asks for a code after your password. If you do nothing, the code is sent to ${where(channel, hint)}. Check now that this ${channel === 'EMAIL' ? 'address' : 'number'} is yours and that the code arrives.`,
    started: (channel: Channel, hint: string) =>
        `Signing in now asks for a code after your password. Your code is sent to ${where(channel, hint)}. Check that it arrives.`,
    refused: (date: string | null, hint: string) =>
        `${date ? `From ${date}, signing in asks` : 'Signing in now asks'} for a code after your password. We cannot send email to ${hint}, so your code would not reach you.`,
    please: 'Please ',
    noAddress:
        "Your account has no email address. Ask your institute's administrator to add it, so sign-in codes can reach you.",
    sendTest: 'Send me a test code',
    useApp: 'Use an authenticator app instead',
    later: 'Remind me later',
    codeLabel: '6-digit code',
    confirm: 'Confirm',
    sendAgain: 'Send again',
    sendAgainIn: (seconds: number) => `Send again in ${seconds} s`,
    help: (channel: Channel, hint: string) =>
        channel === 'EMAIL'
            ? `No email after a minute? Look in the spam folder. If ${hint} is not your address, `
            : `No message after a minute? Check WhatsApp on that phone. If ${hint} is not your number, `,
    correctInProfile:
        'correct it: open the profile menu at the top of the page, choose View Profile Details, then Edit Profile.',
    correctByAdmin: "ask your institute's administrator to correct it under Teams.",
    confirmed: (channel: Channel, hint: string) =>
        `Confirmed — your sign-in codes will go to ${where(channel, hint)}.`,
    close: 'Close',
};

/** The server allows one own code per 30 seconds. */
const RESEND_SECONDS = 30;

/**
 * The notice sits on every signed-in page, so it asks for the status rarely: an answer is good for
 * ten minutes, coming back to the tab asks nothing, and a request that failed is not repeated by
 * each page that opens. A confirmed code or a corrected address still asks at once.
 */
const NOTICE_STATUS_STALE_MS = 10 * 60_000;
function useNoticeStatus() {
    return useQuery({
        queryKey: SECOND_STEP_STATUS_KEY,
        queryFn: getSecondStepStatus,
        retry: false,
        retryOnMount: false,
        refetchOnWindowFocus: false,
        staleTime: NOTICE_STATUS_STALE_MS,
    });
}

const formatDay = (date: Date): string =>
    date.toLocaleDateString(undefined, { day: 'numeric', month: 'long', year: 'numeric' });

/** Whether this person's role has "Edit Profile" in the profile panel (the navbar's own rule). */
function canEditOwnProfile(): boolean {
    const settings =
        getDisplaySettingsFromCache(getActiveRoleDisplaySettingsKey()) ??
        (getRolesForCurrentInstitute().includes('ADMIN')
            ? getDefaultAdminDisplaySettings()
            : getDefaultTeacherDisplaySettings());
    return (
        settings.permissions?.canViewProfileDetails === true &&
        settings.permissions?.canEditProfileDetails === true
    );
}

function Strip({
    children,
    warning = false,
}: {
    children: (titleId: string) => ReactNode;
    warning?: boolean;
}) {
    const titleId = useId();
    const Icon = warning ? WarningCircle : ShieldCheck;
    return (
        <section
            aria-labelledby={titleId}
            data-section="second-step-notice"
            className={cn(
                'flex items-start gap-3 border-b px-4 py-3 md:px-8 print:hidden',
                warning ? 'border-warning-200 bg-warning-50' : 'border-info-200 bg-info-50'
            )}
        >
            <Icon
                className={cn('size-5 shrink-0', warning ? 'text-warning-600' : 'text-info-600')}
                aria-hidden
            />
            <div className="flex min-w-0 flex-1 flex-col gap-2 text-body text-neutral-700">
                {children(titleId)}
            </div>
        </section>
    );
}

function Title({ id }: { id: string }) {
    return (
        <h2 id={id} className="text-body font-semibold text-neutral-800">
            {SECOND_STEP_NOTICE_TEXT.title}
        </h2>
    );
}

function LaterButton({ onLater }: { onLater: () => void }) {
    return (
        <MyButton type="button" buttonType="text" scale="small" onClick={onLater}>
            {SECOND_STEP_NOTICE_TEXT.later}
        </MyButton>
    );
}

/** Mail to the address does not go out: it has to be corrected before a code can arrive. */
function AddressRefused({
    content,
    onLater,
}: {
    content: Extract<SecondStepNoticeContent, { kind: 'ADDRESS_REFUSED' }>;
    onLater: () => void;
}) {
    const { hint, startsAt } = content;
    return (
        <Strip warning>
            {(titleId) => (
                <>
                    <div>
                        <Title id={titleId} />
                        <p>
                            {SECOND_STEP_NOTICE_TEXT.refused(
                                startsAt ? formatDay(startsAt) : null,
                                hint
                            )}
                        </p>
                        <p>
                            {SECOND_STEP_NOTICE_TEXT.please}
                            {canEditOwnProfile()
                                ? SECOND_STEP_NOTICE_TEXT.correctInProfile
                                : SECOND_STEP_NOTICE_TEXT.correctByAdmin}
                        </p>
                    </div>
                    <div>
                        <LaterButton onLater={onLater} />
                    </div>
                </>
            )}
        </Strip>
    );
}

/** Send a code, enter it, confirm. */
function CheckAddress({
    content,
    onConfirmed,
    onRefused,
    onUseApp,
    onLater,
}: {
    content: Extract<SecondStepNoticeContent, { kind: 'CHECK_ADDRESS' }>;
    onConfirmed: () => void;
    /** The server says no code can reach this address. */
    onRefused: () => void;
    onUseApp: () => void;
    onLater: () => void;
}) {
    const { channel, hint, startsAt } = content;
    const [entering, setEntering] = useState(false);
    const [sends, setSends] = useState(0);
    const [waitUntil, setWaitUntil] = useState(0);
    const [clock, setClock] = useState(() => Date.now());
    const [code, setCode] = useState('');
    const [error, setError] = useState<string | null>(null);
    const input = useRef<HTMLInputElement>(null);
    const helpId = useId();
    const sentId = useId();

    // The code field takes the focus when it opens and after every send.
    useEffect(() => {
        if (entering) input.current?.focus();
    }, [entering, sends]);

    // Counted from the end time, not from ticks: a phone that pauses the page while the person
    // opens their mail does not make the wait longer.
    const wait = Math.max(0, Math.ceil((waitUntil - clock) / 1000));
    useEffect(() => {
        if (wait <= 0) return;
        const timer = setTimeout(() => setClock(Date.now()), 1000);
        return () => clearTimeout(timer);
    }, [wait, clock]);
    const startWait = () => {
        const now = Date.now();
        setClock(now);
        setWaitUntil(now + RESEND_SECONDS * 1000);
    };

    const send = useMutation({
        mutationFn: () => sendOwnCode(channel, getCurrentInstituteId() ?? null),
        // Cleared first, so the same sentence a second time is announced again.
        onMutate: () => setError(null),
        onSuccess: () => {
            setEntering(true);
            setSends((count) => count + 1);
            startWait();
            setCode('');
        },
        onError: (failure) => {
            setError(messageOf(failure));
            if (failure instanceof SignInStepError && failure.kind === 'TOO_SOON') {
                // A code went out a moment ago (e.g. before a page change): let it be entered.
                setEntering(true);
                startWait();
            }
            if (failure instanceof SignInStepError && failure.kind === 'CANNOT_DELIVER') {
                onRefused();
            }
        },
    });
    const confirm = useMutation({
        mutationFn: async () => {
            const answer = await confirmSecondStepAddress(channel, code);
            if (!answer.confirmed) throw new SignInStepError('FAILED');
        },
        onMutate: () => setError(null),
        onSuccess: onConfirmed,
        onError: (failure) => {
            setCode('');
            setError(messageOf(failure));
            input.current?.focus();
        },
    });
    const busy = send.isPending || confirm.isPending;

    const submit = (event: FormEvent) => {
        event.preventDefault();
        if (code.length === 6 && !busy) confirm.mutate();
    };

    return (
        <Strip>
            {(titleId) => (
                <>
                    <div>
                        <Title id={titleId} />
                        <p>
                            {startsAt
                                ? SECOND_STEP_NOTICE_TEXT.before(formatDay(startsAt), channel, hint)
                                : SECOND_STEP_NOTICE_TEXT.started(channel, hint)}
                        </p>
                    </div>
                    {entering && (
                        <form onSubmit={submit} className="flex flex-col gap-2">
                            {sends > 0 && (
                                <p id={sentId} role="status" className="text-caption">
                                    {channel === 'EMAIL'
                                        ? SIGN_IN_SECURITY_TEXT.sentEmail(hint)
                                        : SIGN_IN_SECURITY_TEXT.sentWhatsApp(hint)}
                                </p>
                            )}
                            <div className="flex flex-wrap items-end gap-2">
                                <label className="flex flex-col gap-1 text-caption text-neutral-600">
                                    {SECOND_STEP_NOTICE_TEXT.codeLabel}
                                    <input
                                        ref={input}
                                        value={code}
                                        onChange={(event) =>
                                            setCode(
                                                event.target.value.replace(/\D/g, '').slice(0, 6)
                                            )
                                        }
                                        inputMode="numeric"
                                        autoComplete="one-time-code"
                                        aria-invalid={!!error}
                                        aria-describedby={`${sentId} ${helpId}`}
                                        className="w-40 rounded-md border border-neutral-300 bg-white px-3 py-1 text-center text-body tracking-widest outline-none focus:border-primary-500"
                                    />
                                </label>
                                <MyButton
                                    type="submit"
                                    buttonType="primary"
                                    scale="medium"
                                    disable={code.length !== 6 || busy}
                                >
                                    {SECOND_STEP_NOTICE_TEXT.confirm}
                                </MyButton>
                                <MyButton
                                    type="button"
                                    buttonType="secondary"
                                    scale="medium"
                                    disable={wait > 0 || busy}
                                    onClick={() => send.mutate()}
                                >
                                    {wait > 0
                                        ? SECOND_STEP_NOTICE_TEXT.sendAgainIn(wait)
                                        : SECOND_STEP_NOTICE_TEXT.sendAgain}
                                </MyButton>
                            </div>
                            <p id={helpId} className="text-caption text-neutral-600">
                                {SECOND_STEP_NOTICE_TEXT.help(channel, hint)}
                                {canEditOwnProfile()
                                    ? SECOND_STEP_NOTICE_TEXT.correctInProfile
                                    : SECOND_STEP_NOTICE_TEXT.correctByAdmin}
                            </p>
                        </form>
                    )}
                    {error && (
                        <p role="alert" className="text-caption text-danger-600">
                            {error}
                        </p>
                    )}
                    <div className="flex flex-wrap items-center gap-2">
                        {!entering && (
                            <MyButton
                                type="button"
                                buttonType="primary"
                                scale="small"
                                disable={busy}
                                onClick={() => send.mutate()}
                            >
                                {SECOND_STEP_NOTICE_TEXT.sendTest}
                            </MyButton>
                        )}
                        <MyButton type="button" buttonType="text" scale="small" onClick={onUseApp}>
                            {SECOND_STEP_NOTICE_TEXT.useApp}
                        </MyButton>
                        <LaterButton onLater={onLater} />
                    </div>
                </>
            )}
        </Strip>
    );
}

function Confirmed({ text, onClose }: { text: string; onClose: () => void }) {
    const close = useRef<HTMLButtonElement>(null);
    // The code field that had the focus is gone.
    useEffect(() => close.current?.focus(), []);
    return (
        <Strip>
            {(titleId) => (
                <>
                    <Title id={titleId} />
                    <p role="status">{text}</p>
                    <div>
                        <MyButton
                            ref={close}
                            type="button"
                            buttonType="secondary"
                            scale="small"
                            onClick={onClose}
                        >
                            {SECOND_STEP_NOTICE_TEXT.close}
                        </MyButton>
                    </div>
                </>
            )}
        </Strip>
    );
}

export function SecondStepNotice() {
    const queryClient = useQueryClient();
    const status = useNoticeStatus();
    const userId = getUserId();
    const [hiddenUntil, setHiddenUntil] = useState(0);
    const [confirmed, setConfirmed] = useState<string | null>(null);
    const [securityOpen, setSecurityOpen] = useState(false);
    const [contactChanges, setContactChanges] = useState(0);

    // Only watches what the navbar already loaded (no request): after the person corrects their
    // address in the profile panel, the status is asked for again so the new one shows.
    const { data: profile } = useQuery({ ...handleGetAdminDetails(), enabled: false });
    const contact = profile ? `${profile.email ?? ''}|${profile.mobile_number ?? ''}` : null;
    const lastContact = useRef(contact);
    useEffect(() => {
        const before = lastContact.current;
        lastContact.current = contact;
        if (before === null || contact === null || before === contact) return;
        setConfirmed(null);
        setContactChanges((count) => count + 1);
        void queryClient.invalidateQueries({ queryKey: SECOND_STEP_STATUS_KEY });
    }, [contact, queryClient]);

    const now = Date.now();
    const content = secondStepNotice(status.data, new Date(now));
    const hidden = hiddenUntil > now || isRemindLaterActive(userId, now);
    const onLater = () => setHiddenUntil(remindLater(userId, Date.now()));

    const onConfirmed = (channel: Channel, hint: string) => {
        setConfirmed(SECOND_STEP_NOTICE_TEXT.confirmed(channel, hint));
        queryClient.setQueryData<SecondStepStatus>(SECOND_STEP_STATUS_KEY, (old) =>
            old
                ? { ...old, [channel === 'EMAIL' ? 'email_confirmed' : 'phone_confirmed']: true }
                : old
        );
        void queryClient.invalidateQueries({ queryKey: SECOND_STEP_STATUS_KEY });
    };

    let strip: ReactNode = null;
    if (confirmed) {
        strip = <Confirmed text={confirmed} onClose={() => setConfirmed(null)} />;
    } else if (content && !hidden) {
        strip =
            content.kind === 'ADDRESS_REFUSED' ? (
                <AddressRefused content={content} onLater={onLater} />
            ) : content.kind === 'NO_ADDRESS' ? (
                <Strip>
                    {(titleId) => (
                        <>
                            <div>
                                <Title id={titleId} />
                                <p>{SECOND_STEP_NOTICE_TEXT.noAddress}</p>
                            </div>
                            <div>
                                <LaterButton onLater={onLater} />
                            </div>
                        </>
                    )}
                </Strip>
            ) : (
                <CheckAddress
                    // A corrected address starts over with its own code, also when its masked
                    // form reads the same as before.
                    key={`${content.channel}:${content.hint}:${contactChanges}`}
                    content={content}
                    onConfirmed={() => onConfirmed(content.channel, content.hint)}
                    onRefused={() =>
                        void queryClient.invalidateQueries({ queryKey: SECOND_STEP_STATUS_KEY })
                    }
                    onUseApp={() => setSecurityOpen(true)}
                    onLater={onLater}
                />
            );
    }

    return (
        <>
            {strip}
            {/* Outside the strip: turning the app on ends the notice while the new recovery codes,
                shown once, are still on this panel. */}
            <Sheet open={securityOpen} onOpenChange={setSecurityOpen}>
                <SheetContent
                    aria-describedby={undefined}
                    className="pt-safe-6 w-full overflow-y-auto bg-primary-50 p-4 sm:max-w-xl md:p-8"
                >
                    <SheetTitle className="mb-6 text-primary-500">Sign-in security</SheetTitle>
                    <SignInSecuritySection />
                </SheetContent>
            </Sheet>
        </>
    );
}
