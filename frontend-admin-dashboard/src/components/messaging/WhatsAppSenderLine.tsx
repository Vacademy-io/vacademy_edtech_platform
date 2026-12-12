import { Warning, WhatsappLogo } from '@phosphor-icons/react';
import { useWhatsAppAccount } from '@/hooks/use-message-senders';

const PROVIDER_LABEL: Record<string, string> = { META: 'Meta', WATI: 'WATI', COMBOT: 'Combot' };

/**
 * The number a WhatsApp message goes from, or a warning when the institute has none. Shown, not
 * chosen: the templates on offer belong to this account, and replies come back to it.
 */
export const WhatsAppSenderLine = () => {
    const { data, isLoading, isError } = useWhatsAppAccount();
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
    const provider = data ? PROVIDER_LABEL[data.provider] ?? data.provider : '';
    return (
        <div className="flex min-h-10 items-center gap-2 rounded-md border border-neutral-200 bg-neutral-50 px-3 py-2 text-body text-neutral-700">
            <WhatsappLogo size={16} className="shrink-0 text-success-600" />
            <span className="text-neutral-500">Send from</span>
            <span className="min-w-0 break-words">
                {isLoading
                    ? 'Loading…'
                    : data?.number
                      ? `${data.number} (${provider})`
                      : `Your WhatsApp (${provider})`}
            </span>
        </div>
    );
};

export default WhatsAppSenderLine;
