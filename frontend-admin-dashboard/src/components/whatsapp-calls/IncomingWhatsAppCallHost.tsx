import { useCallback, useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useNavigate } from '@tanstack/react-router';
import { toast } from 'sonner';
import { Phone, PhoneDisconnect, User } from '@phosphor-icons/react';
import { MyDialog } from '@/components/design-system/dialog';
import { MyButton } from '@/components/design-system/button';
import { getInstituteId } from '@/constants/helper';
import { useInboxStore } from '@/routes/communication/inbox/-stores/inbox-store';
import {
    CallApiError,
    getMissedCalls,
    getRingingCalls,
    rejectCall,
    type WhatsAppCall,
} from '@/routes/communication/inbox/-services/call-api';
import { CallDialog } from '@/routes/communication/inbox/-components/call-dialog';
import { startRinging, stopRinging, primeCallSound } from '@/routes/communication/inbox/-utils/call-sound';
import {
    ensureNotificationPermission,
    notifyIncomingCall,
} from '@/routes/communication/inbox/-utils/call-notify';

/** Looking for a ringing call. Fast while one rings (so it clears at once), relaxed otherwise. */
const IDLE_POLL_MS = 8000;
const RINGING_POLL_MS = 2000;
/** A call rings for 30-60 s, so one created this long before the newest alert can still be pending. */
const MISSED_OVERLAP_MS = 120_000;
const FIRST_LOOKBACK_MS = 24 * 3600 * 1000;
const KEEP_ALERTED_IDS = 100;

interface MissedState {
    /** Newest call time (epoch ms) we have already alerted about. */
    t: number;
    /** Call ids already alerted, so the overlap window never alerts twice. */
    ids: string[];
}

const storageKey = (instituteId: string) => `wa-missed-calls:${instituteId}`;

function readMissedState(instituteId: string): MissedState {
    try {
        const raw = JSON.parse(localStorage.getItem(storageKey(instituteId)) ?? 'null');
        if (raw && typeof raw.t === 'number' && Array.isArray(raw.ids)) return raw;
    } catch {
        // Unreadable or no storage: behave as a first visit.
    }
    return { t: Date.now() - FIRST_LOOKBACK_MS + MISSED_OVERLAP_MS, ids: [] };
}

function writeMissedState(instituteId: string, state: MissedState) {
    try {
        localStorage.setItem(storageKey(instituteId), JSON.stringify(state));
    } catch {
        // Private mode / storage full: the alert may repeat after a reload, which is harmless.
    }
}

const digits = (value: string) => value.replace(/\D/g, '');

/**
 * Mounted once in the admin layout, so it works on every page, not only the Inbox.
 *
 * - A learner's call rings: a popup with Answer / Decline, a ringtone, and (when the tab is in the
 *   background and the browser allows it) a desktop notification.
 * - A call nobody answered: an alert with a button that opens that chat. This also covers calls
 *   that rang while no one had the portal open: the next page load lists them.
 *
 * Whoever answers first takes the call; the others' popups close by themselves when it stops ringing.
 */
