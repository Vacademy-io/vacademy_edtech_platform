import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { useInboxStore } from '../-stores/inbox-store';
import { InboxConversation, InboxFilter } from '../-services/inbox-api';
import { DeliveryTicks, deliveryState } from './delivery-ticks';
import { formatConversationTime } from '../-utils/day-labels';
import { mainEntry, markedTier } from '../-utils/inbox-leads';
import type { InboxLead, InboxLeads } from '../-services/inbox-leads-api';
import { tierChipStyle, useLeadTiers } from '@/hooks/use-lead-tiers';
import { cn } from '@/lib/utils';
import { EmptyState, ErrorState } from '@/components/design-system/empty-state';
import { StatusPill } from '@/components/design-system/status-chips';
import { SearchField } from '@/components/design-system/search-field';

interface Props {
    onLoadMore: () => void;
    /** Re-run the conversation load after it failed. */
    onRetry: () => void;
    /** The leads behind these chats, by phone. */
    leads: InboxLeads;
    /** Narrowing by lead, shown under the tabs. Absent when this server or person has none. */
    leadFilters?: ReactNode;
    /** One of those filters is on. */
    isLeadFiltered: boolean;
}

function buildFilters(t: TFunction): Array<{ key: InboxFilter; label: string; title: string }> {
    return [
        { key: 'ALL', label: t('filters.all.label'), title: t('filters.all.title') },
        {
            key: 'UNANSWERED',
            label: t('filters.unanswered.label'),
            title: t('filters.unanswered.title'),
        },
        {
            key: 'HANDED_OVER',
            label: t('filters.handedOver.label'),
            title: t('filters.handedOver.title'),
        },
        {
            key: 'FAILED',
            label: t('filters.failed.label'),
            title: t('filters.failed.title'),
        },
    ];
}

/**
 * The row's last line. A learner's sticker, photo, voice note or reaction carries no text, so it is
 * named ("Photo: caption", "Reacted 👍") instead of showing "[sticker]" or nothing.
 */
function lastMessagePreview(c: InboxConversation, t: TFunction): string {
    const kind = c.lastMessageKind;
    if (!kind) return c.lastMessage || '';
    if (kind === 'reaction') {
        return c.lastMessage
            ? t('lastKind.reaction', { emoji: c.lastMessage })
            : t('lastKind.reactionRemoved');
    }
    const known = [
        'image',
        'video',
        'audio',
        'voice',
        'sticker',
        'document',
        'location',
        'contacts',
    ];
    const label = t(`lastKind.${known.includes(kind) ? kind : 'other'}`);
    return c.lastMessage ? `${label}: ${c.lastMessage}` : label;
}

