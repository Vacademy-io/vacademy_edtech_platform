import { useCallback, useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import {
    CircleNotch,
    Microphone,
    MicrophoneSlash,
    Phone,
    PhoneDisconnect,
    User,
    WarningCircle,
} from '@phosphor-icons/react';
import { MyDialog } from '@/components/design-system/dialog';
import { MyButton } from '@/components/design-system/button';
import { getInstituteId } from '@/constants/helper';
import { getSessionWindow } from '../-services/inbox-api';
import { useInboxStore } from '../-stores/inbox-store';
import { ensureNotificationPermission } from '../-utils/call-notify';
import {
    CallApiError,
    FINISHED_STATUSES,
    acceptCall,
    enableCalling,
    getCall,
    getCallingEligibility,
    requestCallPermission,
    startCall,
    terminateCall,
    type CallingEligibility,
    type WhatsAppCall,
} from '../-services/call-api';
import {
    applyAnswer,
    browserCanCall,
    createAnswerSdp,
    createOfferSdp,
    createPeer,
    formatDuration,
    getMicrophone,
    stopPeer,
} from '../-utils/webrtc-call';
import { Initials } from '@/components/design-system/initials';

type Phase =
    | 'checking'
    | 'unavailable'
    | 'needEnable'
    | 'needPermission'
    | 'needTemplate'
    | 'waitingPermission'
    | 'ready'
    | 'connecting'
    | 'ringing'
    | 'inCall'
    | 'ended'
    | 'error';

const ACTIVE_PHASES: Phase[] = ['connecting', 'ringing', 'inCall'];
const POLL_CALL_MS = 1000;
const POLL_PERMISSION_MS = 4000;
/** A call nobody picks up is hung up after this long (WhatsApp rings 30-60 s). */
const RING_TIMEOUT_MS = 75_000;

interface Props {
    phone: string;
    name?: string;
    /** Set when answering a call the learner placed; omit to ring them. */
    incoming?: WhatsAppCall;
    onClose: () => void;
}

/**
 * One WhatsApp call, start to finish. Outgoing: check the number can call -> get the learner's
 * permission if we have none -> ring. Incoming: answer the call that was ringing. The audio runs
 * browser <-> WhatsApp; this component only drives it and shows where it is.
 */
export function CallDialog({ phone, name, incoming, onClose }: Props) {
    const { t } = useTranslation('communicationCall');
    const instituteId = getInstituteId() || '';

    const [phase, setPhase] = useState<Phase>(incoming ? 'connecting' : 'checking');
    const [eligibility, setEligibility] = useState<CallingEligibility | null>(null);
    const [error, setError] = useState<{ code: string; message: string } | null>(null);
    const [seconds, setSeconds] = useState(0);
    const [muted, setMuted] = useState(false);
    const [outcome, setOutcome] = useState<WhatsAppCall | null>(null);

    const phaseRef = useRef<Phase>(phase);
    const pcRef = useRef<RTCPeerConnection | null>(null);
    const micRef = useRef<MediaStream | null>(null);
    const audioRef = useRef<HTMLAudioElement | null>(null);
    const callIdRef = useRef<string | null>(null);
    const pollRef = useRef<ReturnType<typeof setInterval> | null>(null);
    const remoteSetRef = useRef(false);
    const connectedAtRef = useRef<number | null>(null);
    const dialedAtRef = useRef<number>(0);
    const bootedRef = useRef(false);
    /** When the permission request went out; lets the server report a later refusal. */
    const askedAtRef = useRef<number | undefined>(undefined);
    const requestTemplatePicker = useInboxStore((s) => s.requestTemplatePicker);

    const go = useCallback((next: Phase) => {
        phaseRef.current = next;
        setPhase(next);
    }, []);

    const stopPolling = useCallback(() => {
        if (pollRef.current) clearInterval(pollRef.current);
        pollRef.current = null;
    }, []);

    const teardown = useCallback(() => {
        stopPolling();
        stopPeer(pcRef.current, micRef.current);
        pcRef.current = null;
        micRef.current = null;
        if (audioRef.current) audioRef.current.srcObject = null;
    }, [stopPolling]);

    const fail = useCallback(
        (err: unknown) => {
            teardown();
            let code = 'UNKNOWN';
            let message = '';
            if (err instanceof CallApiError) {
                code = err.code;
                message = err.message;
            } else if ((err as { name?: string })?.name === 'NotAllowedError') {
                code = 'MIC_DENIED';
            } else if ((err as { name?: string })?.name === 'NotFoundError') {
                code = 'MIC_MISSING';
            }
            setError({ code, message });
            go('error');
        },
        [teardown, go]
    );

    const finish = useCallback(
        (call: WhatsAppCall | null) => {
            teardown();
            setOutcome(call);
            go('ended');
        },
        [teardown, go]
    );

    /** Follow the call on our server until it ends, handing WhatsApp's answer to the browser. */
    const followCall = useCallback(
        (callId: string, outgoing: boolean) => {
            callIdRef.current = callId;
            dialedAtRef.current = Date.now();
            stopPolling();
            pollRef.current = setInterval(async () => {
                try {
                    const call = await getCall(instituteId, callId);
                    if (outgoing && call.sdpAnswer && pcRef.current && !remoteSetRef.current) {
                        remoteSetRef.current = true;
                        await applyAnswer(pcRef.current, call.sdpAnswer);
                    }
                    if (FINISHED_STATUSES.includes(call.status)) {
                        finish(call);
                        return;
                    }
                    if (call.status === 'ACCEPTED' && phaseRef.current !== 'inCall') {
                        connectedAtRef.current = Date.now();
                        go('inCall');
                    } else if (call.status === 'RINGING' && phaseRef.current === 'connecting') {
                        go('ringing');
                    }
                    if (
                        outgoing &&
                        phaseRef.current !== 'inCall' &&
                        Date.now() - dialedAtRef.current > RING_TIMEOUT_MS
                    ) {
                        terminateCall(instituteId, callId).catch(() => undefined);
                    }
                } catch {
                    // One failed poll is not the end of the call; the next one will say.
                }
            }, POLL_CALL_MS);
        },
        [instituteId, finish, go, stopPolling]
    );

    const attachRemoteAudio = useCallback((stream: MediaStream) => {
        if (audioRef.current) {
            audioRef.current.srcObject = stream;
            audioRef.current.play().catch(() => undefined);
        }
    }, []);

    const check = useCallback(
        async (quiet = false) => {
            try {
                const el = await getCallingEligibility(instituteId, phone, askedAtRef.current);
                setEligibility(el);
                if (!el.available) return go('unavailable');
                if (el.callingEnabled === false) return go('needEnable');
                if (el.callingEnabled == null && el.settingsError) {
                    setError({ code: 'SETTINGS', message: el.settingsError });
                    return go('error');
                }
                if (el.canStartCall) return go('ready');
                // WhatsApp accepted our request and then refused to deliver it (Meta says so on a
                // later webhook), so waiting for an Allow tap would never end.
                if (el.permissionRequestErrorCode) {
                    setError({
                        code: el.permissionRequestErrorCode,
                        message: el.permissionRequestErrorMessage || '',
                    });
                    return go('error');
                }
                // Nothing yet: either we have not asked, or we asked and they have not answered.
                if (quiet || phaseRef.current === 'waitingPermission') return;
                // The request is a message, and WhatsApp only delivers messages that are not
                // templates inside 24 hours of the person's last message.
                if (el.canRequestPermission !== false) {
                    const win = await getSessionWindow(phone, instituteId);
                    if (win && !win.open && !win.unknown) return go('needTemplate');
                }
                go('needPermission');
            } catch (err) {
                if (!quiet) fail(err);
            }
        },
        [instituteId, phone, go, fail]
    );

    const dial = useCallback(async () => {
        setError(null);
        go('connecting');
        try {
            const mic = await getMicrophone();
            micRef.current = mic;
            const pc = createPeer(mic, attachRemoteAudio);
            pcRef.current = pc;
            remoteSetRef.current = false;
            const sdp = await createOfferSdp(pc);
            const call = await startCall(instituteId, phone, sdp);
            followCall(call.id, true);
        } catch (err) {
            fail(err);
        }
    }, [instituteId, phone, attachRemoteAudio, followCall, fail, go]);

    const answer = useCallback(
        async (call: WhatsAppCall) => {
            try {
                if (!call.sdpOffer) throw new CallApiError('CALL_NOT_RINGING', '');
                const mic = await getMicrophone();
                micRef.current = mic;
                const pc = createPeer(mic, attachRemoteAudio);
                pcRef.current = pc;
                const sdp = await createAnswerSdp(pc, call.sdpOffer);
                await acceptCall(instituteId, call.id, sdp);
                connectedAtRef.current = Date.now();
                go('inCall');
                followCall(call.id, false);
            } catch (err) {
                fail(err);
            }
        },
        [instituteId, attachRemoteAudio, followCall, fail, go]
    );

    // Start once. (Strict mode mounts effects twice; a second dial would ring the learner twice.)
    useEffect(() => {
        if (bootedRef.current) return;
        bootedRef.current = true;
        ensureNotificationPermission();
        if (!browserCanCall()) {
            go('unavailable');
            return;
        }
        if (incoming) void answer(incoming);
        else void check();
    }, [incoming, answer, check, go]);

    // While waiting for the learner to tap Allow, look again every few seconds.
    useEffect(() => {
        if (phase !== 'waitingPermission') return undefined;
        const id = setInterval(() => void check(true), POLL_PERMISSION_MS);
        return () => clearInterval(id);
    }, [phase, check]);

    // Call timer.
    useEffect(() => {
        if (phase !== 'inCall') return undefined;
        const id = setInterval(() => {
            setSeconds(Math.floor((Date.now() - (connectedAtRef.current ?? Date.now())) / 1000));
        }, 500);
        return () => clearInterval(id);
    }, [phase]);

    // Leaving the page mid-call must not leave WhatsApp ringing or the microphone open.
    useEffect(
        () => () => {
            if (ACTIVE_PHASES.includes(phaseRef.current) && callIdRef.current) {
                terminateCall(instituteId, callIdRef.current).catch(() => undefined);
            }
            teardown();
        },
        [instituteId, teardown]
    );

    const hangUp = useCallback(() => {
        const id = callIdRef.current;
        if (id) terminateCall(instituteId, id).catch(() => undefined);
        finish(null);
    }, [instituteId, finish]);

    const toggleMute = () => {
        const next = !muted;
        micRef.current?.getAudioTracks().forEach((track) => (track.enabled = !next));
        setMuted(next);
    };

    const askPermission = async () => {
        try {
            askedAtRef.current = Date.now();
            await requestCallPermission(instituteId, phone, t('permission.requestText'));
            go('waitingPermission');
        } catch (err) {
            fail(err);
        }
    };

    const turnOnCalling = async () => {
        try {
            await enableCalling(instituteId);
            await check();
        } catch (err) {
            fail(err);
        }
    };

    const requestClose = () => {
        if (ACTIVE_PHASES.includes(phaseRef.current)) hangUp();
        onClose();
    };

    const title = name || phone;
    const errorText = error
        ? t(`errors.${error.code}`, { defaultValue: error.message || t('errors.UNKNOWN') })
        : '';

    return (
        <MyDialog
            heading={t('title')}
            open
            onOpenChange={(open) => {
                if (!open) requestClose();
            }}
            dialogWidth="max-w-sm"
        >
            <div className="flex flex-col items-center gap-4 py-2 text-center">
                {name ? (
                    <Initials name={name} className="size-16 text-title" />
                ) : (
                    <span
                        aria-hidden
                        className="flex size-16 items-center justify-center rounded-full bg-neutral-100 text-neutral-600"
                    >
                        <User size={30} />
                    </span>
                )}
                <div className="min-w-0">
                    <p className="truncate text-subtitle font-semibold text-neutral-800">{title}</p>
                    {name && <p className="text-caption text-neutral-500">{phone}</p>}
                </div>

                <StatusLine phase={phase} seconds={seconds} outcome={outcome} t={t} />

                {phase === 'error' && (
                    <div className="flex w-full items-start gap-2 rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-start">
                        <WarningCircle size={16} className="mt-0.5 shrink-0 text-red-600" />
                        <p className="text-caption text-red-700">{errorText}</p>
                    </div>
                )}

                {phase === 'unavailable' && (
                    <p className="text-caption text-neutral-600">
                        {browserCanCall()
                            ? eligibility?.unavailableReason || t('unavailable.noMeta')
                            : t('unavailable.browser')}
                    </p>
                )}

                {phase === 'needEnable' && (
                    <>
                        <p className="text-caption text-neutral-600">{t('needEnable.body')}</p>
                        <MyButton
                            buttonType="primary"
                            scale="medium"
                            onAsyncClick={turnOnCalling}
                            loadingText={t('needEnable.working')}
                        >
                            {t('needEnable.cta')}
                        </MyButton>
                    </>
                )}

                {phase === 'needPermission' && (
                    <>
                        <p className="text-caption text-neutral-600">
                            {eligibility?.canRequestPermission === false
                                ? t('permission.alreadyAsked')
                                : t('permission.body')}
                        </p>
                        {eligibility?.canRequestPermission !== false && (
                            <MyButton
                                buttonType="primary"
                                scale="medium"
                                onAsyncClick={askPermission}
                                loadingText={t('permission.asking')}
                            >
                                {t('permission.cta')}
                            </MyButton>
                        )}
                    </>
                )}

                {phase === 'needTemplate' && (
                    <>
                        <p className="text-caption text-neutral-600">{t('window.body')}</p>
                        <MyButton
                            buttonType="primary"
                            scale="medium"
                            onClick={() => {
                                onClose();
                                requestTemplatePicker();
                            }}
                        >
                            {t('window.cta')}
                        </MyButton>
                    </>
                )}

                {phase === 'waitingPermission' && (
                    <p className="text-caption text-neutral-600">{t('permission.waiting')}</p>
                )}

                {phase === 'ready' && (
                    <MyButton buttonType="primary" scale="large" onClick={() => void dial()}>
                        <Phone size={18} weight="fill" />
                        {t('ready.cta')}
                    </MyButton>
                )}

                {ACTIVE_PHASES.includes(phase) && (
                    <div className="flex items-center gap-3">
                        <button
                            type="button"
                            onClick={toggleMute}
                            disabled={phase !== 'inCall'}
                            title={muted ? t('active.unmute') : t('active.mute')}
                            className="flex size-11 items-center justify-center rounded-full bg-neutral-100 text-neutral-700 hover:bg-neutral-200 disabled:opacity-40"
                        >
                            {muted ? <MicrophoneSlash size={20} /> : <Microphone size={20} />}
                        </button>
                        <button
                            type="button"
                            onClick={hangUp}
                            title={t('active.hangUp')}
                            className="flex size-14 items-center justify-center rounded-full bg-red-600 text-white shadow hover:bg-red-700"
                        >
                            <PhoneDisconnect size={26} weight="fill" />
                        </button>
                    </div>
                )}

                {(phase === 'ended' || phase === 'error' || phase === 'unavailable' || phase === 'needTemplate') && (
                    <MyButton buttonType="secondary" scale="medium" onClick={onClose}>
                        {t('close')}
                    </MyButton>
                )}
                {phase === 'error' && error?.code !== 'MIC_DENIED' && !incoming && (
                    <button
                        type="button"
                        onClick={() => {
                            setError(null);
                            askedAtRef.current = undefined;
                            go('checking');
                            void check();
                        }}
                        className="text-caption text-primary-500 hover:underline"
                    >
                        {t('tryAgain')}
                    </button>
                )}

                {/* Remote audio. Not rendered with controls: it is the other side of the call. */}
                <audio ref={audioRef} autoPlay className="hidden" />
            </div>
        </MyDialog>
    );
}

function StatusLine({
    phase,
    seconds,
    outcome,
    t,
}: {
    phase: Phase;
    seconds: number;
    outcome: WhatsAppCall | null;
    t: (key: string, opts?: Record<string, unknown>) => string;
}) {
    if (phase === 'checking' || phase === 'connecting' || phase === 'ringing') {
        return (
            <p className="flex items-center gap-1.5 text-caption text-neutral-600">
                <CircleNotch size={14} className="animate-spin" />
                {t(`status.${phase}`)}
            </p>
        );
    }
    if (phase === 'inCall') {
        return (
            <p className="text-body font-medium tabular-nums text-green-700">
                {formatDuration(seconds)}
            </p>
        );
    }
    if (phase === 'ended') {
        const key = outcome ? `outcome.${outcome.status}` : 'outcome.COMPLETED';
        const detail =
            outcome?.status === 'COMPLETED' && outcome.durationSeconds
                ? ` · ${formatDuration(outcome.durationSeconds)}`
                : '';
        return <p className="text-caption text-neutral-600">{t(key) + detail}</p>;
    }
    return null;
}
