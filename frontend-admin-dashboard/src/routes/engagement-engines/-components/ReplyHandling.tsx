import { useTranslation } from 'react-i18next';
import {
    ChatCircleDots,
    CheckCircle,
    PencilSimple,
    UserCircle,
    WarningCircle,
    XCircle,
} from '@phosphor-icons/react';
import { AiMark } from '@/components/design-system/ai-mark';
import { cn } from '@/lib/utils';
import { MyButton } from '@/components/design-system/button';
import type { ChannelConfig, ChannelKey, ChannelsConfig } from '../-types';
import type { EngineAsset } from '../-types/assets';
import { Chip } from './engine-ui';

/**
 * How an engine handles a person's reply, per channel:
 *   AI      the AI answers by itself (channels.X.autoReply)
 *   DRAFT   the AI writes the answer, a person sends it (EMAIL: draftReplies; WHATSAPP: the default)
 *   PERSON  a person answers with no draft (EMAIL only: on WhatsApp the engine always drafts)
 */
export type ReplyMode = 'AI' | 'DRAFT' | 'PERSON';

export const REPLY_CHANNELS: ChannelKey[] = ['WHATSAPP', 'EMAIL'];

export function replyMode(channel: ChannelKey, cfg: ChannelConfig | undefined): ReplyMode {
    if (cfg?.autoReply) return 'AI';
    if (channel === 'WHATSAPP') return 'DRAFT';
    return cfg?.draftReplies ? 'DRAFT' : 'PERSON';
}

/** The channel settings that give this mode (the others are cleared so they never contradict). */
export function replyModePatch(channel: ChannelKey, mode: ReplyMode): Partial<ChannelConfig> {
    if (channel === 'WHATSAPP') return { autoReply: mode === 'AI' };
    return { autoReply: mode === 'AI', draftReplies: mode === 'DRAFT' };
}

function modesOf(channel: ChannelKey): ReplyMode[] {
    return channel === 'WHATSAPP' ? ['AI', 'DRAFT'] : ['AI', 'DRAFT', 'PERSON'];
}

const MODE_ICON = { AI: AiMark, DRAFT: PencilSimple, PERSON: UserCircle } as const;

/** What the AI does and never does with a reply: the same promise on the wizard and the engine page. */
function AiPromise({ handsOver }: { handsOver: boolean }) {
    const { t } = useTranslation('engagementEnginesReplies');
    const does = ['answers', 'documents', 'language', handsOver ? 'handsOver' : null].filter(
        (k): k is string => !!k
    );
    return (
        <div className="flex flex-col gap-1.5 rounded-lg bg-neutral-50 p-3">
            {does.map((k) => (
                <span key={k} className="flex items-start gap-2 text-neutral-700">
                    <CheckCircle
                        size={14}
                        weight="fill"
                        className="mt-0.5 shrink-0 text-success-600"
                    />
                    <span className="text-caption">{t(`promise.${k}`)}</span>
                </span>
            ))}
            <span className="flex items-start gap-2 text-neutral-700">
                <XCircle size={14} weight="fill" className="mt-0.5 shrink-0 text-danger-500" />
                <span className="text-caption">{t('promise.never')}</span>
            </span>
        </div>
    );
}

/**
 * Create wizard, inside an enabled WhatsApp or Email channel card: one choice of who answers replies,
 * with what each choice means. Replaces the bare WhatsApp "Auto-reply" switch, and gives email the
 * same choice (before, email auto-answers could only be set in the database).
 */
