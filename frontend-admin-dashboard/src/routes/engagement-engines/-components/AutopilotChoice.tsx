import { useTranslation } from 'react-i18next';
import { CheckCircle, Robot, ShieldCheck } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import type { ChannelKey, ChannelsConfig } from '../-types';

/** Channels whose messages can go out on their own. */
const SENDING_CHANNELS: ChannelKey[] = ['WHATSAPP', 'EMAIL', 'IN_APP', 'AI_CALL'];

/**
 * Autopilot: every enabled channel sends on its own from the first message. Replies follow the
 * admin's reply choice; a channel where none was made yet lets the AI answer.
 */
export function withAutopilot(channels: ChannelsConfig): ChannelsConfig {
    const out: ChannelsConfig = { ...channels };
    for (const c of SENDING_CHANNELS) {
        const cfg = out[c];
        if (!cfg?.enabled) continue;
        out[c] = {
            ...cfg,
            auto: true,
            ...((c === 'WHATSAPP' || c === 'EMAIL') && cfg.autoReply === undefined
                ? { autoReply: true }
                : {}),
        };
    }
    return out;
}

/** Supervised: nothing goes out without a person; the per-channel switches start off again. */
export function withoutAutopilot(channels: ChannelsConfig): ChannelsConfig {
    const out: ChannelsConfig = { ...channels };
    for (const c of SENDING_CHANNELS) {
        const cfg = out[c];
        if (cfg?.auto) out[c] = { ...cfg, auto: false };
    }
    return out;
}

/** A saved engine runs on Autopilot when it needs no approvals and every enabled channel sends on its own. */
export function isAutopilot(channels: ChannelsConfig, firstN: number | null | undefined): boolean {
    if (firstN !== 0) return false;
    const enabled = SENDING_CHANNELS.filter((c) => channels[c]?.enabled);
    return enabled.length > 0 && enabled.every((c) => channels[c]?.auto);
}

/**
 * C1: how much the engine does by itself, the first choice of the Channels step. Autopilot (the default
 * for a new engine) sends from the first message with no approvals; Supervised keeps today's
 * step-by-step graduation and the per-channel switches.
 */
export function AutopilotChoice({
    autopilot,
    onChange,
}: {
    autopilot: boolean;
    onChange: (autopilot: boolean) => void;
}) {
    const { t } = useTranslation('engagementEnginesReplies');
    const options = [
        { on: true, icon: Robot },
        { on: false, icon: ShieldCheck },
    ];
    return (
        <div className="flex flex-col gap-3 rounded-xl border border-neutral-200 p-4">
            <span className="font-semibold text-neutral-800">
                <span className="text-subtitle">{t('autopilot.title')}</span>
            </span>
            <div
                role="radiogroup"
                aria-label={t('autopilot.title')}
                className="grid gap-2 sm:grid-cols-2"
            >
                {options.map(({ on, icon: Icon }) => {
                    const key = on ? 'on' : 'off';
                    const selected = autopilot === on;
                    return (
                        <button
                            key={key}
                            type="button"
                            role="radio"
                            aria-checked={selected}
                            onClick={() => onChange(on)}
                            className={cn(
                                'flex flex-col gap-1 rounded-lg border p-3 text-left transition-colors',
                                selected
                                    ? 'border-primary-400 bg-primary-50 ring-1 ring-primary-300'
                                    : 'border-neutral-200 bg-white hover:border-neutral-300'
                            )}
                        >
                            <span className="flex items-center gap-1.5 font-semibold text-neutral-800">
                                <Icon
                                    size={18}
                                    weight={selected ? 'fill' : 'regular'}
                                    aria-hidden
                                />
                                <span className="text-body">{t(`autopilot.${key}.title`)}</span>
                                {on && (
                                    <span className="ms-auto rounded bg-success-50 px-1.5 text-success-700">
                                        <span className="text-caption">
                                            {t('choice.recommended')}
                                        </span>
                                    </span>
                                )}
                            </span>
                            <span className="text-neutral-500">
                                <span className="text-caption">{t(`autopilot.${key}.hint`)}</span>
                            </span>
                        </button>
                    );
                })}
            </div>
            {autopilot && (
                <div className="flex flex-col gap-1.5 rounded-lg bg-neutral-50 p-3">
                    {['person', 'sensitive', 'replyHold', 'stepDown', 'limits'].map((k) => (
                        <span key={k} className="flex items-start gap-2 text-neutral-700">
                            <CheckCircle
                                size={14}
                                weight="fill"
                                className="mt-0.5 shrink-0 text-success-600"
                            />
                            <span className="text-caption">{t(`autopilot.safety.${k}`)}</span>
                        </span>
                    ))}
                </div>
            )}
        </div>
    );
}
