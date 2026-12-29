import { BASE_URL } from '@/constants/urls';
import { getInstituteId } from '@/constants/helper';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';

const WHATSAPP_CONFIG_BASE = `${BASE_URL}/admin-core-service/institute/whatsapp-config/v1`;

export interface ProviderDetails {
    name: string;
    isConfigured: boolean;
    isActive: boolean;
    /** The server's JSON spells `isConfigured` as `configured`. */
    configured?: boolean;
    credentials: Record<string, string> | null;
    /** Names of the keys that are stored; their values come back blank unless you are an admin. */
    savedKeys?: string[];
}

/** A number added to a provider after its first one (which stays in `providers`). */
export interface WhatsAppNumberDetails {
    id: string;
    provider: 'META' | 'COMBOT' | 'WATI' | string;
    label: string;
    /** Phone number ID (Meta, Com.bot) or number (WATI): what a send names to go from it. */
    channelId: string | null;
    credentials: Record<string, string>;
    savedKeys?: string[];
}

export interface WhatsAppProviderStatusResponse {
    instituteId: string;
    activeProvider: string;
    providers: ProviderDetails[];
    numbers?: WhatsAppNumberDetails[];
}

export interface WhatsAppNumberRequest {
    provider: string;
    label?: string;
    credentials: Record<string, string>;
}

/** The channel id a number is known by, read from its keys as the server reads it. */
export function channelIdFromCredentials(
    provider: string,
    credentials: Record<string, string | undefined>
): string | undefined {
    const pick = (...keys: string[]) =>
        keys.map((k) => credentials[k]?.trim()).find((v) => !!v) || undefined;
    switch (provider.toUpperCase()) {
        case 'META':
            return pick('appId', 'phoneNumberId', 'phone_number_id');
        case 'COMBOT':
            return pick('phone_number_id', 'phoneNumberId');
        case 'WATI':
            return pick('whatsappNumber', 'whatsapp_number', 'phone_number_id', 'phoneNumberId');
        default:
            return undefined;
    }
}

export async function addWhatsAppNumber(request: WhatsAppNumberRequest): Promise<string> {
    const instituteId = getInstituteId();
    const response = await authenticatedAxiosInstance({
        method: 'POST',
        url: `${WHATSAPP_CONFIG_BASE}/numbers`,
        params: { instituteId },
        data: request,
    });
    await evictProviderConfigCache(instituteId || '').catch(() => {});
    return response.data?.id;
}

export async function updateWhatsAppNumber(
    numberId: string,
    request: WhatsAppNumberRequest
): Promise<void> {
    const instituteId = getInstituteId();
    await authenticatedAxiosInstance({
        method: 'PUT',
        url: `${WHATSAPP_CONFIG_BASE}/numbers/${numberId}`,
        params: { instituteId },
        data: request,
    });
    await evictProviderConfigCache(instituteId || '').catch(() => {});
}

export async function removeWhatsAppNumber(numberId: string): Promise<void> {
    const instituteId = getInstituteId();
    await authenticatedAxiosInstance({
        method: 'DELETE',
        url: `${WHATSAPP_CONFIG_BASE}/numbers/${numberId}`,
        params: { instituteId },
    });
    await evictProviderConfigCache(instituteId || '').catch(() => {});
}

export async function makeWhatsAppNumberDefault(numberId: string): Promise<void> {
    const instituteId = getInstituteId();
    await authenticatedAxiosInstance({
        method: 'PUT',
        url: `${WHATSAPP_CONFIG_BASE}/numbers/${numberId}/default`,
        params: { instituteId },
    });
    await evictProviderConfigCache(instituteId || '').catch(() => {});
}

/** One number the institute can send from, as the sender picker lists it. No keys. */
export interface WhatsAppSenderAccount {
    channelId: string;
    provider: string;
    label?: string;
    number?: string;
    businessName?: string;
    isDefault: boolean;
}