export function ReplyModeChoice({
    channel,
    value,
    handsOver,
    onChange,
}: {
    channel: ChannelKey;
    value: ChannelConfig;
    /** The engine hands interested leads to a counsellor list. */
    handsOver: boolean;
    onChange: (patch: Partial<ChannelConfig>) => void;
}) {
    const { t } = useTranslation('engagementEnginesReplies');
    const current = replyMode(channel, value);
    return (
        <div className="flex flex-col gap-2 border-t border-neutral-200 pt-3">
            <span className="font-medium text-neutral-700">
                <span className="text-body">{t('choice.title')}</span>
            </span>
            <div
                role="radiogroup"
                aria-label={t('choice.aria', { channel: t(`channel.${channel}`) })}
                className="grid gap-2 sm:grid-cols-3"
            >
                {modesOf(channel).map((m) => {
                    const Icon = MODE_ICON[m];
                    const on = current === m;
                    return (
                        <button
                            key={m}
                            type="button"
                            role="radio"
                            aria-checked={on}
                            onClick={() => onChange(replyModePatch(channel, m))}
                            className={cn(
                                'flex flex-col gap-1 rounded-lg border p-2.5 text-left transition-colors',
                                on
                                    ? 'border-primary-500 bg-white ring-1 ring-inset ring-primary-500'
                                    : 'border-neutral-200 bg-white hover:border-neutral-300'
                            )}
                        >
                            <span className="flex items-center gap-1.5 font-semibold text-neutral-800">
                                <Icon size={16} weight={on ? 'fill' : 'regular'} aria-hidden />
                                <span className="text-body">{t(`mode.${m}.title`)}</span>
                                {m === 'AI' && (
                                    <span className="ms-auto rounded bg-success-50 px-1.5 text-success-700">
                                        <span className="text-caption">
                                            {t('choice.recommended')}
                                        </span>
                                    </span>
                                )}
                            </span>
                            <span className="text-neutral-500">
                                <span className="text-caption">{t(`mode.${m}.hint`)}</span>
                            </span>
                        </button>
                    );
                })}
            </div>
            {current === 'AI' && <AiPromise handsOver={handsOver} />}
        </div>
    );
}

/** A brief or a document gives the AI prices: a currency or fee word next to a number. */
export function hasPrices(brief: string | undefined, assets: EngineAsset[]): boolean {
    const text = brief ?? '';
    const priced =
        /(?:₹|rs\.?|inr|\$|usd|aud|rupees?)\s*\d|\d[\d,]*\s*(?:\/-|rupees?|rs\b|lakhs?|k\b)|(?:fees?|price|cost|plan)[^.\n]{0,40}\d{3,}/i;
    if (priced.test(text)) return true;
    return assets.some((a) =>
        /price|fee|pricing|plans?|tuition/i.test(`${a.title} ${a.description ?? ''}`)
    );
}

type Check = { key: string; ok: boolean };

/**
 * Engine page: how replies are handled on each channel, what the AI does with them, and what is
 * still missing for its answers to be good (prices to quote, documents to send, a counsellor list
 * for interested leads). Each gap says how to fix it.
 */
