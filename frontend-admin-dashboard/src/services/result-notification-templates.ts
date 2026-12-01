import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { RESULT_NOTIFICATION_TEMPLATE, WHATSAPP_TEMPLATE_BASE } from '@/constants/urls';

export type ResultChannel = 'EMAIL' | 'WHATSAPP';

export interface ResultTemplateConfig {
    template_id?: string | null;
    template_name?: string | null;
    template_subject?: string | null;
}

/**
 * The template sent when an assessment's results are released, per channel. With no
 * assessmentId this is the institute default; with one, that assessment's override.
 */
export const getResultTemplate = async (
    instituteId: string,
    channel: ResultChannel,
    assessmentId?: string
): Promise<ResultTemplateConfig> => {
    const response = await authenticatedAxiosInstance.get(RESULT_NOTIFICATION_TEMPLATE, {
        params: { instituteId, channel, ...(assessmentId ? { assessmentId } : {}) },
    });
    return response.data ?? {};
};

export const setResultTemplate = async (
    instituteId: string,
    channel: ResultChannel,
    templateId: string,
    assessmentId?: string
) => {
    await authenticatedAxiosInstance.post(RESULT_NOTIFICATION_TEMPLATE, null, {
        params: { instituteId, channel, templateId, ...(assessmentId ? { assessmentId } : {}) },
    });
};

/** An approved template from the WhatsApp template builder (notification-service). */
export interface ResultWhatsAppTemplate {
    name: string;
    language: string;
    category?: string;
    bodyText?: string;
}

/**
 * The institute's approved WhatsApp templates with a Document header: only those can carry the
 * learner's report PDF, which is sent as the header document.
 */
export const listResultWhatsAppTemplates = async (
    instituteId: string
): Promise<ResultWhatsAppTemplate[]> => {
    const response = await authenticatedAxiosInstance.get(`${WHATSAPP_TEMPLATE_BASE}/list`, {
        params: { instituteId },
    });
    const rows: Array<ResultWhatsAppTemplate & { status?: string; headerType?: string }> =
        Array.isArray(response.data) ? response.data : [];
    return rows
        .filter(
            (t) =>
                (t.status ?? '').toUpperCase() === 'APPROVED' &&
                (t.headerType ?? '').toUpperCase() === 'DOCUMENT'
        )
        .map((t) => ({
            name: t.name,
            language: t.language || 'en',
            category: t.category,
            bodyText: t.bodyText,
        }));
};

/** Binds a builder template by name; the server registers it for result release on first use. */
export const setResultWhatsAppTemplate = async (
    instituteId: string,
    templateName: string,
    language: string,
    assessmentId?: string
) => {
    await authenticatedAxiosInstance.post(`${RESULT_NOTIFICATION_TEMPLATE}/whatsapp`, null, {
        params: { instituteId, templateName, language, ...(assessmentId ? { assessmentId } : {}) },
    });
};

export const clearResultTemplate = async (
    instituteId: string,
    channel: ResultChannel,
    assessmentId?: string
) => {
    await authenticatedAxiosInstance.delete(RESULT_NOTIFICATION_TEMPLATE, {
        params: { instituteId, channel, ...(assessmentId ? { assessmentId } : {}) },
    });
};
