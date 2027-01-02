/**
 * OTP verification for a lead list's Email and Phone fields.
 *
 * Stored per list in `audience.setting_json` → `contactVerification`, next to
 * `postSubmitConfiguration` and `formAppearance`, and read back by
 * admin_core's ContactVerificationService (which decides the sender and template
 * from here, never from the public request) and by the public form.
 *
 * Off by default: a list saved before this feature, or one whose admin never
 * touches the card, asks nobody for a code.
 *
 * Bulk upload and API integration are never asked for a code — nobody is there
 * to type one — so only the two hand-filled ways in have a switch.
 */

export type WhatsAppSender = 'INSTITUTE' | 'VACADEMY';
export type WhatsAppProvider = '' | 'META' | 'WATI';

export interface EmailVerificationSetting {
    enabled: boolean;
    /** The lead fills the form themselves (link, embed, website form). */
    onForm: boolean;
    /** Front desk / counsellor adds the lead from the dashboard. */
    onStaffEntry: boolean;
    /** Sender key in the institute's email settings; '' = the standard (utility) sender. */
    emailType: string;
    /** EMAIL template id; '' = the standard verification email. */
    templateId: string;
}

export interface PhoneVerificationSetting {
    enabled: boolean;
    onForm: boolean;
    onStaffEntry: boolean;
    /**
     * Legacy choice. The institute's own WhatsApp is always used when it has one; Vacademy's
     * only when it has none.
     */
    sender: WhatsAppSender;
    /** Which linked account sends when the institute has more than one; '' = its active one. */
    provider: WhatsAppProvider;
    /** Approved WhatsApp template; '' = the institute's standard OTP template. */
    templateName: string;
    languageCode: string;
    /** Body placeholders in that template; each is filled with the code. */
    bodyVariableCount: number;
    /** Whether that template has a copy-code / one-tap button. */
    hasCodeButton: boolean;
}

export interface ContactVerificationSetting {
    email: EmailVerificationSetting;
    phone: PhoneVerificationSetting;
}

export const CONTACT_VERIFICATION_KEY = 'contactVerification';

export const DEFAULT_CONTACT_VERIFICATION: ContactVerificationSetting = {
    email: {
        enabled: false,
        onForm: true,
        onStaffEntry: false,
        emailType: '',
        templateId: '',
    },
    phone: {
        enabled: false,
        onForm: true,
        onStaffEntry: false,
        sender: 'INSTITUTE',
        provider: '',
        templateName: '',
        languageCode: '',
        bodyVariableCount: 1,
        hasCodeButton: false,
    },
};

const safeParse = (value?: string | null): Record<string, unknown> => {
    if (!value) return {};
    try {
        const parsed = JSON.parse(value);
        return parsed && typeof parsed === 'object' && !Array.isArray(parsed) ? parsed : {};
    } catch {
        return {};
    }
};

const bool = (v: unknown, fallback: boolean) => (typeof v === 'boolean' ? v : fallback);
const str = (v: unknown) => (typeof v === 'string' ? v : '');

/** Fills every missing or malformed key with its default. */
export const normalizeContactVerification = (raw: unknown): ContactVerificationSetting => {
    const root = (raw && typeof raw === 'object' ? raw : {}) as Record<string, unknown>;
    const e = (root.email && typeof root.email === 'object' ? root.email : {}) as Record<
        string,
        unknown
    >;
    const p = (root.phone && typeof root.phone === 'object' ? root.phone : {}) as Record<
        string,
        unknown
    >;
    const d = DEFAULT_CONTACT_VERIFICATION;
    const count = Number(p.bodyVariableCount);
    return {
        email: {
            enabled: bool(e.enabled, d.email.enabled),
            onForm: bool(e.onForm, d.email.onForm),
            onStaffEntry: bool(e.onStaffEntry, d.email.onStaffEntry),
            emailType: str(e.emailType),
            templateId: str(e.templateId),
        },
        phone: {
            enabled: bool(p.enabled, d.phone.enabled),
            onForm: bool(p.onForm, d.phone.onForm),
            onStaffEntry: bool(p.onStaffEntry, d.phone.onStaffEntry),
            sender: p.sender === 'VACADEMY' ? 'VACADEMY' : 'INSTITUTE',
            provider: p.provider === 'META' || p.provider === 'WATI' ? p.provider : '',
            templateName: str(p.templateName),
            languageCode: str(p.languageCode),
            bodyVariableCount: Number.isFinite(count) && count >= 0 ? count : 1,
            hasCodeButton: bool(p.hasCodeButton, false),
        },
    };
};