export function IncomingWhatsAppCallHost() {
    const { t } = useTranslation('communicationCall');
    const instituteId = getInstituteId() || '';
    const navigate = useNavigate();
    const conversations = useInboxStore((s) => s.conversations);

    const [ringing, setRinging] = useState<WhatsAppCall[]>([]);
    const [dismissed, setDismissed] = useState<string[]>([]);
    const [answering, setAnswering] = useState<WhatsAppCall | null>(null);
    // Calls this person answered or declined themselves: not "missed", and no notification for them.
    const handled = useRef<Set<string>>(new Set());

    // The loop below runs for the life of the page; read the latest translator and names from refs.
    const tRef = useRef(t);
    tRef.current = t;
    const namesRef = useRef(conversations);
    namesRef.current = conversations;
    const navigateRef = useRef(navigate);
    navigateRef.current = navigate;

    const nameFor = useCallback(
        (phone: string) =>
            conversations.find((c) => digits(c.phone) === digits(phone))?.senderName,
        [conversations]
    );

    useEffect(() => {
        if (!instituteId) return undefined;
        primeCallSound();

        let stopped = false;
        let timer: ReturnType<typeof setTimeout> | null = null;
        const followUps: ReturnType<typeof setTimeout>[] = [];
        const known = new Map<string, WhatsAppCall>();

        const who = (phone: string) =>
            namesRef.current.find((c) => digits(c.phone) === digits(phone))?.senderName || phone;

        const announceMissed = (calls: WhatsAppCall[]) => {
            const open = (phone?: string) =>
                navigateRef.current({
                    to: '/communication/inbox',
                    search: phone ? { phone } : {},
                });
            if (calls.length === 1) {
                const call = calls[0]!;
                toast.warning(tRef.current('missed.title'), {
                    description: tRef.current('missed.from', { who: who(call.phone) }),
                    duration: 20_000,
                    action: { label: tRef.current('missed.open'), onClick: () => open(call.phone) },
                });
                return;
            }
            toast.warning(tRef.current('missed.titleMany', { count: calls.length }), {
                description: tRef.current('missed.fromMany', {
                    who: calls
                        .slice(0, 3)
                        .map((c) => who(c.phone))
                        .join(', '),
                }),
                duration: 20_000,
                action: { label: tRef.current('missed.open'), onClick: () => open() },
            });
        };

        const checkMissed = async () => {
            try {
                const state = readMissedState(instituteId);
                const found = await getMissedCalls(instituteId, state.t - MISSED_OVERLAP_MS);
                const fresh = found.filter((c) => !state.ids.includes(c.id));
                if (stopped || fresh.length === 0) return;
                const newest = Math.max(
                    state.t,
                    ...fresh.map((c) => Date.parse(c.createdAt ?? '') || 0)
                );
                writeMissedState(instituteId, {
                    t: newest,
                    ids: [...state.ids, ...fresh.map((c) => c.id)].slice(-KEEP_ALERTED_IDS),
                });
                announceMissed(fresh);
            } catch {
                // The next call that goes unanswered (or the next page load) checks again.
            }
        };

        const tick = async () => {
            let delay = IDLE_POLL_MS;
            try {
                const calls = await getRingingCalls(instituteId);
                if (stopped) return;
                const ids = new Set(calls.map((c) => c.id));

                // A call that stopped ringing without this person touching it: answered by a
                // colleague, or missed. Ask the server which, shortly after (the final status
                // arrives from WhatsApp a moment later).
                let vanished = false;
                for (const id of [...known.keys()]) {
                    if (ids.has(id)) continue;
                    known.delete(id);
                    if (!handled.current.has(id)) vanished = true;
                }
                if (vanished) {
                    followUps.push(setTimeout(checkMissed, 1500), setTimeout(checkMissed, 6000));
                }

                for (const call of calls) {
                    if (known.has(call.id)) continue;
                    known.set(call.id, call);
                    notifyIncomingCall(
                        tRef.current('notification.title', { who: who(call.phone) }),
                        tRef.current('notification.body'),
                        call.id
                    );
                }

                setRinging(calls);
                if (calls.length > 0) delay = RINGING_POLL_MS;
            } catch (err) {
                // 403 / 404: a backend without calling, or a role that may not take calls.
                // Asking again every few seconds would only fill the logs.
                const status = err instanceof CallApiError ? err.status : undefined;
                if (status === 403 || status === 404) return;
            }
            if (!stopped) timer = setTimeout(tick, delay);
        };

        void tick();
        void checkMissed();
        return () => {
            stopped = true;
            if (timer) clearTimeout(timer);
            followUps.forEach(clearTimeout);
        };
    }, [instituteId]);

    const current = ringing.find((c) => !dismissed.includes(c.id));
    const waiting = ringing.filter((c) => !dismissed.includes(c.id)).length - 1;
    const showing = !!current && !answering;

    // The ringtone follows the popup: it rings while there is a call to answer, and stops the
    // moment it is answered, declined, closed or has stopped ringing.
    useEffect(() => {
        if (showing) startRinging();
        else stopRinging();
        return () => stopRinging();
    }, [showing]);

    const decline = (call: WhatsAppCall) => {
        handled.current.add(call.id);
        setDismissed((list) => [...list, call.id]);
        rejectCall(instituteId, call.id).catch(() => undefined);
    };

    const answer = (call: WhatsAppCall) => {
        handled.current.add(call.id);
        ensureNotificationPermission();
        setAnswering(call);
    };

    return (
        <>
            {current && !answering && (
                <MyDialog
                    heading={t('incoming.popupTitle')}
                    open
                    // Closing the popup is "not now", not "no": it keeps ringing for colleagues.
                    onOpenChange={(open) => {
                        if (!open) setDismissed((list) => [...list, current.id]);
                    }}
                    dialogWidth="max-w-sm"
                >
                    <div className="flex flex-col items-center gap-4 py-2 text-center">
                        <div className="flex size-16 animate-pulse items-center justify-center rounded-full bg-success-100">
                            <User size={30} className="text-success-700" />
                        </div>
                        <div className="min-w-0">
                            <p className="truncate text-subtitle font-semibold text-neutral-800">
                                {nameFor(current.phone) || current.phone}
                            </p>
                            {nameFor(current.phone) && (
                                <p className="text-caption text-neutral-500">{current.phone}</p>
                            )}
                        </div>
                        <p className="flex items-center gap-1.5 text-caption text-neutral-600">
                            <Phone size={14} weight="fill" className="text-success-700" />
                            {t('incoming.ringing')}
                        </p>
                        {waiting > 0 && (
                            <p className="text-caption text-neutral-500">
                                {t('incoming.more', { count: waiting })}
                            </p>
                        )}
                        <div className="flex items-center gap-3">
                            <MyButton
                                buttonType="secondary"
                                scale="large"
                                onClick={() => decline(current)}
                            >
                                <PhoneDisconnect size={18} />
                                {t('incoming.decline')}
                            </MyButton>
                            <MyButton
                                buttonType="primary"
                                scale="large"
                                onClick={() => answer(current)}
                            >
                                <Phone size={18} weight="fill" />
                                {t('incoming.accept')}
                            </MyButton>
                        </div>
                    </div>
                </MyDialog>
            )}
            {answering && (
                <CallDialog
                    phone={answering.phone}
                    name={nameFor(answering.phone)}
                    incoming={answering}
                    onClose={() => setAnswering(null)}
                />
            )}
        </>
    );
}
