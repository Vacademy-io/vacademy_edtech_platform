import { useMemo, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import {
    ArrowSquareOut,
    ArrowsClockwise,
    ChatCircleText,
    Desk,
    Envelope,
    Info,
    Plus,
    ShieldCheck,
    UserCircle,
    WarningCircle,
} from '@phosphor-icons/react';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { Switch } from '@/components/ui/switch';
import { Checkbox } from '@/components/ui/checkbox';
import { Skeleton } from '@/components/ui/skeleton';
import { MyButton } from '@/components/design-system/button';
import { SearchableSelect } from '@/components/design-system/searchable-select';
import {
    TemplateSearchableSelect,
    toTemplateOptions,
} from '@/components/templates/TemplateSearchableSelect';
import { WhatsAppTemplatePreview } from '@/components/templates/WhatsAppTemplatePreview';
import { cn } from '@/lib/utils';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { getEmailConfigurations } from '@/services/email-configuration-service';
import {
    createMessageTemplate,
    getMessageTemplatesByType,
} from '@/services/message-template-service';
import { getWhatsAppProviderStatus } from '@/services/whatsapp-provider-service';
import {
    listTemplates,
    type WhatsAppTemplateDTO,
} from '@/routes/communication/whatsapp-templates/-services/template-api';
import {
    countWhatsAppBodyVariables,
    fillEmailPreview,
    hasOtpPlaceholder,
    STARTER_VERIFICATION_EMAIL,
    VACADEMY_WHATSAPP_PREVIEW,
    whatsAppTemplateHasCodeButton,
    type ContactVerificationSetting,
    type EmailVerificationSetting,
    type PhoneVerificationSetting,
} from '@/services/audience-contact-verification';

const SAMPLE_CODE = '482913';
const STANDARD = '__standard__';

interface ContactVerificationCardProps {
    value: ContactVerificationSetting;
    onChange: (value: ContactVerificationSetting) => void;
}

/**
 * "Verify email & phone with OTP" — one switch per field, the two hand-filled ways in,
 * where the code comes from, and what it says. Written for someone who has never heard
 * the word "template": every choice has a sensible default and shows its message.
 */
const ContactVerificationCard = ({ value, onChange }: ContactVerificationCardProps) => {
    const setEmail = (patch: Partial<EmailVerificationSetting>) =>
        onChange({ ...value, email: { ...value.email, ...patch } });
    const setPhone = (patch: Partial<PhoneVerificationSetting>) =>
        onChange({ ...value, phone: { ...value.phone, ...patch } });

    return (
        <Card className="mb-4">
            <CardHeader>
                <CardTitle className="flex flex-col gap-1">
                    <span className="flex items-center gap-2 text-h3 font-semibold">
                        <ShieldCheck size={22} className="text-primary-500" />
                        Verify email &amp; phone with OTP
                    </span>
                    <span className="text-body font-regular text-neutral-600">
                        Send a one-time code so you know the email or phone number really belongs to
                        the lead. Leads added by bulk upload or API integration are saved without a
                        code.
                    </span>
                </CardTitle>
            </CardHeader>
            <CardContent className="flex flex-col gap-4">
                <ChannelPanel
                    icon={<Envelope size={20} />}
                    title="Email OTP"
                    subtitle="A code is emailed to the address typed in the Email field"
                    enabled={value.email.enabled}
                    onEnabledChange={(enabled) => setEmail({ enabled })}
                    onForm={value.email.onForm}
                    onStaffEntry={value.email.onStaffEntry}
                    onWaysChange={setEmail}
                >
                    <EmailSettings value={value.email} onChange={setEmail} />
                </ChannelPanel>

                <ChannelPanel
                    icon={<ChatCircleText size={20} />}
                    title="Phone OTP (WhatsApp)"
                    subtitle="A code is sent on WhatsApp to the number typed in the Phone field"
                    enabled={value.phone.enabled}
                    onEnabledChange={(enabled) => setPhone({ enabled })}
                    onForm={value.phone.onForm}
                    onStaffEntry={value.phone.onStaffEntry}
                    onWaysChange={setPhone}
                >
                    <PhoneSettings value={value.phone} onChange={setPhone} />
                </ChannelPanel>
            </CardContent>
        </Card>
    );
};

// ── Shared panel ────────────────────────────────────────────────────────────

interface ChannelPanelProps {
    icon: React.ReactNode;
    title: string;
    subtitle: string;
    enabled: boolean;
    onEnabledChange: (enabled: boolean) => void;
    onForm: boolean;
    onStaffEntry: boolean;
    onWaysChange: (patch: { onForm?: boolean; onStaffEntry?: boolean }) => void;
    children: React.ReactNode;
}

const ChannelPanel = ({
    icon,
    title,
    subtitle,
    enabled,
    onEnabledChange,
    onForm,
    onStaffEntry,
    onWaysChange,
    children,
}: ChannelPanelProps) => {
    const noWayPicked = enabled && !onForm && !onStaffEntry;
    return (
        <div
            className={cn(
                'rounded-lg border transition-colors',
                enabled ? 'border-primary-200' : 'border-neutral-200'
            )}
        >
            <div className="flex items-center gap-3 p-4">
                <span
                    className={cn(
                        'flex size-10 shrink-0 items-center justify-center rounded-lg',
                        enabled ? 'bg-primary-50 text-primary-500' : 'bg-neutral-100 text-neutral-500'
                    )}
                >
                    {icon}
                </span>
                <span className="flex min-w-0 flex-1 flex-col">
                    <span className="text-subtitle font-semibold text-neutral-800">{title}</span>
                    <span className="text-caption text-neutral-500">{subtitle}</span>
                </span>
                <Switch checked={enabled} onCheckedChange={onEnabledChange} aria-label={title} />
            </div>

            {enabled && (
                <div className="flex flex-col gap-5 border-t border-neutral-200 p-4">
                    <section className="flex flex-col gap-2">
                        <SectionLabel>Ask for the code when</SectionLabel>
                        <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
                            <WayOption
                                icon={<UserCircle size={20} />}
                                title="The lead fills the form"
                                description="Shared link, embed or website form. The lead types the code they receive."
                                checked={onForm}
                                onCheckedChange={(checked) => onWaysChange({ onForm: checked })}
                            />
                            <WayOption
                                icon={<Desk size={20} />}
                                title="Front desk adds the lead"
                                description="Staff press “Send code” and type in the code the lead reads out. Leave off to save without a code."
                                checked={onStaffEntry}
                                onCheckedChange={(checked) => onWaysChange({ onStaffEntry: checked })}
                            />
                        </div>
                        {noWayPicked && (
                            <p className="flex items-center gap-1.5 text-caption text-warning-700">
                                <WarningCircle size={14} /> Tick at least one, or nobody will be
                                asked for a code.
                            </p>
                        )}
                    </section>
                    {children}
                </div>
            )}
        </div>
    );
};

const SectionLabel = ({ children }: { children: React.ReactNode }) => (
    <span className="text-caption font-semibold uppercase tracking-wide text-neutral-500">
        {children}
    </span>
);

const WayOption = ({
    icon,
    title,
    description,
    checked,
    onCheckedChange,
}: {
    icon: React.ReactNode;
    title: string;
    description: string;
    checked: boolean;
    onCheckedChange: (checked: boolean) => void;
}) => (
    <label
        className={cn(
            'flex cursor-pointer items-start gap-3 rounded-lg border p-3 transition-colors',
            checked ? 'border-primary-300 bg-primary-50' : 'border-neutral-200 hover:bg-neutral-50'
        )}
    >
        <Checkbox
            checked={checked}
            onCheckedChange={(next) => onCheckedChange(next === true)}
            className="mt-0.5"
        />
        <span className="flex min-w-0 flex-col gap-0.5">
            <span className="flex items-center gap-1.5 text-body font-semibold text-neutral-800">
                <span className="text-neutral-500">{icon}</span>
                {title}
            </span>
            <span className="text-caption text-neutral-500">{description}</span>
        </span>
    </label>
);

const Hint = ({
    tone = 'info',
    children,
}: {
    tone?: 'info' | 'warning';
    children: React.ReactNode;
}) => (
    <p
        className={cn(
            'flex items-start gap-2 rounded-md p-3 text-caption',
            tone === 'warning' ? 'bg-warning-50 text-warning-700' : 'bg-info-50 text-info-700'
        )}
    >
        {tone === 'warning' ? (
            <WarningCircle size={16} className="mt-px shrink-0" />
        ) : (
            <Info size={16} className="mt-px shrink-0" />
        )}
        <span>{children}</span>
    </p>
);

const openInNewTab = (path: string) => window.open(path, '_blank', 'noopener,noreferrer');

// ── Email ───────────────────────────────────────────────────────────────────

const EMAIL_TEMPLATES_KEY = ['contact-verification', 'email-templates'];

const EmailSettings = ({
    value,
    onChange,
}: {
    value: EmailVerificationSetting;
    onChange: (patch: Partial<EmailVerificationSetting>) => void;
}) => {
    const queryClient = useQueryClient();
    const { instituteDetails } = useInstituteDetailsStore();
    const instituteName = instituteDetails?.institute_name || 'Your Institute';
    const [creating, setCreating] = useState(false);

    const senders = useQuery({
        queryKey: ['contact-verification', 'email-senders'],
        queryFn: async () => {
            const result = await getEmailConfigurations();
            return Array.isArray(result) ? result : [];
        },
        staleTime: 5 * 60 * 1000,
    });
    const templates = useQuery({
        queryKey: EMAIL_TEMPLATES_KEY,
        queryFn: () => getMessageTemplatesByType('EMAIL'),
        staleTime: 60 * 1000,
    });

    const senderOptions = useMemo(
        () => [
            { value: STANDARD, label: 'Standard sender (your institute’s main email)' },
            ...(senders.data ?? []).map((s) => ({
                value: s.type,
                label: s.name ? `${s.name} (${s.email})` : s.email,
                description: s.displayText || s.description,
            })),
        ],
        [senders.data]
    );

    const allTemplates = templates.data ?? [];
    const selectedTemplate = allTemplates.find((t) => t.id === value.templateId);
    const templateMissing = !!value.templateId && templates.isSuccess && !selectedTemplate;
    const templateLacksCode = !!selectedTemplate && !hasOtpPlaceholder(selectedTemplate.content);
    const hasAnyCodeTemplate = allTemplates.some((t) => hasOtpPlaceholder(t.content));

    const createStarterTemplate = async () => {
        setCreating(true);
        try {
            const taken = new Set(allTemplates.map((t) => t.name));
            let name = STARTER_VERIFICATION_EMAIL.name;
            for (let i = 2; taken.has(name); i++) name = `${STARTER_VERIFICATION_EMAIL.name} ${i}`;
            const created = await createMessageTemplate({
                name,
                type: 'EMAIL',
                subject: STARTER_VERIFICATION_EMAIL.subject,
                content: STARTER_VERIFICATION_EMAIL.content,
                variables: ['otp', 'institute_name', 'fullName'],
                templateType: 'transactional',
            });
            await queryClient.invalidateQueries({ queryKey: EMAIL_TEMPLATES_KEY });
            onChange({ templateId: created.id });
            toast.success('Verification email template created. You can edit its wording any time.');
        } catch {
            toast.error('Could not create the template. Please try again.');
        } finally {
            setCreating(false);
        }
    };

    return (
        <>
            <section className="flex flex-col gap-2">
                <SectionLabel>Send from</SectionLabel>
                {senders.isLoading ? (
                    <Skeleton className="h-10 w-full" />
                ) : (
                    <SearchableSelect
                        options={senderOptions}
                        value={value.emailType || STANDARD}
                        onChange={(next) => onChange({ emailType: next === STANDARD ? '' : next })}
                        placeholder="Choose a sender"
                        emptyText="No senders found"
                        modal
                    />
                )}
                {senders.isError && (
                    <Hint tone="warning">
                        Couldn’t load your email senders, so the standard sender will be used.
                    </Hint>
                )}
                <MyButton
                    type="button"
                    buttonType="text"
                    scale="small"
                    className="w-fit"
                    onClick={() => openInNewTab('/settings?selectedTab=notification')}
                >
                    Manage email senders <ArrowSquareOut size={14} />
                </MyButton>
            </section>

            <section className="flex flex-col gap-2">
                <SectionLabel>Email template</SectionLabel>
                <div className="flex flex-col gap-2 sm:flex-row sm:items-center">
                    <div className="min-w-0 flex-1">
                        <TemplateSearchableSelect
                            options={toTemplateOptions(allTemplates, 'id')}
                            value={value.templateId || STANDARD}
                            onChange={(next) =>
                                onChange({ templateId: next === STANDARD ? '' : next })
                            }
                            noneOption={{ value: STANDARD, label: 'Standard verification email' }}
                            placeholder="Choose a template"
                            emptyText="No email templates yet"
                            loading={templates.isLoading}
                            modal
                        />
                    </div>
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="medium"
                        layoutVariant="icon"
                        aria-label="Refresh templates"
                        onClick={() => templates.refetch()}
                    >
                        <ArrowsClockwise size={16} />
                    </MyButton>
                </div>

                <div className="flex flex-wrap gap-2">
                    {selectedTemplate && (
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="small"
                            onClick={() => openInNewTab(`/templates/edit/${selectedTemplate.id}`)}
                        >
                            Edit this template <ArrowSquareOut size={14} />
                        </MyButton>
                    )}
                    {!hasAnyCodeTemplate && templates.isSuccess && (
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="small"
                            disable={creating}
                            onClick={createStarterTemplate}
                        >
                            <Plus size={14} /> {creating ? 'Creating…' : 'Create a verification email template'}
                        </MyButton>
                    )}
                </div>

                {templates.isError && (
                    <Hint tone="warning">
                        Couldn’t load your templates, so the standard verification email will be
                        sent.
                    </Hint>
                )}
                {templateMissing && (
                    <Hint tone="warning">
                        The template picked earlier no longer exists, so the standard verification
                        email will be sent. Pick another one or keep the standard email.
                    </Hint>
                )}
                {templateLacksCode && (
                    <Hint tone="warning">
                        This template doesn’t show the code anywhere, so the standard verification
                        email will be sent instead. Edit it and type {'{{otp}}'} where the code
                        should appear.
                    </Hint>
                )}
                <Hint>
                    In your own template, {'{{otp}}'} becomes the code, {'{{fullName}}'} the lead’s full name
                    and {'{{institute_name}}'} your institute’s name.
                </Hint>
            </section>

            <section className="flex flex-col gap-2">
                <SectionLabel>Preview</SectionLabel>
                {selectedTemplate && !templateLacksCode ? (
                    <EmailPreviewFrame
                        subject={fillEmailPreview(
                            selectedTemplate.subject || 'Your verification code',
                            instituteName,
                            SAMPLE_CODE
                        )}
                        html={fillEmailPreview(selectedTemplate.content, instituteName, SAMPLE_CODE)}
                    />
                ) : (
                    <StandardEmailPreview instituteName={instituteName} />
                )}
            </section>
        </>
    );
};

const EmailPreviewFrame = ({ subject, html }: { subject: string; html: string }) => (
    <div className="overflow-hidden rounded-lg border border-neutral-200">
        <div className="border-b border-neutral-200 bg-neutral-50 px-3 py-2 text-caption text-neutral-600">
            <span className="font-semibold text-neutral-700">Subject:</span> {subject}
        </div>
        <iframe
            title="Email preview"
            srcDoc={html}
            sandbox=""
            className="h-80 w-full bg-white"
        />
    </div>
);

/** What the built-in verification email looks like, with this institute's name. */
const StandardEmailPreview = ({ instituteName }: { instituteName: string }) => (
    <div className="overflow-hidden rounded-lg border border-neutral-200">
        <div className="border-b border-neutral-200 bg-neutral-50 px-3 py-2 text-caption text-neutral-600">
            <span className="font-semibold text-neutral-700">Subject:</span> Your One-Time Password
            (OTP) for {instituteName} Access | {SAMPLE_CODE}
        </div>
        <div className="flex flex-col items-center gap-3 bg-white p-6 text-center">
            <span className="text-subtitle font-semibold text-neutral-800">{instituteName}</span>
            <span className="text-body text-neutral-600">
                Use this code to confirm your email address
            </span>
            <span className="rounded-lg bg-primary-50 px-6 py-3 text-h2 font-bold tracking-widest text-primary-600">
                {SAMPLE_CODE}
            </span>
            <span className="text-caption text-neutral-500">
                Sent with your institute’s logo and colours. The code expires in 10 minutes.
            </span>
        </div>
    </div>
);

// ── Phone (WhatsApp) ────────────────────────────────────────────────────────

/** The one account codes go from, shown as a fixed line when there is nothing to choose. */
const SenderLine = ({ label }: { label: string }) => (
    <div className="flex h-10 items-center gap-2 rounded-md border border-neutral-200 bg-neutral-50 px-3 text-body text-neutral-700">
        <ChatCircleText size={16} className="text-neutral-500" />
        {label}
    </div>
);

const USABLE_PROVIDERS = ['META', 'WATI'] as const;
type UsableProvider = (typeof USABLE_PROVIDERS)[number];
const PROVIDER_LABEL: Record<UsableProvider, string> = { META: 'Meta', WATI: 'WATI' };

const PhoneSettings = ({
    value,
    onChange,
}: {
    value: PhoneVerificationSetting;
    onChange: (patch: Partial<PhoneVerificationSetting>) => void;
}) => {
    const { instituteDetails } = useInstituteDetailsStore();
    const instituteId = instituteDetails?.id ?? '';

    const status = useQuery({
        queryKey: ['contact-verification', 'whatsapp-status', instituteId],
        queryFn: getWhatsAppProviderStatus,
        enabled: !!instituteId,
        staleTime: 5 * 60 * 1000,
        retry: false,
    });
    // Every WhatsApp account the institute has linked that can send a code, active one
    // first. Only provider names leave this query; the response also carries credentials.
    // "Configured" is read the way the WhatsApp settings screen reads it: the Lombok
    // `isConfigured` field is serialised as `configured`, so non-empty credentials are
    // the reliable signal.
    const { accounts, activeProvider } = useMemo(() => {
        const active = (status.data?.activeProvider ?? '').toUpperCase();
        const linked = USABLE_PROVIDERS.filter((name) => {
            const provider = status.data?.providers?.find((p) => p.name?.toUpperCase() === name);
            if (!provider) return false;
            const hasCredentials = Object.values(provider.credentials ?? {}).some(
                (v) => typeof v === 'string' && v.trim() !== ''
            );
            return (
                provider.isConfigured ||
                (provider as { configured?: boolean }).configured ||
                hasCredentials
            );
        });
        const ordered = [...linked].sort((a, b) => Number(b === active) - Number(a === active));
        return { accounts: ordered, activeProvider: active };
    }, [status.data]);
    const statusUnknown = status.isError;
    // The institute's own WhatsApp is always used when it has one; Vacademy's only when not.
    const usesInstitute = accounts.length > 0 || statusUnknown;
    const sendingAccount: UsableProvider | undefined = accounts.includes(
        value.provider as UsableProvider
    )
        ? (value.provider as UsableProvider)
        : accounts[0];

    const templates = useQuery({
        queryKey: ['contact-verification', 'whatsapp-templates', instituteId],
        queryFn: () => listTemplates(instituteId),
        enabled: !!instituteId && usesInstitute,
        staleTime: 60 * 1000,
    });
    const approved = useMemo(
        () =>
            (templates.data ?? []).filter(
                (t) =>
                    t.status === 'APPROVED' &&
                    (!t.channelType || t.channelType === 'WHATSAPP')
            ),
        [templates.data]
    );
    const selected = approved.find(
        (t) =>
            t.name === value.templateName &&
            (!value.languageCode || t.language === value.languageCode)
    );
    const templateGone = !!value.templateName && templates.isSuccess && !selected;

    const pickTemplate = (id: string) => {
        if (id === STANDARD) {
            onChange({ templateName: '', languageCode: '', bodyVariableCount: 1, hasCodeButton: false });
            return;
        }
        const template = approved.find((t) => t.id === id);
        if (!template) return;
        onChange({
            templateName: template.name,
            languageCode: template.language,
            bodyVariableCount: countWhatsAppBodyVariables(template.bodyText),
            hasCodeButton: whatsAppTemplateHasCodeButton(template.buttons),
        });
    };

    const accountLabel = (name: UsableProvider) => `Your WhatsApp (${PROVIDER_LABEL[name]})`;
    const accountOptions = accounts.map((name) => ({
        value: name,
        label: accountLabel(name),
        description:
            name === activeProvider ? 'Your default account for WhatsApp messages' : undefined,
    }));

    return (
        <>
            <section className="flex flex-col gap-2">
                <SectionLabel>Send from</SectionLabel>
                {status.isLoading ? (
                    <Skeleton className="h-10 w-full" />
                ) : accounts.length > 1 ? (
                    <SearchableSelect
                        options={accountOptions}
                        value={sendingAccount ?? ''}
                        onChange={(next) =>
                            onChange({
                                sender: 'INSTITUTE',
                                provider: next === 'META' || next === 'WATI' ? next : '',
                            })
                        }
                        placeholder="Choose a WhatsApp account"
                        modal
                    />
                ) : (
                    <SenderLine
                        label={
                            sendingAccount
                                ? accountLabel(sendingAccount)
                                : statusUnknown
                                  ? 'Your institute’s WhatsApp'
                                  : 'Vacademy’s WhatsApp'
                        }
                    />
                )}
                {!status.isLoading && accounts.length === 0 && !statusUnknown && (
                    <Hint tone="warning">
                        Your own WhatsApp isn’t set up yet, so codes are sent from Vacademy’s
                        WhatsApp. Link your WhatsApp to send them from your own number.
                    </Hint>
                )}
                {statusUnknown && (
                    <Hint>
                        Codes go from your institute’s WhatsApp when one is linked, and from
                        Vacademy’s WhatsApp when it isn’t.
                    </Hint>
                )}
                <MyButton
                    type="button"
                    buttonType="text"
                    scale="small"
                    className="w-fit"
                    onClick={() => openInNewTab('/settings?selectedTab=whatsapp')}
                >
                    {accounts.length > 0 ? 'WhatsApp settings' : 'Link your WhatsApp'}{' '}
                    <ArrowSquareOut size={14} />
                </MyButton>
            </section>

            {usesInstitute && (
                <section className="flex flex-col gap-2">
                    <SectionLabel>WhatsApp template</SectionLabel>
                    <div className="flex flex-col gap-2 sm:flex-row sm:items-center">
                        <div className="min-w-0 flex-1">
                            <TemplateSearchableSelect
                                options={toTemplateOptions(approved, 'id')}
                                value={selected?.id ?? STANDARD}
                                onChange={pickTemplate}
                                noneOption={{
                                    value: STANDARD,
                                    label: 'Your standard OTP template',
                                }}
                                placeholder="Choose a template"
                                emptyText="No approved WhatsApp templates"
                                loading={templates.isLoading}
                                modal
                            />
                        </div>
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="medium"
                            layoutVariant="icon"
                            aria-label="Refresh templates"
                            onClick={() => templates.refetch()}
                        >
                            <ArrowsClockwise size={16} />
                        </MyButton>
                    </div>
                    <MyButton
                        type="button"
                        buttonType="text"
                        scale="small"
                        className="w-fit"
                        onClick={() => openInNewTab('/communication/whatsapp-templates')}
                    >
                        Manage WhatsApp templates <ArrowSquareOut size={14} />
                    </MyButton>
                    {templateGone && (
                        <Hint tone="warning">
                            The template picked earlier is no longer approved, so your standard OTP
                            template will be used. Pick another one to change that.
                        </Hint>
                    )}
                    {selected && countWhatsAppBodyVariables(selected.bodyText) > 1 && (
                        <Hint tone="warning">
                            This template has more than one blank to fill. Every blank will show the
                            code, so pick a template made for verification codes.
                        </Hint>
                    )}
                    {!selected && (
                        <Hint>
                            Uses the OTP template set up for your institute. If none is set up, the
                            code goes from Vacademy’s WhatsApp so the lead still gets it.
                        </Hint>
                    )}
                </section>
            )}

            <section className="flex flex-col gap-2">
                <SectionLabel>Preview</SectionLabel>
                <div className="rounded-lg bg-neutral-100 p-4">
                    <div className="max-w-xs">
                        <WhatsAppTemplatePreview
                            template={usesInstitute && selected ? selected : VACADEMY_WHATSAPP_PREVIEW}
                            values={codeValues(
                                usesInstitute && selected ? selected : VACADEMY_WHATSAPP_PREVIEW
                            )}
                        />
                    </div>
                </div>
                {usesInstitute && !selected && (
                    <span className="text-caption text-neutral-500">
                        Shown: the message used when the code comes from Vacademy’s WhatsApp. Your
                        standard OTP template’s own wording is used when it is set up.
                    </span>
                )}
            </section>
        </>
    );
};

/** Every placeholder in the body shows the sample code, as it will on the phone. */
const codeValues = (template: Pick<WhatsAppTemplateDTO, 'bodyText' | 'bodyVariableNames'>) => {
    const values: Record<string, string> = {};
    for (const match of (template.bodyText ?? '').matchAll(/\{\{\s*([^}]+?)\s*\}\}/g)) {
        if (match[1]) values[match[1]] = SAMPLE_CODE;
    }
    for (const name of template.bodyVariableNames ?? []) values[name] = SAMPLE_CODE;
    return values;
};

export default ContactVerificationCard;