export const parseContactVerification = (settingJson?: string | null) =>
    normalizeContactVerification(safeParse(settingJson)[CONTACT_VERIFICATION_KEY]);

/** Writes the setting into the blob, keeping every other key. */
export const applyContactVerification = (
    settingJson: string | null | undefined,
    value: ContactVerificationSetting
): string => {
    const blob = safeParse(settingJson);
    blob[CONTACT_VERIFICATION_KEY] = normalizeContactVerification(value);
    return JSON.stringify(blob);
};

/**
 * A setting turned on but with neither way in ticked asks nobody for anything.
 * Returned as a message so the form can say so instead of saving a silent no-op.
 */
export const validateContactVerification = (value: ContactVerificationSetting): string | null => {
    if (value.email.enabled && !value.email.onForm && !value.email.onStaffEntry) {
        return 'Email OTP is on, but neither "Lead fills the form" nor "Front desk adds the lead" is ticked.';
    }
    if (value.phone.enabled && !value.phone.onForm && !value.phone.onStaffEntry) {
        return 'Phone OTP is on, but neither "Lead fills the form" nor "Front desk adds the lead" is ticked.';
    }
    return null;
};

// ── Template helpers ────────────────────────────────────────────────────────

export const OTP_PLACEHOLDER = '{{otp}}';
const OTP_PLACEHOLDER_RE = /\{\{\s*otp\s*\}\}/i;

export const hasOtpPlaceholder = (html?: string | null) => OTP_PLACEHOLDER_RE.test(html ?? '');

/** Fills the placeholders the server fills, for previews. */
export const fillEmailPreview = (text: string, instituteName: string, sampleCode = '482913') =>
    text
        .replace(/\{\{\s*otp\s*\}\}/gi, sampleCode)
        .replace(/\{\{\s*institute_name\s*\}\}/gi, instituteName)
        .replace(/\{\{\s*(name|fullName|full_name)\s*\}\}/gi, 'Aarav Sharma');

/** Distinct `{{1}}` / `{{name}}` placeholders in a WhatsApp template body. */
export const countWhatsAppBodyVariables = (bodyText?: string | null): number => {
    const matches = (bodyText ?? '').match(/\{\{\s*[^}]+\s*\}\}/g) ?? [];
    return new Set(matches.map((m) => m.replace(/\s/g, ''))).size;
};

/** Copy-code / one-tap buttons, and URL buttons with a placeholder, take the code too. */
export const whatsAppTemplateHasCodeButton = (
    buttons?: Array<{ type?: string; url?: string }> | null
): boolean =>
    (buttons ?? []).some((b) => {
        const type = (b.type ?? '').toUpperCase();
        return (
            type === 'OTP' ||
            type === 'COPY_CODE' ||
            type === 'ONE_TAP' ||
            (type === 'URL' && /\{\{/.test(b.url ?? ''))
        );
    });

/**
 * The code message from Vacademy's WhatsApp: the approved `vacademy_lead_otp`
 * template on the Vacademy Admin institute, word for word as Meta approved it.
 */
export const VACADEMY_WHATSAPP_PREVIEW = {
    name: 'Vacademy verification code',
    headerType: 'NONE',
    bodyText: '*{{otp}}* is your verification code. For your security, do not share this code.',
    footerText: 'Expires in 10 minutes.',
    buttons: [{ type: 'URL', text: 'Copy code' }],
};

/**
 * Starter "Verification code" email, offered when the institute has no template
 * with {{otp}} yet. Inline styles only, as email clients require.
 */
export const STARTER_VERIFICATION_EMAIL = {
    name: 'Lead verification code',
    subject: '{{otp}} is your verification code for {{institute_name}}',
    content: `<div style="font-family:Arial,Helvetica,sans-serif;max-width:480px;margin:0 auto;padding:24px;color:#1f2937">
  <h2 style="margin:0 0 12px;font-size:20px">Confirm your email</h2>
  <p style="margin:0 0 16px;font-size:14px;line-height:20px">Hi {{fullName}}, use this code to confirm your email address with {{institute_name}}.</p>
  <div style="font-size:32px;font-weight:bold;letter-spacing:8px;padding:16px;text-align:center;background:#f3f4f6;border-radius:8px">{{otp}}</div>
  <p style="margin:16px 0 0;font-size:12px;line-height:18px;color:#6b7280">This code expires in 10 minutes. If you did not ask for it, you can ignore this email.</p>
</div>`,
};
