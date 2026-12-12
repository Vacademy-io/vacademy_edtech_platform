import { useQuery } from '@tanstack/react-query';
import { getInstituteId } from '@/constants/helper';
import { getEmailConfigurations } from '@/services/email-configuration-service';
import {
    getChannelMappings,
    getWhatsAppProviderStatus,
    type ChannelMapping,
} from '@/services/whatsapp-provider-service';

const STALE_TIME = 5 * 60 * 1000;

/** The institute's email senders (Settings → Notification). */
export const useEmailSenders = (enabled = true) =>
    useQuery({
        queryKey: ['EMAIL_CONFIGURATIONS', getInstituteId()],
        queryFn: getEmailConfigurations,
        enabled,
        staleTime: STALE_TIME,
    });

export interface WhatsAppAccount {
    connected: boolean;
    provider: string;
    number?: string;
}

/**
 * The WhatsApp account messages go from. An institute sends everything from its one active
 * account; templates and replies belong to that number, so it is shown rather than chosen.
 * Only the provider name and number leave this query: the response also carries credentials.
 */
export const useWhatsAppAccount = (enabled = true) =>
    useQuery({
        queryKey: ['WHATSAPP_SENDING_ACCOUNT', getInstituteId()],
        queryFn: async (): Promise<WhatsAppAccount> => {
            const [status, mappings] = await Promise.all([
                getWhatsAppProviderStatus(),
                getChannelMappings().catch((): ChannelMapping[] => []),
            ]);
            const active = status.providers?.find((p) => p.name === status.activeProvider);
            const credentials = active?.credentials ?? {};
            const channelId =
                credentials.phoneNumberId ??
                credentials.phone_number_id ??
                credentials.whatsappNumber;
            return {
                // `isConfigured` arrives as `configured` (Lombok boolean), so read both, and
                // fall back to stored credentials as the WhatsApp settings screen does.
                connected:
                    !!active &&
                    (active.isConfigured ||
                        !!(active as { configured?: boolean }).configured ||
                        Object.values(credentials).some((v) => !!v?.trim())),
                provider: status.activeProvider,
                number:
                    mappings.find((m) => m.channelId === channelId)?.displayChannelNumber ||
                    credentials.whatsappNumber ||
                    undefined,
            };
        },
        enabled,
        staleTime: STALE_TIME,
        retry: false,
    });
