import { useTranslation } from 'react-i18next';
import { CheckCircle } from '@phosphor-icons/react';
import type { ChannelKey, ChannelsConfig } from '../-types';
import { SectionCard } from '@/components/design-system/section-card';
import { ChoiceCard } from '@/components/design-system/choice-card';

/** Channels whose messages can go out on their own. */
const SENDING_CHANNELS: ChannelKey[] = ['WHATSAPP', 'EMAIL', 'IN_APP', 'AI_CALL'];

/**
 * Autopilot: every enabled channel sends on its own from the first message. Replies are not
 * answered by the AI unless the admin turns that on per channel: a person, usually the
 * counsellor the interested lead is handed to, answers them.
 */
export function withAutopilot(channels: ChannelsConfig): ChannelsConfig {
    const out: ChannelsConfig = { ...channels };
    for (const c of SENDING_CHANNELS) {
        const cfg = out[c];
        if (!cfg?.enabled) continue;
        out[c] = { ...cfg, auto: true };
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
    return (
        <SectionCard title={t('autopilot.title')} bodyClassName="flex flex-col gap-3">
            <div
                role="radiogroup"
                aria-label={t('autopilot.title')}
                className="grid gap-3 sm:grid-cols-2"
            >
                {[true, false].map((on) => {
                    const key = on ? 'on' : 'off';
                    return (
                        <ChoiceCard
                            key={key}
                            role="radio"
                            title={t(`autopilot.${key}.title`)}
                            description={t(`autopilot.${key}.hint`)}
                            meta={
                                on && (
                                    <span className="text-caption font-normal text-neutral-600">
                                        {t('choice.recommended')}
                                    </span>
                                )
                            }
                            selected={autopilot === on}
                            onSelect={() => onChange(on)}
                        />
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
        </SectionCard>
    );
}
