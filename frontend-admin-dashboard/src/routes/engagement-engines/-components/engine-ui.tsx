import type { Icon } from '@phosphor-icons/react';
import { Bell, EnvelopeSimple, PhoneCall, WhatsappLogo } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import type { ChannelKey } from '../-types';

/* Small presentational pieces shared by the engagement engine pages. */

export const CHANNEL_ICON: Record<ChannelKey, Icon> = {
    WHATSAPP: WhatsappLogo,
    EMAIL: EnvelopeSimple,
    IN_APP: Bell,
    AI_CALL: PhoneCall,
};

/** The mark of a kind of thing (a channel, a file, an action). Always the same quiet grey. */
export function KindIcon({ icon: I, className }: { icon: Icon; className?: string }) {
    return <I size={18} aria-hidden className={cn('shrink-0 text-neutral-500', className)} />;
}

/** A small tag for a name. A state is a `ToneBadge` instead. */
export function Chip({
    icon: I,
    label,
    className,
}: {
    icon?: Icon;
    label: string;
    className?: string;
}) {
    return (
        <span
            className={cn(
                'inline-flex w-fit items-center gap-1 rounded-md bg-neutral-100 px-2 py-0.5 font-medium text-neutral-700',
                className
            )}
        >
            {I && <I size={12} aria-hidden />}
            <span className="text-caption">{label}</span>
        </span>
    );
}

/** A channel by its name, with its mark so a row of them can be scanned. */
export function ChannelChip({ channel, label }: { channel: ChannelKey; label: string }) {
    const I = CHANNEL_ICON[channel];
    return (
        <span className="inline-flex w-fit items-center gap-1 whitespace-nowrap text-neutral-700">
            <I size={14} aria-hidden className="text-neutral-500" />
            <span className="text-caption">{label}</span>
        </span>
    );
}

/** One label / value row of a key-value list. */
export function KeyValue({ label, children }: { label: string; children: React.ReactNode }) {
    return (
        <div className="flex flex-col gap-1 border-b border-neutral-100 py-2.5 last:border-b-0 sm:flex-row sm:items-start sm:gap-4">
            <span className="shrink-0 text-neutral-600 sm:w-40">
                <span className="text-caption">{label}</span>
            </span>
            <span className="min-w-0 flex-1 text-neutral-800">
                <span className="text-body">{children}</span>
            </span>
        </div>
    );
}

/** A small heading inside a card. */
export function SubHeading({ children }: { children: React.ReactNode }) {
    return (
        <h4 className="mb-2 mt-4 font-medium text-neutral-600">
            <span className="text-caption">{children}</span>
        </h4>
    );
}