export function ConversationList({
    onLoadMore,
    onRetry,
    leads,
    leadFilters,
    isLeadFiltered,
}: Props) {
    const { t } = useTranslation('communicationConversationList');
    const conversations = useInboxStore((s) => s.conversations);
    const selectedPhone = useInboxStore((s) => s.selectedPhone);
    const selectPhone = useInboxStore((s) => s.selectPhone);
    const searchQuery = useInboxStore((s) => s.searchQuery);
    const setSearchQuery = useInboxStore((s) => s.setSearchQuery);
    const filter = useInboxStore((s) => s.filter);
    const setFilter = useInboxStore((s) => s.setFilter);
    const isLoading = useInboxStore((s) => s.isLoadingConversations);
    const hasMore = useInboxStore((s) => s.hasMoreConversations);
    const error = useInboxStore((s) => s.conversationsError);

    const filters = buildFilters(t);

    const handleScroll = (e: React.UIEvent<HTMLDivElement>) => {
        const { scrollTop, scrollHeight, clientHeight } = e.currentTarget;
        if (scrollHeight - scrollTop - clientHeight < 100 && hasMore && !isLoading) {
            onLoadMore();
        }
    };

    return (
        <div
            className={cn(
                'w-full shrink-0 flex-col border-e border-neutral-200 bg-card md:w-80',
                selectedPhone ? 'hidden md:flex' : 'flex'
            )}
        >
            {/* Search */}
            <div className="border-b border-neutral-200 p-3">
                <SearchField
                    fill
                    value={searchQuery}
                    onChange={(e) => setSearchQuery(e.target.value)}
                    placeholder={t('searchPlaceholder')}
                />

                {/* Filters — hidden while searching, since search spans every conversation */}
                {!searchQuery && (
                    <div className="mt-2 flex flex-wrap gap-1">
                        {filters.map((f) => (
                            <button
                                key={f.key}
                                type="button"
                                aria-pressed={filter === f.key}
                                onClick={() => setFilter(f.key)}
                                title={f.title}
                                className={cn(
                                    'whitespace-nowrap rounded-full border px-2.5 py-0.5 text-caption font-medium transition-colors',
                                    filter === f.key
                                        ? 'border-primary-300 bg-primary-50 text-primary-700'
                                        : 'border-neutral-200 text-neutral-700 hover:border-neutral-300 hover:bg-neutral-50'
                                )}
                            >
                                {f.label}
                            </button>
                        ))}
                    </div>
                )}
                {!searchQuery && leadFilters}
            </div>

            {/* A load that failed is said out loud. With conversations already on screen it is a
                thin strip above them — a background poll failing must not blank the list — and with
                nothing on screen it replaces the "no conversations yet" line, which would otherwise
                claim this institute has never sent a WhatsApp message. */}
            {error && (
                <ErrorState
                    className="m-3"
                    title={error.title}
                    message={error.detail}
                    onRetry={onRetry}
                    retrying={isLoading}
                />
            )}

            {/* Conversation list */}
            <div className="flex-1 overflow-y-auto" onScroll={handleScroll}>
                {conversations.length === 0 && !isLoading && !error ? (
                    <EmptyState
                        compact
                        title={
                            isLeadFiltered && !searchQuery
                                ? t('empty.leadFilters')
                                : emptyText(filter, t)
                        }
                    />
                ) : (
                    conversations.map((c) => (
                        <button
                            key={c.phone}
                            onClick={() => selectPhone(c.phone)}
                            type="button"
                            aria-current={selectedPhone === c.phone ? 'true' : undefined}
                            className={cn(
                                'w-full border-b border-neutral-100 px-4 py-3 text-start transition-colors',
                                selectedPhone === c.phone ? 'bg-primary-50' : 'hover:bg-neutral-50'
                            )}
                        >
                            <div className="flex items-start justify-between gap-2">
                                <div className="min-w-0 flex-1">
                                    <p
                                        className={cn(
                                            'truncate text-body text-neutral-900',
                                            (c.unreadCount ?? 0) > 0
                                                ? 'font-semibold'
                                                : 'font-medium'
                                        )}
                                    >
                                        {personName(c, leads[c.phone]) || c.phone}
                                    </p>
                                    {personName(c, leads[c.phone]) && (
                                        <p className="truncate text-caption text-neutral-600">
                                            {c.phone}
                                        </p>
                                    )}
                                </div>
                                <div className="flex shrink-0 flex-col items-end gap-1">
                                    <span className="text-caption text-neutral-600">
                                        {formatConversationTime(c.lastMessageTime)}
                                    </span>
                                    {(c.unreadCount ?? 0) > 0 && (
                                        <span className="flex h-5 min-w-5 items-center justify-center rounded-full bg-primary px-1.5 text-2xs font-semibold tabular-nums text-primary-foreground">
                                            {c.unreadCount}
                                        </span>
                                    )}
                                </div>
                            </div>

                            {/* State badges: the bot handed over, or a message never landed.
                                A plain unanswered chat gets no chip — its unread count says
                                the same thing, and on the Unanswered tab that would be every row. */}
                            {(!!c.escalationId ||
                                (c.failedCount ?? 0) > 0 ||
                                leads[c.phone]?.entries) && (
                                <div className="mt-1 flex flex-wrap items-center gap-1">
                                    <LeadTags lead={leads[c.phone]} />
                                    {!!c.escalationId && (
                                        <span title={escalationTitle(c, t)}>
                                            <StatusPill tone="warning">
                                                {t('botHandedOver')}
                                            </StatusPill>
                                        </span>
                                    )}
                                    {(c.failedCount ?? 0) > 0 && (
                                        <span
                                            title={t('notDeliveredCount', {
                                                count: c.failedCount ?? 0,
                                            })}
                                        >
                                            <StatusPill tone="danger">
                                                {c.failedCount === 1
                                                    ? t('notDelivered')
                                                    : t('notDeliveredCountShort', {
                                                          count: c.failedCount ?? 0,
                                                      })}
                                            </StatusPill>
                                        </span>
                                    )}
                                </div>
                            )}

                            <p className="mt-1 truncate text-caption text-neutral-600">
                                {/* The real state of the last outgoing message. This used to be a
                                    hard-coded single tick, so a read message and a refused one
                                    looked identical here. */}
                                {c.lastMessageType === 'OUTGOING' && (
                                    <DeliveryTicks
                                        state={deliveryState(c.lastMessageStatus)}
                                        size={12}
                                        className="me-1"
                                    />
                                )}
                                {lastMessagePreview(c, t)}
                            </p>
                        </button>
                    ))
                )}
                {isLoading && (
                    <p className="p-3 text-center text-caption text-neutral-600">{t('loading')}</p>
                )}
            </div>
        </div>
    );
}

