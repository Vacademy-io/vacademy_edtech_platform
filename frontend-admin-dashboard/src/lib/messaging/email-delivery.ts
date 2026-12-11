import type { EmailConfiguration } from '@/services/email-configuration-service';

/** The institute's main sender. Every email goes from it unless another one is picked. */
export const MAIN_SENDER = 'UTILITY_EMAIL';

export type CopyMode = 'BCC' | 'CC';

/** Who an email comes from and who gets a copy. */
export interface EmailDelivery {
    /** Sender key in the institute's email settings. */
    emailType: string;
    /** Copy addresses for this email only. Empty = the CC settings in Settings → Notification. */
    cc: string[];
    ccMode: CopyMode;
}

export const DEFAULT_EMAIL_DELIVERY: EmailDelivery = {
    emailType: MAIN_SENDER,
    cc: [],
    ccMode: 'BCC',
};

const EMAIL_RE = /^[^\s@,;]+@[^\s@,;]+\.[^\s@,;]+$/;

/** Splits what was typed into usable addresses and the parts that are not addresses. */
export const parseCopyAddresses = (text: string): { emails: string[]; invalid: string[] } => {
    const parts = text
        .split(/[,;\n]/)
        .map((part) => part.trim())
        .filter(Boolean);
    return {
        emails: [...new Set(parts.filter((part) => EMAIL_RE.test(part)))],
        invalid: parts.filter((part) => !EMAIL_RE.test(part)),
    };
};

/** True for the address we lend to institutes that have not set up their own. */
export const isPlatformSender = (sender?: EmailConfiguration) =>
    !!sender?.description?.startsWith('Default platform sender');

const COMMERCIAL_TYPES = new Set(['PROMOTIONAL_EMAIL', 'MARKETING_EMAIL']);

/** True when mail from this address can wait, or be skipped for people who unsubscribed. */
export const isLimitedSender = (sender: EmailConfiguration) =>
    !!sender.rampEnabled ||
    (sender.maxPerDay ?? 0) > 0 ||
    !!sender.skipWeekends ||
    !!sender.listUnsubscribe ||
    COMMERCIAL_TYPES.has(sender.type.trim().toUpperCase());

/** What sending from this address changes, in the admin's words. Empty when nothing does. */
export const senderNotes = (sender?: EmailConfiguration): string[] => {
    if (!sender) return [];
    const notes: string[] = [];
    if (isPlatformSender(sender)) {
        notes.push('Your own email address isn’t set up yet, so emails go out from Vacademy’s.');
    }
    if (sender.verified === false) {
        notes.push('This address isn’t verified yet, so emails go out from Vacademy’s address.');
    }
    if (sender.rampEnabled || (sender.maxPerDay ?? 0) > 0) {
        notes.push('This address has a daily limit. Emails over the limit wait for the next day.');
    }
    if (sender.skipWeekends) {
        notes.push('This address doesn’t send on weekends. Those emails go out on Monday.');
    }
    if (sender.listUnsubscribe || COMMERCIAL_TYPES.has(sender.type.trim().toUpperCase())) {
        notes.push('Anyone who unsubscribed from this address won’t get the email.');
    }
    return notes;
};

/** The options of one send. Left out when unset, so the request is what it was before. */
export const copyOptions = (delivery: EmailDelivery): { cc?: string[]; ccMode?: CopyMode } =>
    delivery.cc.length > 0 ? { cc: delivery.cc, ccMode: delivery.ccMode } : {};

/**
 * Puts the chosen sender and copies on every email step of a workflow. Untouched choices add
 * nothing, so a workflow saved with the defaults is identical to one saved before this existed.
 */
export const withEmailDelivery = <T extends { node_type: string; config?: unknown }>(
    nodes: T[],
    delivery: EmailDelivery
): T[] => {
    const extra = {
        ...(delivery.emailType && delivery.emailType !== MAIN_SENDER
            ? { emailType: delivery.emailType }
            : {}),
        ...copyOptions(delivery),
    };
    if (Object.keys(extra).length === 0) return nodes;
    return nodes.map((node) =>
        node.node_type === 'SEND_EMAIL'
            ? { ...node, config: { ...((node.config as object | undefined) ?? {}), ...extra } }
            : node
    );
};

/** Reads the sender and copies saved on a workflow's email step. */
export const deliveryFromConfig = (config: Record<string, unknown>): EmailDelivery => ({
    emailType: typeof config.emailType === 'string' && config.emailType ? config.emailType : MAIN_SENDER,
    cc: Array.isArray(config.cc) ? config.cc.filter((c): c is string => typeof c === 'string') : [],
    ccMode: config.ccMode === 'CC' ? 'CC' : 'BCC',
});

/** The step's config with a changed sender or copies. Unset choices are left off it. */
export const configWithDelivery = (
    config: Record<string, unknown>,
    patch: Partial<EmailDelivery>
): Record<string, unknown> => {
    const next = { ...deliveryFromConfig(config), ...patch };
    const rest = { ...config };
    delete rest.emailType;
    delete rest.cc;
    delete rest.ccMode;
    return {
        ...rest,
        ...(next.emailType !== MAIN_SENDER ? { emailType: next.emailType } : {}),
        ...(next.cc.length > 0 || next.ccMode === 'CC' ? { cc: next.cc, ccMode: next.ccMode } : {}),
    };
};
