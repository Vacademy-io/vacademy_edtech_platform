import { useQuery } from '@tanstack/react-query';
import { getInstituteId } from '@/constants/helper';
import { getEmailConfigurations } from '@/services/email-configuration-service';
import {
    getChannelMappings,
    getWhatsAppProviderStatus,
    getWhatsAppSenderProfile,
    getWhatsAppSenderAccounts,
    type ChannelMapping,
    type WhatsAppSenderProfile,
} from '@/services/whatsapp-provider-service';

const STALE_TIME = 5 * 60 * 1000;

/**
 * The number saved on the line's mapping. Setup saves the phone number ID there when it has
 * no number, and an ID means nothing to the person sending, so that is not shown.
 */
const savedNumber = (mapping?: ChannelMapping) => {
    const shown = mapping?.displayChannelNumber?.trim();
    return shown && shown !== mapping?.channelId ? shown : undefined;
};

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
    /** The verified business name people see on the chat. */
    businessName?: string;
    number?: string;
}

/**
 * The WhatsApp account messages go from. An institute sends everything from its one active
 * account; templates and replies belong to that number, so it is shown rather than chosen.
 * Only the provider name, business name and number leave this query: the status response
 * also carries credentials. Meta and Com.bot lines are asked for their business name and
 * number; WATI keeps the number it was set up with.
 */
export const useWhatsAppAccount = (enabled = true) =>
    useQuery({
        queryKey: ['WHATSAPP_SENDING_ACCOUNT', getInstituteId()],
        queryFn: async (): Promise<WhatsAppAccount> => {
            const [status, mappings] = await Promise.all([
                getWhatsAppProviderStatus(),
                getChannelMappings().catch((): ChannelMapping[] => []),
            ]);
            const profile: WhatsAppSenderProfile =
                (status.activeProvider ?? '').toUpperCase() === 'WATI'
                    ? {}
                    : await getWhatsAppSenderProfile().catch((): WhatsAppSenderProfile => ({}));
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
                businessName: profile.businessName,
                number:
                    profile.number ||
                    savedNumber(mappings.find((m) => m.channelId === channelId)) ||
                    credentials.whatsappNumber ||
                    undefined,
            };
        },
        enabled,
        staleTime: STALE_TIME,
        retry: false,
    });

/**
 * Every WhatsApp number the institute can send from: each provider's first number and the
 * ones added after it in Settings → WhatsApp, the default first. A send names one by its
 * `channelId` (`options.whatsappSender`); naming none sends from the default.
 */
export const useWhatsAppSenderAccounts = (enabled = true) =>
    useQuery({
        queryKey: ['WHATSAPP_SENDER_ACCOUNTS', getInstituteId()],
        queryFn: async () => {
            const accounts = await getWhatsAppSenderAccounts();
            return [...accounts].sort((a, b) => Number(b.isDefault) - Number(a.isDefault));
        },
        enabled,
        staleTime: STALE_TIME,
        retry: false,
    });