export function ReplyHandlingCard({
    channels,
    brief,
    assets,
    onEdit,
}: {
    channels: ChannelsConfig & { interestedListId?: string };
    brief?: string;
    assets: EngineAsset[];
    onEdit?: () => void;
}) {
    const { t } = useTranslation('engagementEnginesReplies');
    const active = REPLY_CHANNELS.filter((c) => channels[c]?.enabled);
    if (!active.length) return null;
    const anyAi = active.some((c) => replyMode(c, channels[c]) === 'AI');
    const handsOver = !!channels.interestedListId;
    const checks: Check[] = [
        { key: 'prices', ok: hasPrices(brief, assets) },
        { key: 'documents', ok: assets.length > 0 },
        { key: 'counsellor', ok: handsOver },
    ];
    const gaps = checks.filter((c) => !c.ok).length;
    return (
        <section className="flex flex-col gap-4 rounded-xl border border-neutral-200 bg-white p-5">
            <div className="flex flex-wrap items-center gap-2">
                <ChatCircleDots size={20} className="text-primary-500" aria-hidden />
                <span className="flex-1 font-semibold text-neutral-900">
                    <span className="text-subtitle">{t('card.title')}</span>
                </span>
                {anyAi && (
                    <Chip
                        icon={gaps ? WarningCircle : CheckCircle}
                        label={gaps ? t('card.gaps', { count: gaps }) : t('card.ready')}
                        className={
                            gaps
                                ? 'bg-warning-50 text-warning-700'
                                : 'bg-success-50 text-success-600'
                        }
                    />
                )}
                {onEdit && (
                    <MyButton buttonType="secondary" scale="small" onClick={onEdit}>
                        {t('card.change')}
                    </MyButton>
                )}
            </div>
            <div className="grid gap-2 sm:grid-cols-2">
                {active.map((c) => {
                    const m = replyMode(c, channels[c]);
                    const Icon = MODE_ICON[m];
                    return (
                        <div
                            key={c}
                            className="flex items-start gap-2 rounded-lg bg-neutral-50 p-3"
                        >
                            <Icon
                                size={18}
                                className="mt-0.5 shrink-0 text-neutral-600"
                                aria-hidden
                            />
                            <span className="flex flex-col">
                                <span className="font-medium text-neutral-800">
                                    <span className="text-body">
                                        {t(`channel.${c}`)}: {t(`mode.${m}.title`)}
                                    </span>
                                </span>
                                <span className="text-neutral-500">
                                    <span className="text-caption">{t(`mode.${m}.hint`)}</span>
                                </span>
                            </span>
                        </div>
                    );
                })}
            </div>
            {anyAi && <AiPromise handsOver={handsOver} />}
            <div className="flex flex-col gap-1.5">
                <span className="font-medium text-neutral-700">
                    <span className="text-body">{t('card.checksTitle')}</span>
                </span>
                {checks.map((c) => (
                    <span key={c.key} className="flex items-start gap-2">
                        {c.ok ? (
                            <CheckCircle
                                size={14}
                                weight="fill"
                                className="mt-0.5 shrink-0 text-success-600"
                            />
                        ) : (
                            <WarningCircle
                                size={14}
                                weight="fill"
                                className="mt-0.5 shrink-0 text-warning-600"
                            />
                        )}
                        <span className={c.ok ? 'text-neutral-600' : 'text-neutral-800'}>
                            <span className="text-caption">
                                {t(`check.${c.key}.${c.ok ? 'ok' : 'missing'}`)}
                            </span>
                        </span>
                    </span>
                ))}
            </div>
        </section>
    );
}

/** The AI's reading of a reply (variablesJson._label), for the inbox. Null when there is none. */
export function replyLabelOf(variablesJson?: string): string | null {
    if (!variablesJson || !variablesJson.includes('_label')) return null;
    try {
        const v = JSON.parse(variablesJson) as Record<string, unknown>;
        return typeof v._label === 'string' ? v._label : null;
    } catch {
        return null;
    }
}

const LABEL_TONE: Record<string, string> = {
    interested: 'bg-success-50 text-success-700',
    wants_pricing: 'bg-success-50 text-success-700',
    wants_details: 'bg-success-50 text-success-700',
    wants_call: 'bg-success-50 text-success-700',
    wants_demo: 'bg-success-50 text-success-700',
    shared_contact: 'bg-success-50 text-success-700',
    complaint: 'bg-danger-50 text-danger-700',
    refund_or_legal: 'bg-danger-50 text-danger-700',
    not_interested: 'bg-neutral-100 text-neutral-700',
    opt_out: 'bg-neutral-100 text-neutral-700',
};

/** Inbox chip: what the person's reply was about, as the AI read it ("Wants pricing", "Complaint"). */
export function ReplyLabelChip({ variablesJson }: { variablesJson?: string }) {
    const { t } = useTranslation('engagementEnginesReplies');
    const label = replyLabelOf(variablesJson);
    if (!label) return null;
    return (
        <Chip
            label={t(`label.${label}`, { defaultValue: label.replace(/_/g, ' ') })}
            className={LABEL_TONE[label]}
        />
    );
}
