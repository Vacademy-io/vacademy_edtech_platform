// components/SessionWaitingRoom.tsx
/* eslint-disable */
// @ts-nocheck
import { createPresenterSse } from '../utils/presenterSseCore';
import { isStreamKeyRefused, presenterStreamUrl } from '../utils/presenterAuth';
import { isActiveParticipant, sortParticipantsActiveFirst } from '../utils/liveSession';
import React, { useEffect, useState, useRef, useCallback } from 'react';
import QRCodeStyling from 'qr-code-styling';
import { Button } from '@/components/ui/button';
import {
    ArrowLeft,
    Copy,
    PlayCircle,
    CircleNotch,
    WifiHigh,
    WifiSlash,
} from '@phosphor-icons/react';
import { toast } from 'sonner';
import { ScrollArea } from '@/components/ui/scroll-area';
import { actionName } from '@/lib/action-names';

interface Participant {
    username: string;
    user_id?: string | null;
    name?: string | null;
    email?: string | null;
    status: string;
    joined_at?: string;
}

interface SessionDetails {
    session_id: string;
    invite_code: string;
    title?: string;
    [key: string]: any;
}

interface WaitingRoomProps {
    sessionDetails: SessionDetails;
    onStartVolt: () => void;
    onCancelSession: () => void;
    isStarting?: boolean;
}

const qrCodeInstance = new QRCodeStyling({
    width: 220,
    height: 220,
    type: 'svg',
    dotsOptions: { color: '#1E293B', type: 'rounded' },
    backgroundOptions: { color: 'transparent' },
    imageOptions: { crossOrigin: 'anonymous', margin: 5, imageSize: 0.2 },
    cornersSquareOptions: { type: 'extra-rounded', color: '#F97316' },
    cornersDotOptions: { type: 'dot', color: '#EA580C' },
});


