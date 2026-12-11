import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Phone, PhoneDisconnect } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { getInstituteId } from '@/constants/helper';
import { useInboxStore } from '../-stores/inbox-store';
import {
    CallApiError,
    getRingingCalls,
    rejectCall,
    type WhatsAppCall,
} from '../-services/call-api';
import { CallDialog } from './call-dialog';

const POLL_MS = 4000;

const digits = (value: string) => value.replace(/\D/g, '');

/**
 * "X is calling" strip at the top of the Inbox. A learner who taps the call button in their chat
 * rings every counsellor who has the Inbox open; whoever picks up takes the call. Only the Inbox
 * listens, so a call placed while nobody has it open goes unanswered and shows as a missed call.
 */
export function IncomingCallBar() {
    const { t } = useTranslation('communicationCall');
    const instituteId = getInstituteId() || '';
    const conversations = useInboxStore((s) => s.conversations);
    const [ringing, setRinging] = useState<WhatsAppCall[]>([]);
    const [answering, setAnswering] = useState<WhatsAppCall | null>(null);
    // Calls this person turned away: do not show them again while they keep ringing.
    const dismissed = useRef<Set<string>>(new Set());

    useEffect(() => {
        if (!instituteId) return undefined;
        let stopped = false;
        let timer: ReturnType<typeof setInterval> | null = null;
        const stop = () => {
            stopped = true;
            if (timer) clearInterval(timer);
        };
        const load = async () => {
            // Nobody is looking at a background tab, and a ringing call outlives 90 s of nothing.
            if (stopped || document.hidden) return;
            try {
                const calls = await getRingingCalls(instituteId);
                if (!stopped) setRinging(calls.filter((c) => !dismissed.current.has(c.id)));
            } catch (err) {
                // 403/404: a backend that has no calling yet, or a role that may not take calls.
                // Asking again every few seconds would only fill the error logs.
                const status = err instanceof CallApiError ? err.status : undefined;
                if (status === 403 || status === 404) stop();
                // Anything else is a missed poll: the bar just shows up a few seconds later.
            }
        };
        void load();
        timer = setInterval(load, POLL_MS);
        return stop;
    }, [instituteId]);

    const nameFor = (phone: string) =>
        conversations.find((c) => digits(c.phone) === digits(phone))?.senderName;

    const decline = (call: WhatsAppCall) => {
        dismissed.current.add(call.id);
        setRinging((list) => list.filter((c) => c.id !== call.id));
        rejectCall(instituteId, call.id).catch(() => undefined);
    };

    const accept = (call: WhatsAppCall) => {
        dismissed.current.add(call.id);
        setRinging((list) => list.filter((c) => c.id !== call.id));
        setAnswering(call);
    };

    return (
        <>
            {ringing.map((call) => (
                <div
                    key={call.id}
                    className="flex shrink-0 items-center justify-between gap-3 border-b border-green-200 bg-green-50 px-4 py-2"
                >
                    <div className="flex min-w-0 items-center gap-2">
                        <Phone size={18} weight="fill" className="shrink-0 animate-pulse text-green-700" />
                        <p className="truncate text-body text-green-800">
                            {t('incoming.calling', { who: nameFor(call.phone) || call.phone })}
                        </p>
                    </div>
                    <div className="flex shrink-0 items-center gap-2">
                        <MyButton buttonType="secondary" scale="small" onClick={() => decline(call)}>
                            <PhoneDisconnect size={14} />
                            {t('incoming.decline')}
                        </MyButton>
                        <MyButton buttonType="primary" scale="small" onClick={() => accept(call)}>
                            <Phone size={14} weight="fill" />
                            {t('incoming.accept')}
                        </MyButton>
                    </div>
                </div>
            ))}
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