export async function getWhatsAppSenderAccounts(): Promise<WhatsAppSenderAccount[]> {
    const instituteId = getInstituteId();
    const response = await authenticatedAxiosInstance({
        method: 'GET',
        url: `${BASE_URL}/notification-service/v1/channel-mapping/sender-accounts`,
        params: { instituteId },
    });
    return Array.isArray(response.data) ? response.data : [];
}

export interface WhatsAppProviderCredentials {
    providerName: string;
    credentials: Record<string, string>;
}

// Provider credential field definitions
export interface CredentialField {
    key: string;
    label: string;
    placeholder: string;
    type: 'text' | 'password';
}

export const PROVIDER_CREDENTIAL_FIELDS: Record<string, CredentialField[]> = {
    COMBOT: [
        { key: 'apiKey', label: 'API Key', placeholder: 'Enter Combot API Key', type: 'password' },
        { key: 'apiUrl', label: 'API URL', placeholder: 'https://api.combot.io/v1', type: 'text' },
        {
            key: 'phone_number_id',
            label: 'Phone Number ID',
            placeholder: 'Enter Phone Number ID',
            type: 'text',
        },
    ],
    WATI: [
        { key: 'apiKey', label: 'API Key', placeholder: 'Enter WATI API Key', type: 'password' },
        {
            key: 'apiUrl',
            label: 'API URL',
            placeholder: 'https://live-server.wati.io',
            type: 'text',
        },
        {
            key: 'whatsappNumber',
            label: 'WhatsApp Number',
            placeholder: '919876543210',
            type: 'text',
        },
    ],
    META: [
        {
            key: 'access_token',
            label: 'Access Token',
            placeholder: 'Enter System User Access Token',
            type: 'password',
        },
        { key: 'app_id', label: 'App ID', placeholder: 'Enter Meta App ID', type: 'text' },
        {
            key: 'app_secret',
            label: 'App Secret',
            placeholder: 'Enter Meta App Secret',
            type: 'password',
        },
        {
            key: 'phoneNumberId',
            label: 'Phone Number ID',
            placeholder: 'Enter Phone Number ID',
            type: 'text',
        },
        {
            key: 'wabaId',
            label: 'WABA ID',
            placeholder: 'Enter WhatsApp Business Account ID',
            type: 'text',
        },
    ],
};

export async function getWhatsAppProviderStatus(): Promise<WhatsAppProviderStatusResponse> {
    const instituteId = getInstituteId();
    const response = await authenticatedAxiosInstance({
        method: 'GET',
        url: `${WHATSAPP_CONFIG_BASE}/status`,
        params: { instituteId },
    });
    return response.data;
}

export async function switchWhatsAppProvider(newProvider: string): Promise<void> {
    const instituteId = getInstituteId();
    await authenticatedAxiosInstance({
        method: 'PUT',
        url: `${WHATSAPP_CONFIG_BASE}/provider`,
        params: { instituteId },
        data: { newProvider },
    });
    // Evict notification service's config cache so it picks up the new provider
    await evictProviderConfigCache(instituteId || '').catch(() => {});
}

export async function updateWhatsAppCredentials(
    request: WhatsAppProviderCredentials
): Promise<void> {
    const instituteId = getInstituteId();
    await authenticatedAxiosInstance({
        method: 'PUT',
        url: `${WHATSAPP_CONFIG_BASE}/credentials`,
        params: { instituteId },
        data: request,
    });
    // Evict notification service's config cache so it picks up new credentials
    await evictProviderConfigCache(instituteId || '').catch(() => {});
}

export async function removeWhatsAppCredentials(providerName: string): Promise<void> {
    const instituteId = getInstituteId();
    await authenticatedAxiosInstance({
        method: 'DELETE',
        url: `${WHATSAPP_CONFIG_BASE}/credentials/${providerName}`,
        params: { instituteId },
    });
}

// ==================== Channel Mapping & Webhook Registration ====================

const CHANNEL_MAPPING_BASE = `${BASE_URL}/notification-service/v1/channel-mapping`;

