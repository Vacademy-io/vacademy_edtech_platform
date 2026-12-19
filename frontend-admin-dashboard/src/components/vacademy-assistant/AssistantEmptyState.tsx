import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ArrowUpRight, Sparkle, type Icon } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import { RecentChatsCompact } from './AssistantHistoryList';
import type { AssistantChatSummary } from './types';

/** Capability tags shown before "+N more". */
const VISIBLE_CAPABILITIES = 4;
/** Starter questions shown. */
const VISIBLE_STARTERS = 3;

const FOCUS_RING =
    'focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-300 focus-visible:ring-offset-1';

export interface CapabilityItem {
    key: string;
    blurb: string;
    Icon: Icon;
}

/**
 * The panel before the first question, kept light so the message box leads: a short greeting, a few
 * questions to try (one tap asks), what this user can ask about as small tags (only the groups their
 * role has) and their latest chats.
 */
export function AssistantEmptyState({
    firstName,
    capabilities,
    starters,
    recentChats,
    busy,
    onAsk,
    onOpenChat,
    onViewAllChats,
    welcome = false,
}: {
    firstName: string;
    capabilities: CapabilityItem[];
    starters: string[];
    recentChats: AssistantChatSummary[];
    busy: boolean;
    onAsk: (text: string) => void;
    onOpenChat: (id: string) => void;
    onViewAllChats: () => void;
    /** First visit of a new admin: setup questions come first. */
    welcome?: boolean;
}) {
    const { t } = useTranslation('dashboardIndex');
    const capsId = useId();
    const startersId = useId();
    const [showAll, setShowAll] = useState(false);
    const shown = showAll ? capabilities : capabilities.slice(0, VISIBLE_CAPABILITIES);

    const startersSection = starters.length > 0 && (
        <section aria-labelledby={startersId} className="flex flex-col gap-1">
            <h3
                id={startersId}
                className="px-2 text-2xs font-semibold uppercase tracking-wide text-neutral-500"
            >
                {welcome
                    ? t('assistant.pageAsk.welcome.startHere')
                    : t('assistant.panel.tryAsking')}
            </h3>
            <ul className="flex flex-col">
                {starters.slice(0, VISIBLE_STARTERS).map((s) => (
                    <li key={s}>
                        <button
                            type="button"
                            disabled={busy}
                            onClick={() => onAsk(s)}
                            className={cn(
                                'group flex min-h-10 w-full items-center gap-2 rounded-md px-2 py-2 text-start text-caption text-neutral-700 transition-colors hover:bg-neutral-50 hover:text-neutral-900 disabled:cursor-not-allowed disabled:opacity-50 motion-reduce:transition-none',
                                FOCUS_RING
                            )}
                        >
                            <ArrowUpRight
                                size={14}
                                className="shrink-0 text-neutral-400 transition-colors group-hover:text-primary-500 motion-reduce:transition-none"
                                aria-hidden="true"
                            />
                            <span className="min-w-0 flex-1">{s}</span>
                        </button>
                    </li>
                ))}
            </ul>
        </section>
    );

    return (
        <div className="flex flex-col gap-6 py-3">
            <div className="flex items-center gap-3">
                <span
                    className="flex size-9 shrink-0 items-center justify-center rounded-full bg-primary-50 text-primary-500"
                    aria-hidden="true"
                >
                    <Sparkle size={18} weight="fill" />
                </span>
                <div className="min-w-0">
                    <h2 className="text-subtitle font-semibold leading-tight text-neutral-800">
                        {firstName
                            ? t('assistant.panel.greeting', { name: firstName })
                            : t('assistant.panel.greetingNoName')}
                    </h2>
                    <p className="mt-0.5 text-caption text-neutral-500">
                        {welcome
                            ? t('assistant.pageAsk.welcome.hint')
                            : capabilities.length
                              ? t('assistant.panel.greetingHint')
                              : t('assistant.helpDescription')}
                    </p>
                </div>
            </div>

            {welcome && startersSection}
            {!welcome && startersSection}

            {capabilities.length > 0 && (
                <section aria-labelledby={capsId} className="flex flex-col gap-2">
                    <h3
                        id={capsId}
                        className="px-2 text-2xs font-semibold uppercase tracking-wide text-neutral-500"
                    >
                        {t('assistant.panel.canHelpWith')}
                    </h3>
                    <ul className="flex flex-wrap gap-1.5 px-2">
                        {shown.map(({ key, blurb, Icon }) => (
                            <li
                                key={key}
                                className="flex max-w-full items-center gap-1.5 rounded-full bg-neutral-100 px-2.5 py-1"
                                title={blurb}
                            >
                                <Icon size={13} className="shrink-0 text-neutral-500" aria-hidden="true" />
                                <span className="truncate text-2xs text-neutral-700">{blurb}</span>
                            </li>
                        ))}
                        {capabilities.length > VISIBLE_CAPABILITIES && (
                            <li>
                                <button
                                    type="button"
                                    onClick={() => setShowAll((v) => !v)}
                                    aria-expanded={showAll}
                                    className={cn(
                                        'rounded-full px-2.5 py-1 text-2xs font-medium text-primary-600 hover:bg-primary-50',
                                        FOCUS_RING
                                    )}
                                >
                                    {showAll
                                        ? t('assistant.panel.showFewerCapabilities')
                                        : t('assistant.panel.moreCapabilities', {
                                              count: capabilities.length - VISIBLE_CAPABILITIES,
                                          })}
                                </button>
                            </li>
                        )}
                    </ul>
                </section>
            )}

            <RecentChatsCompact
                chats={recentChats}
                onOpen={onOpenChat}
                onViewAll={onViewAllChats}
            />
        </div>
    );
}
