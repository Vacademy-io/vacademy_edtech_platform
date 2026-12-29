import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { RESULT_NOTIFICATION_TEMPLATE, WHATSAPP_TEMPLATE_BASE } from '@/constants/urls';

export type ResultChannel = 'EMAIL' | 'WHATSAPP';

/** Who the message is for: the learner (default) or the learner's parents. */
export type ResultAudience = 'LEARNER' | 'PARENT';

export interface ResultTemplateConfig {
    template_id?: string | null;
    template_name?: string | null;
    template_subject?: string | null;
    /** WhatsApp: channel id of the number it goes from; empty = the default number. */
    whatsapp_sender?: string | null;
}

/** The learner audience is the server default, so it is not sent. */
const audienceParam = (audience: ResultAudience) => (audience === 'PARENT' ? { audience } : {});

/**
 * The template sent when an assessment's results are released, per channel. With no
 * assessmentId this is the institute default; with one, that assessment's override.
 */
export const getResultTemplate = async (
    instituteId: string,
    channel: ResultChannel,
    assessmentId?: string,
    audience: ResultAudience = 'LEARNER'
): Promise<ResultTemplateConfig> => {
    const response = await authenticatedAxiosInstance.get(RESULT_NOTIFICATION_TEMPLATE, {
        params: {
            instituteId,
            channel,
            ...(assessmentId ? { assessmentId } : {}),
            ...audienceParam(audience),
        },
    });
    return response.data ?? {};
};

export const setResultTemplate = async (
    instituteId: string,
    channel: ResultChannel,
    templateId: string,
    assessmentId?: string,
    audience: ResultAudience = 'LEARNER'
) => {
    await authenticatedAxiosInstance.post(RESULT_NOTIFICATION_TEMPLATE, null, {
        params: {
            instituteId,
            channel,
            templateId,
            ...(assessmentId ? { assessmentId } : {}),
            ...audienceParam(audience),
        },
    });
};

/** An approved template from the WhatsApp template builder (notification-service). */
export interface ResultWhatsAppTemplate {
    name: string;
    language: string;
    category?: string;
    bodyText?: string;
    /** DOCUMENT (carries the report PDF) or NONE / TEXT (text only). */
    headerType: string;
}

/**
 * The institute's approved WhatsApp templates that can carry a result: a Document header (the
 * report PDF is that document) and, when {@code textAllowed}, text-only ones too (parents can be
 * told the marks without the PDF).
 */
export const listResultWhatsAppTemplates = async (
    instituteId: string,
    {
        textAllowed = false,
        sender,
    }: {
        textAllowed?: boolean;
        /** A WhatsApp number's channel id: its templates. Empty = the default number. */
        sender?: string;
    } = {}
): Promise<ResultWhatsAppTemplate[]> => {
    const response = await authenticatedAxiosInstance.get(`${WHATSAPP_TEMPLATE_BASE}/list`, {
        params: sender ? { instituteId, sender } : { instituteId },
    });
    const rows: Array<
        Omit<ResultWhatsAppTemplate, 'headerType'> & { status?: string; headerType?: string }
    > = Array.isArray(response.data) ? response.data : [];
    return rows
        .map((t) => ({ ...t, headerType: (t.headerType || 'NONE').toUpperCase() }))
        .filter(
            (t) =>
                (t.status ?? '').toUpperCase() === 'APPROVED' &&
                (t.headerType === 'DOCUMENT' ||
                    (textAllowed && (t.headerType === 'NONE' || t.headerType === 'TEXT')))
        )
        .map((t) => ({
            name: t.name,
            language: t.language || 'en',
            category: t.category,
            bodyText: t.bodyText,
            headerType: t.headerType,
        }));
};

/** Binds a builder template by name; the server registers it for result release on first use. */
export const setResultWhatsAppTemplate = async (
    instituteId: string,
    templateName: string,
    language: string,
    assessmentId?: string,
    audience: ResultAudience = 'LEARNER',
    /** Channel id of the WhatsApp number to send from; empty = the default number. */
    whatsappSender?: string
) => {
    await authenticatedAxiosInstance.post(`${RESULT_NOTIFICATION_TEMPLATE}/whatsapp`, null, {
        params: {
            instituteId,
            templateName,
            language,
            ...(whatsappSender ? { whatsappSender } : {}),
            ...(assessmentId ? { assessmentId } : {}),
            ...audienceParam(audience),
        },
    });
};

export const clearResultTemplate = async (
    instituteId: string,
    channel: ResultChannel,
    assessmentId?: string,
    audience: ResultAudience = 'LEARNER'
) => {
    await authenticatedAxiosInstance.delete(RESULT_NOTIFICATION_TEMPLATE, {
        params: {
            instituteId,
            channel,
            ...(assessmentId ? { assessmentId } : {}),
            ...audienceParam(audience),
        },
    });
};
