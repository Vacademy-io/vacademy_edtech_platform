import { Warning, WhatsappLogo } from '@phosphor-icons/react';
import { useWhatsAppAccount, useWhatsAppSenderAccounts } from '@/hooks/use-message-senders';
import {
    Select,
    SelectContent,
    SelectGroup,
    SelectItem,
    SelectLabel,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import type { WhatsAppSenderAccount } from '@/services/whatsapp-provider-service';

const PROVIDER_LABEL: Record<string, string> = { META: 'Meta', WATI: 'WATI', COMBOT: 'Combot' };
const PROVIDER_ORDER = ['META', 'COMBOT', 'WATI'];

/** Picked value meaning "the default number"; Radix Select has no empty value. */
const DEFAULT_VALUE = '__default__';

type Props = {
    /**
     * The chosen number's channel id, or empty for the default. Pass with `onChange` to let
     * the sender choose; without them the line only shows the default number.
     */
    value?: string;
    onChange?: (channelId: string) => void;
};

const accountText = (a: WhatsAppSenderAccount) =>
    [a.label, a.businessName, a.number].filter(Boolean).join(' · ') ||
    `${PROVIDER_LABEL[a.provider] ?? a.provider} (${a.channelId})`;

/**
 * The number a WhatsApp message goes from, or a warning when the institute has none. With
 * `onChange` and more than one number, it is a choice of every number, grouped by provider:
 * replies come back to the chosen number, and its templates must be approved on it.
 */
export const WhatsAppSenderLine = ({ value, onChange }: Props) => {
    const { data, isLoading, isError } = useWhatsAppAccount();
    const choosable = Boolean(onChange);
    const accounts = useWhatsAppSenderAccounts(choosable);
    // Without access to the WhatsApp settings there is nothing true to show.
    if (isError || (!isLoading && !data)) return null;

    if (data && !data.connected) {
        return (
            <div className="flex items-start gap-2 rounded-md bg-warning-50 p-3 text-caption text-warning-700">
                <Warning size={16} className="mt-px shrink-0" />
                <span>
                    Your WhatsApp isn’t set up yet, so this message can’t be sent.{' '}
                    <a
                        href="/settings?selectedTab=whatsapp"
                        target="_blank"
                        rel="noopener noreferrer"
                        className="font-semibold underline"
                    >
                        Link your WhatsApp
                    </a>
                </span>
            </div>
        );
    }

    const list = accounts.data ?? [];
    if (choosable && list.length > 1) {
        const byProvider = PROVIDER_ORDER.map((p) => ({
            provider: p,
            // The default is the first item, above the groups.
            items: list.filter((a) => a.provider === p && !a.isDefault),
        })).filter((g) => g.items.length > 0);
        const chosen = value && list.some((a) => a.channelId === value) ? value : DEFAULT_VALUE;
        const defaultAccount = list.find((a) => a.isDefault);
        return (
            <div className="flex min-h-10 items-center gap-2 rounded-md border border-neutral-200 bg-neutral-50 px-3 py-1 text-body text-neutral-700">
                <WhatsappLogo size={16} className="shrink-0 text-success-600" />
                <span className="shrink-0 text-neutral-500">Send from</span>
                <Select
                    value={chosen}
                    onValueChange={(v) => onChange?.(v === DEFAULT_VALUE ? '' : v)}
                >
                    <SelectTrigger className="h-8 min-w-0 flex-1 border-none bg-transparent px-1 shadow-none focus:ring-0">
                        <SelectValue />
                    </SelectTrigger>
                    <SelectContent>
                        <SelectItem value={DEFAULT_VALUE}>
                            {defaultAccount
                                ? `${accountText(defaultAccount)} (default)`
                                : 'Default number'}
                        </SelectItem>
                        {byProvider.map((group) => (
                            <SelectGroup key={group.provider}>
                                <SelectLabel>
                                    {PROVIDER_LABEL[group.provider] ?? group.provider}
                                </SelectLabel>
                                {group.items.map((a) => (
                                    <SelectItem key={a.channelId} value={a.channelId}>
                                        {accountText(a)}
                                    </SelectItem>
                                ))}
                            </SelectGroup>
                        ))}
                    </SelectContent>
                </Select>
            </div>
        );
    }

    const provider = data ? PROVIDER_LABEL[data.provider] ?? data.provider : '';
    return (
        <div className="flex min-h-10 items-center gap-2 rounded-md border border-neutral-200 bg-neutral-50 px-3 py-2 text-body text-neutral-700">
            <WhatsappLogo size={16} className="shrink-0 text-success-600" />
            <span className="text-neutral-500">Send from</span>
            <span className="min-w-0 break-words">
                {isLoading
                    ? 'Loading…'
                    : [data?.businessName, data?.number].filter(Boolean).join(' · ') ||
                      `Your WhatsApp (${provider})`}
            </span>
        </div>
    );
};

export default WhatsAppSenderLine;