/** Evict notification service's provider config cache after switching provider or updating credentials */
async function evictProviderConfigCache(instituteId: string): Promise<void> {
    await authenticatedAxiosInstance.post(
        `${CHANNEL_MAPPING_BASE}/evict-cache`,
        null,
        { params: { instituteId } }
    );
}

export interface ChannelMapping {
    channelId: string;
    channelType: string;
    displayChannelNumber: string;
    instituteId: string;
    active: boolean;
}

export async function getChannelMappings(): Promise<ChannelMapping[]> {
    const instituteId = getInstituteId();
    const response = await authenticatedAxiosInstance({
        method: 'GET',
        url: CHANNEL_MAPPING_BASE,
        params: { instituteId },
    });
    return response.data;
}

/** The business name and number WhatsApp messages go from (Meta / Com.bot lines). */
export interface WhatsAppSenderProfile {
    businessName?: string;
    number?: string;
}

export async function getWhatsAppSenderProfile(): Promise<WhatsAppSenderProfile> {
    const instituteId = getInstituteId();
    const response = await authenticatedAxiosInstance({
        method: 'GET',
        url: `${CHANNEL_MAPPING_BASE}/sender-profile`,
        params: { instituteId },
    });
    return response.data ?? {};
}

export async function createChannelMapping(mapping: {
    channelId: string;
    channelType: string;
    displayChannelNumber: string;
}): Promise<ChannelMapping> {
    const instituteId = getInstituteId();
    const response = await authenticatedAxiosInstance({
        method: 'POST',
        url: CHANNEL_MAPPING_BASE,
        data: { ...mapping, instituteId },
    });
    return response.data;
}

export async function deleteChannelMapping(channelId: string): Promise<void> {
    await authenticatedAxiosInstance({
        method: 'DELETE',
        url: `${CHANNEL_MAPPING_BASE}/${channelId}`,
    });
}

export async function registerWatiWebhook(
    watiApiUrl: string,
    watiApiKey: string,
    webhookUrl: string
): Promise<{ success: boolean; message: string }> {
    const response = await authenticatedAxiosInstance({
        method: 'POST',
        url: `${CHANNEL_MAPPING_BASE}/register-webhook/wati`,
        data: { watiApiUrl, watiApiKey, webhookUrl },
    });
    return response.data;
}

export async function registerMetaWebhook(
    webhookUrl: string
): Promise<{ success: boolean; message: string; steps?: string[] }> {
    const instituteId = getInstituteId();
    const response = await authenticatedAxiosInstance({
        method: 'POST',
        url: `${CHANNEL_MAPPING_BASE}/register-webhook/meta`,
        data: { instituteId, webhookUrl },
    });
    return response.data;
}

export async function verifyWebhookEndpoint(
    webhookUrl: string
): Promise<{ success: boolean; message: string }> {
    const response = await authenticatedAxiosInstance({
        method: 'POST',
        url: `${CHANNEL_MAPPING_BASE}/verify-webhook`,
        data: { webhookUrl },
    });
    return response.data;
}

/**
 * Generate the correct webhook URL for a given provider.
 */
export function getWebhookUrl(provider: string, channelId?: string): string {
    switch (provider.toUpperCase()) {
        case 'WATI':
            return `${BASE_URL}/notification-service/webhook/v1/wati/${channelId || 'YOUR_CHANNEL_ID'}`;
        case 'META':
            return `${BASE_URL}/notification-service/v1/webhook/whatsapp`;
        case 'COMBOT':
            return `${BASE_URL}/notification-service/v1/webhook/whatsapp`;
        default:
            return `${BASE_URL}/notification-service/v1/webhook/whatsapp`;
    }
}

/**
 * Map provider name to channel type for channel_to_institute_mapping.
 */
export function providerToChannelType(provider: string): string {
    switch (provider.toUpperCase()) {
        case 'WATI': return 'WHATSAPP_WATI';
        case 'META': return 'WHATSAPP_META';
        case 'COMBOT': return 'WHATSAPP_COMBOT';
        default: return 'WHATSAPP';
    }
}