/** The lead's own name first: WhatsApp gives one for only a few of the chats. */
const personName = (c: InboxConversation, lead: InboxLead | undefined) =>
    mainEntry(lead)?.lead_name || c.senderName;

/** The tier somebody marked, and the list the lead is in. */
function LeadTags({ lead }: { lead: InboxLead | undefined }) {
    const { labelFor, colorFor } = useLeadTiers();
    const tier = markedTier(lead);
    const list = mainEntry(lead)?.list_name;
    return (
        <>
            {tier && (
                <span
                    // Tier colour is admin-picked hex: no design token for it.
                    style={tierChipStyle(colorFor(tier))}
                    className="rounded-full px-2 py-0.5 text-caption font-medium"
                >
                    {labelFor(tier)}
                </span>
            )}
            {list && (
                <span className="max-w-48 truncate text-caption text-neutral-600">{list}</span>
            )}
        </>
    );
}

function emptyText(filter: InboxFilter, t: TFunction): string {
    if (filter === 'UNANSWERED') return t('empty.unanswered');
    if (filter === 'HANDED_OVER') return t('empty.handedOver');
    if (filter === 'FAILED') return t('empty.failed');
    return t('empty.all');
}

/** Tooltip explaining why the bot stepped aside on this conversation. */
function escalationTitle(c: InboxConversation, t: TFunction): string {
    const why =
        c.escalationReason === 'MAX_TURNS'
            ? t('escalation.maxTurns')
            : c.escalationReason === 'AI_ERROR'
              ? t('escalation.aiError')
              : c.escalationReason === 'MANUAL'
                ? t('escalation.manual')
                : c.escalationReason === 'EXISTING_LEAD'
                  ? t('escalation.existingLead')
                  : c.escalationReason === 'CRM_SAVE_FAILED'
                    ? t('escalation.crmSaveFailed')
                    : t('escalation.noInfo');
    if (!c.escalationMessage) return why;
    if (c.escalationReason === 'EXISTING_LEAD') {
        return t('escalation.withLeadMessage', { why, message: c.escalationMessage });
    }
    if (c.escalationReason === 'CRM_SAVE_FAILED') {
        return t('escalation.withAnswers', { why, message: c.escalationMessage });
    }
    return t('escalation.withMessage', { why, message: c.escalationMessage });
}