export const WaitingRoom: React.FC<WaitingRoomProps> = ({
    sessionDetails,
    onStartVolt,
    onCancelSession,
    isStarting,
}) => {
    const [participants, setParticipants] = useState<Participant[]>([]);
    const [sseStatus, setSseStatus] = useState<'connecting' | 'connected' | 'disconnected'>(
        'connecting'
    );
    const qrRef = useRef<HTMLDivElement>(null);

    const { session_id: sessionId, invite_code: inviteCode } = sessionDetails;
    const voltTitle =
        sessionDetails.title || sessionDetails.slides?.title || 'Live Session Starting Soon';
            const invitationLink = `https://${import.meta.env.VITE_ENGAGE_DOMAIN || 'engage.vacademy.io'}/${inviteCode}`;

    useEffect(() => {
        if (qrRef.current && invitationLink) {
            qrCodeInstance.update({ data: invitationLink });
            qrRef.current.innerHTML = '';
            qrCodeInstance.append(qrRef.current);
        }
    }, [invitationLink]);

    useEffect(() => {
        if (!sessionId) {
            setSseStatus('disconnected');
            return;
        }
        setParticipants([]);
        // Presenter stream with the presenter key (?presenter_token=), reconnecting with
        // backoff. The live view opens its own stream after Start (one at a time).
        const connection = createPresenterSse(
            sessionId,
            {
                onParticipants: (list) => setParticipants(list as Participant[]),
                onStatus: (status) =>
                    setSseStatus(
                        status === 'connected'
                            ? 'connected'
                            : status === 'closed'
                              ? 'disconnected'
                              : 'connecting'
                    ),
                onRefused: () =>
                    toast.error('This browser can no longer control that live session.'),
            },
            { streamUrl: presenterStreamUrl, isStreamKeyRefused, logTag: '[WaitingRoom]' }
        );
        return () => {
            connection.close();
            setSseStatus('disconnected');
        };
    }, [sessionId]);

    const handleCopy = useCallback((text: string, type: string) => {
        if (navigator.clipboard) {
            navigator.clipboard
                .writeText(text)
                .then(() => toast.success(`${type} copied`))
                .catch(() => toast.error(`Failed to copy ${type}.`));
        } else {
            toast.info('Clipboard access is not available in this browser/context.');
        }
    }, []);

    const SseConnectionDisplay = () => {
        let statusText = '';
        let IconComponent = CircleNotch;
        let iconClass = 'animate-spin';

        switch (sseStatus) {
            case 'connecting':
                statusText = 'Connecting for live updates...';
                IconComponent = CircleNotch;
                iconClass = 'animate-spin text-neutral-500';
                break;
            case 'connected':
                statusText = 'Live Updates Active';
                IconComponent = WifiHigh;
                iconClass = 'text-success-600';
                break;
            case 'disconnected':
                statusText = 'Updates Disconnected - Retrying...';
                IconComponent = WifiSlash;
                iconClass = 'text-danger-600';
                break;
        }
        return (
            <div
                className="mx-auto mt-2 flex max-w-fit items-center gap-1.5 text-caption"
            >
                <IconComponent size={14} className={iconClass} aria-hidden />
                <span className="text-neutral-600">{statusText}</span>
            </div>
        );
    };

    return (
        <div className="flex h-screen w-full flex-col overflow-y-auto bg-neutral-50">
            <div className="p-4">
                <Button variant="outline" onClick={onCancelSession}>
                    <ArrowLeft size={16} /> Back to Editor
                </Button>
            </div>

            <div className="mx-auto w-full max-w-4xl px-4 pb-10">
                <header className="mb-6 text-center">
                    <h1 className="text-h2 text-neutral-900">{voltTitle}</h1>
                    <p className="mt-0.5 text-body text-neutral-600">
                        Waiting for participants to join...
                    </p>
                    <SseConnectionDisplay />
                </header>

                <div className="grid grid-cols-1 overflow-hidden rounded-xl border border-neutral-200 bg-white md:grid-cols-2 md:divide-x md:divide-neutral-200">
                    <section className="flex flex-col items-center gap-4 p-6">
                        <h2 className="text-subtitle font-semibold text-neutral-900">
                            Invite Participants
                        </h2>
                        <div
                            ref={qrRef}
                            className="overflow-hidden rounded-lg border border-neutral-200 bg-white p-1"
                        />
                        <div className="w-full space-y-3">
                            <p className="text-center text-body text-neutral-600">
                                Scan QR or share link/code:
                            </p>
                            <div className="flex h-9 items-center gap-1 rounded-lg border border-neutral-300 bg-white pe-1 ps-3 focus-within:ring-2 focus-within:ring-ring/40">
                                <input
                                    type="text"
                                    readOnly
                                    aria-label="Invite link"
                                    value={invitationLink}
                                    className="min-w-0 grow select-all truncate bg-transparent text-body text-neutral-800 focus:outline-none"
                                    onClick={(e) => (e.target as HTMLInputElement).select()}
                                />
                                <Button
                                    title={actionName('copy')}
                                    size="icon"
                                    variant="ghost"
                                    onClick={() => handleCopy(invitationLink, 'Link')}
                                    className="size-7"
                                >
                                    <Copy size={16} />
                                </Button>
                            </div>
                            <p className="flex items-center justify-center gap-2 text-body text-neutral-600">
                                Code:
                                <strong className="select-all text-h2 tracking-wider text-neutral-900">
                                    {inviteCode}
                                </strong>
                                <Button
                                    title={actionName('copy')}
                                    size="icon"
                                    variant="ghost"
                                    onClick={() => handleCopy(inviteCode, 'Code')}
                                    className="size-8"
                                >
                                    <Copy size={16} />
                                </Button>
                            </p>
                        </div>
                    </section>

                    <section className="flex flex-col border-t border-neutral-200 md:border-t-0">
                        <h2 className="border-b border-neutral-100 px-6 py-4 text-subtitle font-semibold text-neutral-900">
                            Joined{' '}
                            <span className="font-normal tabular-nums text-neutral-600">
                                {participants.filter(isActiveParticipant).length}
                            </span>
                        </h2>
                        <ScrollArea className="h-64 md:h-auto md:min-h-64 md:flex-1">
                            {participants.length === 0 && (
                                <div className="flex min-h-64 flex-col items-center justify-center px-6 text-center">
                                    {sseStatus === 'connecting' ? (
                                        <>
                                            <CircleNotch
                                                size={20}
                                                className="mb-2 animate-spin text-neutral-500"
                                            />
                                            <p className="text-body text-neutral-600">
                                                Loading participants...
                                            </p>
                                        </>
                                    ) : (
                                        <>
                                            <p className="text-body font-medium text-neutral-900">
                                                No one has joined yet.
                                            </p>
                                            <p className="mt-0.5 text-caption text-neutral-600">
                                                Share invite details to get started!
                                            </p>
                                        </>
                                    )}
                                </div>
                            )}
                            {participants.length > 0 && (
                                <ul className="divide-y divide-neutral-100">
                                    {sortParticipantsActiveFirst(participants).map((p, index) => (
                                        <li
                                            key={p.user_id || p.username + index}
                                            className={`flex items-center justify-between gap-3 px-6 py-2.5 text-body ${isActiveParticipant(p) ? 'text-neutral-900' : 'text-neutral-500'}`}
                                        >
                                            <span className="truncate font-medium" title={p.username}>
                                                {p.name || p.username}
                                            </span>
                                            <span className="shrink-0 text-caption">
                                                {isActiveParticipant(p) ? 'Joined' : 'Left'}
                                            </span>
                                        </li>
                                    ))}
                                </ul>
                            )}
                        </ScrollArea>
                        <div className="border-t border-neutral-100 p-4">
                            <Button
                                onClick={onStartVolt}
                                disabled={isStarting || sseStatus === 'connecting'}
                                size="lg"
                                className="w-full"
                            >
                                {isStarting ? (
                                    <CircleNotch size={18} className="animate-spin" />
                                ) : (
                                    <PlayCircle size={18} />
                                )}
                                {isStarting ? 'Starting Session...' : 'Start Volt'}
                            </Button>
                        </div>
                    </section>
                </div>
                <p className="mt-4 text-center text-caption text-neutral-600">
                    All connections are secure. Waiting for you to start the session.
                </p>
            </div>
        </div>
    );
};
