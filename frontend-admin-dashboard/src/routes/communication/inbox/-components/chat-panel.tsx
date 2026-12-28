import { useEffect, useMemo, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { useInboxStore } from '../-stores/inbox-store';
import type { InboxMessage } from '../-services/inbox-api';
import { getCallHistory, type WhatsAppCall } from '../-services/call-api';
import { getInstituteId } from '@/constants/helper';
import { CallDialog } from './call-dialog';
import { formatDuration } from '../-utils/webrtc-call';
import { WhatsAppTemplateButtons } from '@/components/shared/whatsapp/whatsapp-template-buttons';
import { MessageOriginIcon, messageOriginKey } from '@/components/shared/whatsapp/message-origin';
import { ReplyBox } from './reply-box';
import { DeliveryTicks, deliveryState } from './delivery-ticks';
import { formatMessageTime, groupMessagesByDay } from '../-utils/day-labels';
import { explainWhatsAppFailure } from '../-utils/whatsapp-errors';
import {
    ContactsCard,
    InboundMedia,
    LocationCard,
    ReactionPill,
    TemplateCategoryBadge,
    labelKey,
} from './inbound-content';
import {
    ChatCircle,
    User,
    Robot,
    ArrowUp,
    ArrowLeft,
    FileText,
    HandWaving,
    IdentificationCard,
    WarningCircle,
    ArrowClockwise,
    Phone,
    PhoneIncoming,
    PhoneOutgoing,
    PhoneX,
} from '@phosphor-icons/react';

interface Props {
    onLoadOlder: () => void;
    /** Re-run the message load after it failed. */
    onRetry: () => void;
    /** The lead's name in the CRM, when the chat belongs to one. */
    leadName?: string;
    /** Shows or hides the lead beside the chat; no button without it. */
    onToggleLead?: () => void;
    isLeadOpen?: boolean;
}

export function ChatPanel({ onLoadOlder, onRetry, leadName, onToggleLead, isLeadOpen }: Props) {
    const { t } = useTranslation('communicationChatPanel');
    const selectedPhone = useInboxStore((s) => s.selectedPhone);
    const selectPhone = useInboxStore((s) => s.selectPhone);
    const messages = useInboxStore((s) => s.messages);
    const conversations = useInboxStore((s) => s.conversations);
    const isLoading = useInboxStore((s) => s.isLoadingMessages);
    const hasMore = useInboxStore((s) => s.hasMoreMessages);
    const messagesError = useInboxStore((s) => s.messagesError);
    const messagesEndRef = useRef<HTMLDivElement>(null);
    const chatContainerRef = useRef<HTMLDivElement>(null);

    const selectedConvo = conversations.find((c) => c.phone === selectedPhone);
    const personName = leadName || selectedConvo?.senderName;

    const instituteId = getInstituteId() || '';
    const [callOpen, setCallOpen] = useState(false);
    const [calls, setCalls] = useState<WhatsAppCall[]>([]);

    // The conversation's calls, drawn in the thread between the messages. Reloaded when the chat
    // changes and when a call dialog closes (that call has just ended).
    useEffect(() => {
        setCalls([]);
    }, [selectedPhone]);

    useEffect(() => {
        if (!selectedPhone || !instituteId || callOpen) return undefined;
        let stale = false;
        getCallHistory(instituteId, selectedPhone)
            .then((rows) => {
                if (!stale) setCalls(rows);
            })
            .catch(() => undefined); // Older backend or no calling: the thread just has no call lines.
        return () => {
            stale = true;
        };
    }, [selectedPhone, instituteId, callOpen]);

    // A learner's reaction belongs ON the message it reacts to, the way WhatsApp draws it — not as
    // a bubble of its own reading "[reaction: 👍]". Reactions whose message is not loaded (older
    // than this page) stay in the thread as a one-line "reacted to …".
    const { reactionsByTarget, attachedReactionIds } = useMemo(
        () => collectReactions(messages),
        [messages]
    );

    // Day-by-day runs, so the thread carries "Today" / "Yesterday" / "Monday" separators the way
    // WhatsApp does instead of leaving every bubble with only a bare clock time.
    const dayGroups = useMemo(
        () =>
            groupMessagesByDay(
                withCalls(
                    messages.filter((m) => !attachedReactionIds.has(m.id)),
                    calls
                )
            ),
        [messages, attachedReactionIds, calls]
    );

    // Auto-scroll to bottom on new messages
    useEffect(() => {
        messagesEndRef.current?.scrollIntoView({ behavior: 'smooth' });
    }, [messages.length]);

    if (!selectedPhone) {
        return (
            <div className="flex-1 hidden md:flex items-center justify-center bg-gray-50">
                <div className="text-center text-gray-400">
                    <ChatCircle size={56} className="mx-auto mb-3 opacity-40" />
                    <p className="text-sm font-medium">{t('emptyState.title')}</p>
                    <p className="text-xs mt-1">{t('emptyState.subtitle')}</p>
                </div>
            </div>
        );
    }

    return (
        <div className="flex-1 flex flex-col bg-[#e5ddd5] min-w-0" /* design-lint-ignore: WhatsApp chat wallpaper */>
            {/* Chat header */}
            <div className="px-4 py-2.5 bg-white border-b flex items-center gap-3 shrink-0">
                <button
                    onClick={() => selectPhone(null)}
                    className="md:hidden p-1 -ml-1 rounded hover:bg-gray-100 text-gray-500 shrink-0"
                    title={t('backToConversations')}
                >
                    <ArrowLeft size={20} />
                </button>
                <div className="w-9 h-9 rounded-full bg-green-100 flex items-center justify-center shrink-0">
                    <User size={18} className="text-green-700" />
                </div>
                <div className="min-w-0">
                    <p className="text-sm font-semibold text-gray-800 truncate">
                        {personName || selectedPhone}
                    </p>
                    <p className="text-xs text-gray-400 truncate">
                        {personName ? selectedPhone : ''}
                        {selectedConvo?.userId && (
                            <span className="ms-2 text-blue-500">{t('idLabel', { id: selectedConvo.userId })}</span>
                        )}
                    </p>
                </div>
                <button
                    type="button"
                    onClick={() => setCallOpen(true)}
                    className="ms-auto shrink-0 rounded-full p-2 text-green-700 hover:bg-green-50"
                    title={t('callButton')}
                    aria-label={t('callButton')}
                >
                    <Phone size={20} weight="fill" />
                </button>
                {onToggleLead && (
                    <button
                        type="button"
                        onClick={onToggleLead}
                        aria-pressed={!!isLeadOpen}
                        className={`shrink-0 rounded-full p-2 ${
                            isLeadOpen
                                ? 'bg-primary-50 text-primary-600'
                                : 'text-neutral-500 hover:bg-neutral-100'
                        }`}
                        title={t('leadButton')}
                        aria-label={t('leadButton')}
                    >
                        <IdentificationCard size={20} />
                    </button>
                )}
            </div>
            {callOpen && (
                <CallDialog
                    phone={selectedPhone}
                    name={personName}
                    onClose={() => setCallOpen(false)}
                />
            )}

            {/* The chatbot stepped aside on this conversation — say so, and say why, so the
                admin knows what they are answering before scrolling the thread. Keyed on the
                escalation itself: awaitingReply is true for any chat the person spoke last on, and
                this banner has a reason to show only when the bot actually handed over. */}
            {!!selectedConvo?.escalationId && (
                <div className="flex items-start gap-2 border-b border-amber-200 bg-amber-50 px-4 py-2 shrink-0">
                    <HandWaving size={16} className="mt-0.5 shrink-0 text-amber-600" />
                    <div className="min-w-0 text-xs text-amber-800">
                        <p className="font-medium">{t('escalation.title')}</p>
                        <p className="text-amber-700">{escalationReasonText(selectedConvo.escalationReason, t)}</p>
                        {selectedConvo.escalationMessage && (
                            <p className="mt-0.5 whitespace-pre-line italic text-amber-700">
                                {escalationQuoteText(selectedConvo.escalationReason, selectedConvo.escalationMessage, t)}
                            </p>
                        )}
                    </div>
                </div>
            )}

            {/* Messages area */}
            <div ref={chatContainerRef} className="flex-1 overflow-y-auto px-4 py-3 space-y-2">
                {/* A load that failed says so and offers the retry, rather than leaving an empty
                    thread that reads as "this person never wrote to you". */}
                {messagesError && (
                    <div className="mx-auto max-w-md rounded-lg border border-red-200 bg-red-50 px-3 py-2">
                        <p className="flex items-center gap-1.5 text-xs font-medium text-red-700">
                            <WarningCircle size={14} /> {messagesError.title}
                        </p>
                        {messagesError.detail && (
                            <p className="mt-0.5 text-caption text-red-600">{messagesError.detail}</p>
                        )}
                        <button
                            onClick={onRetry}
                            disabled={isLoading}
                            className="mt-1.5 inline-flex items-center gap-1 rounded-md bg-white px-2 py-1 text-caption font-medium text-red-700 shadow-sm hover:bg-red-100 disabled:opacity-60"
                        >
                            <ArrowClockwise size={12} />
                            {isLoading ? t('loadError.retrying') : t('loadError.tryAgain')}
                        </button>
                    </div>
                )}

                {/* Load older button */}
                {hasMore && !messagesError && messages.length > 0 && (
                    <div className="text-center py-2">
                        <button
                            onClick={onLoadOlder}
                            disabled={isLoading}
                            className="text-xs px-3 py-1 bg-white rounded-full shadow text-gray-500 hover:bg-gray-50 inline-flex items-center gap-1"
                        >
                            <ArrowUp size={12} />
                            {isLoading ? t('loadOlder.loading') : t('loadOlder.cta')}
                        </button>
                    </div>
                )}

                {!isLoading && !messagesError && messages.length === 0 && (
                    <p className="py-10 text-center text-xs text-gray-500">
                        {t('noMessages')}
                    </p>
                )}

                {dayGroups.map((group) => (
                    <div key={group.key || 'undated'} className="space-y-2">
                        {group.label && (
                            // Deliberately in flow rather than sticky: a floating pill sits on top
                            // of whatever scrolls under it, and it was covering the middle of a
                            // message — including the join link in a reminder.
                            <div className="flex justify-center py-1">
                                <span className="rounded-full bg-white/90 px-3 py-0.5 text-caption font-medium uppercase tracking-wide text-gray-500 shadow-sm">
                                    {group.label}
                                </span>
                            </div>
                        )}

                        {group.messages.map((msg, i) =>
                            isCallItem(msg) ? (
                                <CallLine key={msg.id} call={msg.call} />
                            ) : msg.messageKind === 'reaction' ? (
                                <ReactionLine key={msg.id || `${group.key}-${i}`} msg={msg} />
                            ) : (
                                <MessageBubble
                                    key={msg.id || `${group.key}-${i}`}
                                    msg={msg}
                                    reaction={reactionsByTarget.get(msg.id)}
                                />
                            )
                        )}
                    </div>
                ))}

                <div ref={messagesEndRef} />
            </div>

            {/* Reply box */}
            <ReplyBox phone={selectedPhone} />
        </div>
    );
}

/** A call drawn in the thread. Shares `timestamp` with messages so day grouping treats it alike. */
interface CallItem {
    id: string;
    timestamp: string;
    call: WhatsAppCall;
}

function isCallItem(item: InboxMessage | CallItem): item is CallItem {
    return 'call' in item;
}

/** Slot each call between the messages by time, leaving the messages' own order untouched. */
function withCalls(messages: InboxMessage[], calls: WhatsAppCall[]): (InboxMessage | CallItem)[] {
    if (calls.length === 0) return messages;
    const out: (InboxMessage | CallItem)[] = [...messages];
    const oldestFirst = [...calls].sort(
        (a, b) => Date.parse(a.createdAt ?? '') - Date.parse(b.createdAt ?? '')
    );
    for (const call of oldestFirst) {
        const at = Date.parse(call.startedAt ?? call.createdAt ?? '');
        if (Number.isNaN(at)) continue;
        const item: CallItem = {
            id: `call-${call.id}`,
            timestamp: call.startedAt ?? call.createdAt ?? '',
            call,
        };
        const index = out.findIndex((m) => Date.parse(m.timestamp) > at);
        if (index === -1) out.push(item);
        else out.splice(index, 0, item);
    }
    return out;
}

/** "Call · 02:31", "Missed call", "No answer" — one line, like WhatsApp's own call entries. */
function CallLine({ call }: { call: WhatsAppCall }) {
    const { t } = useTranslation('communicationCall');
    const missed = call.status === 'MISSED' || call.status === 'REJECTED' || call.status === 'FAILED';
    const Icon = missed
        ? PhoneX
        : call.direction === 'USER_INITIATED'
          ? PhoneIncoming
          : PhoneOutgoing;
    const duration =
        call.status === 'COMPLETED' && call.durationSeconds
            ? ` · ${formatDuration(call.durationSeconds)}`
            : '';
    return (
        <div className="flex justify-center">
            <p
                className={`flex items-center gap-1.5 rounded-full bg-white/90 px-3 py-1 text-caption shadow-sm ${
                    missed ? 'text-red-600' : 'text-gray-600'
                }`}
            >
                <Icon size={14} />
                {t(`line.${call.direction}.${call.status}`) + duration}
                <span className="text-gray-400">
                    {formatMessageTime(call.startedAt ?? call.createdAt ?? '')}
                </span>
            </p>
        </div>
    );
}

/**
 * Which emoji sits on which message. Oldest first, so a later reaction to the same message replaces
 * an earlier one, and an empty emoji (the learner took it back) removes it.
 */
function collectReactions(messages: InboxMessage[]): {
    reactionsByTarget: Map<string, string>;
    attachedReactionIds: Set<string>;
} {
    const present = new Set(messages.map((m) => m.id));
    const reactions = messages
        .filter(
            (m) =>
                m.messageKind === 'reaction' &&
                m.reactedToMessageId &&
                present.has(m.reactedToMessageId)
        )
        .sort((a, b) => (a.timestamp || '').localeCompare(b.timestamp || ''));
    const reactionsByTarget = new Map<string, string>();
    const attachedReactionIds = new Set<string>();
    for (const r of reactions) {
        attachedReactionIds.add(r.id);
        const target = r.reactedToMessageId as string;
        if (r.reactionEmoji) reactionsByTarget.set(target, r.reactionEmoji);
        else reactionsByTarget.delete(target);
    }
    return { reactionsByTarget, attachedReactionIds };
}

/** A reaction whose message is not on screen: "Reacted 👍 to “Attend for at least…”". */
function ReactionLine({ msg }: { msg: InboxMessage }) {
    const { t } = useTranslation('communicationChatPanel');
    const text = !msg.reactionEmoji
        ? t('inbound.reactionRemoved')
        : msg.reactedToPreview
          ? t('inbound.reactedTo', { emoji: msg.reactionEmoji, preview: msg.reactedToPreview })
          : t('inbound.reactedToMessage', { emoji: msg.reactionEmoji });
    return (
        <div className="flex justify-start">
            <p className="max-w-[65%] rounded-lg bg-white/80 px-3 py-1 text-caption text-gray-600 shadow-sm" /* design-lint-ignore */>
                {msg.senderName && (
                    <span className="font-medium text-green-700">{msg.senderName} </span>
                )}
                {text}
                <span className="ms-2 text-gray-400">{formatMessageTime(msg.timestamp)}</span>
            </p>
        </div>
    );
}

function MessageBubble({ msg, reaction }: { msg: InboxMessage; reaction?: string }) {
    // Also subscribes to the error catalog: explainWhatsAppFailure reads it through the i18n
    // singleton, so without this the bubble could render before it loads and keep raw keys.
    const { t } = useTranslation(['communicationChatPanel', 'communicationWhatsappErrors']);
    const failed = msg.deliveryStatus === 'FAILED';
    // The provider's verdict, said in words an admin can act on: "Re-engagement message (131047)"
    // becomes the 24-hour window, and an unrecognised code still shows the provider's exact text.
    const failure = failed ? explainWhatsAppFailure(msg.error) : null;
    // The explainer falls back to the words "Not delivered" when the provider's text was only a
    // code — the header already says that, so the line below it says what we know instead.
    const failureTitle = failure && failure.title !== t('notDelivered') ? failure.title : undefined;
    const originKey = messageOriginKey(msg.origin);
    const outgoing = msg.direction === 'OUTGOING';
    // Kinds with no text of their own that we still cannot draw — say what they were.
    const unrenderable =
        !outgoing && (msg.messageKind === 'unsupported' || msg.messageKind === 'form_response');

    return (
        <div
            className={`flex ${outgoing ? 'justify-end' : 'justify-start'} ${reaction ? 'mb-3' : ''}`}
        >
            <div
                className={`relative max-w-[65%] rounded-lg px-3 py-2 text-sm shadow-sm ${ // design-lint-ignore
                    failed
                        ? 'bg-red-50 border border-red-200 rounded-tr-none'
                        : msg.direction === 'OUTGOING'
                          ? 'bg-[#dcf8c6] rounded-tr-none' // design-lint-ignore: WhatsApp outgoing bubble
                          : 'bg-white rounded-tl-none'
                }`}
            >
                {/* Sender label */}
                {msg.direction === 'INCOMING' && msg.senderName && (
                    <p className="text-xs font-medium text-green-700 mb-0.5">{msg.senderName}</p>
                )}
                {/* Replies typed here are logged with source INBOX; only chatbot sends are the bot.
                    Workflow and other sends carry their own origin line below. */}
                {msg.direction === 'OUTGOING' && msg.source === 'INBOX' && (
                    <p className="text-xs font-medium text-blue-600 mb-0.5 flex items-center gap-0.5">
                        <User size={10} /> {t('team')}
                    </p>
                )}
                {msg.direction === 'OUTGOING' && msg.source === 'WHATSAPP_PHONE_APP' && (
                    <p className="text-xs font-medium text-blue-600 mb-0.5 flex items-center gap-0.5">
                        <User size={10} /> {t('sentFromPhone')}
                    </p>
                )}
                {msg.direction === 'OUTGOING' &&
                    msg.source !== 'INBOX' &&
                    msg.origin?.type === 'CHATBOT_FLOW' && (
                        <p className="text-xs font-medium text-blue-600 mb-0.5 flex items-center gap-0.5">
                            <Robot size={10} /> {t('bot')}
                        </p>
                    )}

                {/* Template header media (image / video / document) actually sent */}
                {msg.headerMediaUrl && (
                    <MessageHeaderMedia type={msg.headerType} url={msg.headerMediaUrl} />
                )}

                {/* A free-form attachment sent from this Inbox (not a template header) */}
                {msg.mediaUrl && (
                    <MessageHeaderMedia
                        type={msg.mediaType}
                        url={msg.mediaUrl}
                        filename={msg.mediaFilename}
                    />
                )}

                {/* What the learner sent: their photo/sticker/voice note, a location or a contact card */}
                {msg.mediaFetchable && <InboundMedia msg={msg} />}
                {msg.messageKind === 'location' && <LocationCard msg={msg} />}
                {msg.messageKind === 'contacts' && <ContactsCard names={msg.contactNames} />}

                {/* Message body — the actual template text the recipient received */}
                {unrenderable ? (
                    <p className="italic text-gray-500">
                        {t(`inbound.kind.${labelKey(msg.messageKind)}`)}
                    </p>
                ) : (
                    msg.body && (
                        <p className="whitespace-pre-wrap break-words text-gray-800">{msg.body}</p>
                    )
                )}

                {/* Who sent it: the workflow or chatbot flow behind this message */}
                {originKey && msg.origin && (
                    <p className="mt-1 flex items-center gap-1 text-caption text-gray-500">
                        <MessageOriginIcon type={msg.origin.type} size={11} />
                        <span>{t(originKey, { name: msg.origin.name })}</span>
                    </p>
                )}

                {/* Template context: which template it came from */}
                {msg.templateName && (
                    <p className="text-caption text-gray-500 mt-1 flex flex-wrap items-center gap-1">
                        <span className="italic">{t('viaTemplate', { name: msg.templateName })}</span>
                        <TemplateCategoryBadge category={msg.templateCategory} />
                        {msg.provider && (
                            <span className="px-1 py-px rounded bg-black/5 uppercase tracking-wide">
                                {msg.provider}
                            </span>
                        )}
                    </p>
                )}

                {/* Why this one never arrived — one block for every kind of send, so a failure is
                    explained the same whether it was a template, a reply or an attachment. */}
                {failed && (
                    <div className="mt-1 rounded-md bg-red-100/70 px-2 py-1 text-caption text-red-700">
                        <p className="flex flex-wrap items-center gap-1 font-medium">
                            <WarningCircle size={11} />
                            {t('notDelivered')}
                            {msg.attemptedType && msg.attemptedType !== 'text' && (
                                <span className="rounded bg-red-200/70 px-1 py-px uppercase tracking-wide">
                                    {msg.attemptedType}
                                </span>
                            )}
                        </p>
                        {failureTitle ? (
                            <p className="mt-0.5 text-red-600">
                                <span className="font-medium">{failureTitle}</span>
                                {failure?.detail ? ` — ${failure.detail}` : ''}
                            </p>
                        ) : (
                            <p className="mt-0.5 text-red-600">{t('noFailureReason')}</p>
                        )}
                        {failure?.accountLevel && (
                            <p className="mt-0.5 font-medium text-red-700">
                                {t('accountLevelFailure')}
                            </p>
                        )}
                        {failure?.code && (
                            <p className="mt-0.5 text-red-400">{t('errorCode', { code: failure.code })}</p>
                        )}
                    </div>
                )}

                {/* Timestamp + status */}
                <p
                    className={`text-[10px] mt-1 text-end ${ // design-lint-ignore
                        msg.direction === 'OUTGOING' ? 'text-gray-500' : 'text-gray-400'
                    }`}
                >
                    {formatMessageTime(msg.timestamp)}
                    {msg.direction === 'OUTGOING' && !failed && (
                        <DeliveryTicks state={deliveryState(msg.deliveryStatus, msg.status)} />
                    )}
                </p>

                {msg.buttons && msg.buttons.length > 0 && (
                    <WhatsAppTemplateButtons
                        buttons={msg.buttons}
                        className="-mx-3 -mb-2 mt-1.5 rounded-b-lg border-t border-black/10"
                    />
                )}

                {reaction && <ReactionPill emoji={reaction} alignRight={outgoing} />}
            </div>
        </div>
    );
}

/** Plain-language version of why the chatbot handed this conversation over. */
function escalationReasonText(reason: string | undefined, t: TFunction): string {
    switch (reason) {
        case 'MAX_TURNS':
            return t('escalation.reason.maxTurns');
        case 'AI_ERROR':
            return t('escalation.reason.aiError');
        case 'MANUAL':
            return t('escalation.reason.manual');
        case 'EXISTING_LEAD':
            return t('escalation.reason.existingLead');
        case 'CRM_SAVE_FAILED':
            return t('escalation.reason.crmSaveFailed');
        default:
            return t('escalation.reason.default');
    }
}

/** The escalation message, introduced for what it is: a question, a returning lead's message, or saved answers. */
function escalationQuoteText(reason: string | undefined, message: string, t: TFunction): string {
    switch (reason) {
        case 'EXISTING_LEAD':
            return t('escalation.messageQuote', { message });
        case 'CRM_SAVE_FAILED':
            return t('escalation.answersQuote', { message });
        default:
            return t('escalation.askedQuote', { message });
    }
}

/**
 * Renders an attachment on a message — a template's header media, or a free-form image/video/
 * audio/document sent from the Inbox. Accepts either casing: template headers are stored upper
 * case ("IMAGE"), free-form sends lower case ("image").
 */
function MessageHeaderMedia({
    type,
    url,
    filename,
}: {
    type?: string;
    url: string;
    filename?: string;
}) {
    const { t } = useTranslation('communicationChatPanel');
    const kind = (type || 'IMAGE').toUpperCase();

    if (kind === 'VIDEO') {
        return (
            <video
                src={url}
                controls
                className="mb-1.5 max-h-64 w-full rounded-md bg-black/5"
            />
        );
    }

    if (kind === 'AUDIO') {
        return <audio src={url} controls className="mb-1.5 w-full" />;
    }

    if (kind === 'DOCUMENT') {
        return (
            <a
                href={url}
                target="_blank"
                rel="noopener noreferrer"
                className="mb-1.5 flex items-center gap-1.5 rounded-md bg-black/5 px-2 py-1.5 text-caption text-blue-600 hover:underline"
            >
                <FileText size={14} />
                <span className="truncate">{filename || t('viewDocument')}</span>
            </a>
        );
    }

    // IMAGE (default) — clickable to open full size; hides itself if the URL is dead/expired.
    return (
        <a href={url} target="_blank" rel="noopener noreferrer">
            <img
                src={url}
                alt={t('attachmentAlt')}
                loading="lazy"
                onError={(e) => {
                    const anchor = e.currentTarget.closest('a');
                    if (anchor) anchor.style.display = 'none';
                }}
                className="mb-1.5 max-h-64 w-full rounded-md bg-black/5 object-contain"
            />
        </a>
    );
}
