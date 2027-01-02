import { sanitizeContentHtml } from '@/lib/sanitize-content-html';
import { useState, useEffect, useMemo, useCallback } from 'react';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import {
    Dialog,
    DialogContent,
    DialogDescription,
    DialogHeader,
    DialogTitle,
} from '@/components/ui/dialog';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { WhatsAppSenderLine } from '@/components/messaging/WhatsAppSenderLine';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { Textarea } from '@/components/ui/textarea';
import {
    getEmailConfigurations,
    type EmailConfiguration,
} from '@/services/email-configuration-service';
import { Tabs, TabsList, TabsTrigger, TabsContent } from '@/components/ui/tabs';
import {
    ChatCircleDots,
    EnvelopeSimple,
    Bell,
    WarningCircle,
    CaretRight,
    CircleNotch,
    PaperPlaneTilt,
    CheckCircle,
    XCircle,
    type Icon,
} from '@phosphor-icons/react';
import {
    sendAudienceMessage,
    type SendAudienceMessageRequest,
    type SendAudienceMessageResponse,
} from '../../-services/send-audience-message';
import {
    listTemplates,
    type WhatsAppTemplateDTO,
} from '@/routes/communication/whatsapp-templates/-services/template-api';
import {
    getMessageTemplates,
    getMessageTemplate,
} from '@/services/message-template-service';
import type { MessageTemplate } from '@/types/message-template-types';
import {
    TemplateSearchableSelect,
    toTemplateOptions,
} from '@/components/templates/TemplateSearchableSelect';
import { toast } from 'sonner';
import { useGetCampaignById } from '../../-hooks/useGetCampaignById';
import { parseCustomFieldsFromJson } from '../../-utils/lead-bulk-import-utils';
import { fetchCampaignLeads } from '../../-services/get-campaign-users';
import { EmailCostEstimate } from '@/components/common/email-billing/EmailCostEstimate';
import { INSUFFICIENT_EMAIL_CREDITS_MESSAGE } from '@/services/unified-send-service';
import { Steps, stepStates } from '@/components/design-system/steps';
import { ChoiceCard } from '@/components/design-system/choice-card';
import { MyButton } from '@/components/design-system/button';
import { cn } from '@/lib/utils';

// ---------------------------------------------------------------------------
// Types
// ---------------------------------------------------------------------------

interface SendMessageDialogProps {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    campaignId: string;
    campaignName: string;
    instituteId: string;
    customFields: Array<{ id: string; fieldName: string; fieldKey: string }>;
    leadCount: number;
    /**
     * audience_response ids ticked in the lead table. When non-empty the send goes to
     * exactly these leads; empty/omitted keeps the original whole-audience blast.
     */
    selectedResponseIds?: string[];
    /**
     * Leads picked across SEVERAL lists (Recent Leads). Each list gets its own send — the
     * backend only sends to a list's own leads — and the results are added up. When set,
     * `campaignId` / `selectedResponseIds` are ignored.
     */
    sendGroups?: Array<{ audienceId: string; responseIds: string[] }>;
    /** Opens straight on this channel's content step (step 1 is still reachable via Back). */
    initialChannel?: Channel;
}

// ---------------------------------------------------------------------------
// Constants
// ---------------------------------------------------------------------------

function buildSystemFields(t: TFunction) {
    return [
        { value: 'system:full_name', label: t('systemFields.fullName') },
        { value: 'system:email', label: t('systemFields.email') },
        { value: 'system:mobile_number', label: t('systemFields.mobileNumber') },
        { value: 'system:city', label: t('systemFields.city') },
        { value: 'system:region', label: t('systemFields.region') },
        { value: 'system:campaign_name', label: t('systemFields.campaignName') },
        { value: 'system:submitted_at', label: t('systemFields.submittedAt') },
        { value: 'system:source_type', label: t('systemFields.sourceType') },
    ];
}

type Channel = 'WHATSAPP' | 'EMAIL' | 'PUSH' | 'SYSTEM_ALERT';

function buildChannels(
    t: TFunction
): { value: Channel; label: string; description: string; icon: Icon }[] {
    return [
        {
            value: 'WHATSAPP',
            label: t('channels.whatsapp.label'),
            description: t('channels.whatsapp.description'),
            icon: ChatCircleDots,
        },
        {
            value: 'EMAIL',
            label: t('channels.email.label'),
            description: t('channels.email.description'),
            icon: EnvelopeSimple,
        },
        {
            value: 'PUSH',
            label: t('channels.push.label'),
            description: t('channels.push.description'),
            icon: Bell,
        },
        {
            value: 'SYSTEM_ALERT',
            label: t('channels.systemAlert.label'),
            description: t('channels.systemAlert.description'),
            icon: WarningCircle,
        },
    ];
}

function buildStepTitles(t: TFunction): string[] {
    return [
        t('stepTitles.selectChannel'),
        t('stepTitles.composeContent'),
        t('stepTitles.mapVariables'),
        t('stepTitles.reviewSend'),
    ];
}

// Known backend communication-send statuses, mapped to translated labels. Falls back to the
// raw value for any status the backend introduces later, so nothing silently disappears.
function getStatusLabel(t: TFunction, status: string): string {
    const known: Record<string, string> = {
        SUCCESS: t('review.statusValues.success'),
        FAILED: t('review.statusValues.failed'),
        INSUFFICIENT_CREDITS: 'Not sent — no credits',
    };
    return known[status] ?? status;
}

// ---------------------------------------------------------------------------
// Helpers
// ---------------------------------------------------------------------------

function extractPlaceholders(text: string): string[] {
    const matches = text.match(/\{\{(\w+)\}\}/g);
    if (!matches) return [];
    const unique = [...new Set(matches.map((m) => m.replace(/\{\{|\}\}/g, '')))];
    return unique;
}

/**
 * One send per list, one after another, with the counts added up. A list whose leads
 * all lack the channel's contact (the backend refuses that list) counts as skipped, and
 * any other refused list counts as failed, so the rest still go out. A credit refusal
 * stops the run: every later list would be refused the same way.
 */
async function sendToEachList(
    groups: Array<{ audienceId: string; responseIds: string[] }>,
    base: SendAudienceMessageRequest
): Promise<SendAudienceMessageResponse> {
    const total: SendAudienceMessageResponse = {
        communication_id: '',
        recipient_count: 0,
        accepted: 0,
        failed: 0,
        skipped: 0,
        status: 'SUCCESS',
    };
    const batchIds: string[] = [];
    let firstError: unknown = null;
    for (const group of groups) {
        if (group.responseIds.length === 0) continue;
        try {
            const res = await sendAudienceMessage(group.audienceId, {
                ...base,
                response_ids: group.responseIds,
            });
            if (res.status === 'INSUFFICIENT_CREDITS') {
                total.status = 'INSUFFICIENT_CREDITS';
                break;
            }
            total.communication_id ||= res.communication_id;
            if ((res.accepted ?? 0) > 0) total.status = res.status;
            total.recipient_count += res.recipient_count ?? 0;
            total.accepted += res.accepted ?? 0;
            total.failed += res.failed ?? 0;
            total.skipped = (total.skipped ?? 0) + (res.skipped ?? 0);
            if (res.batch_id) batchIds.push(res.batch_id);
        } catch (err) {
            const message = (err as { message?: string })?.message ?? '';
            total.recipient_count += group.responseIds.length;
            if (/required contact info/i.test(message)) {
                total.skipped = (total.skipped ?? 0) + group.responseIds.length;
            } else {
                total.failed += group.responseIds.length;
                firstError ??= err;
            }
        }
    }
    // Nothing went out and a list errored: surface it like a single-list failure.
    if (total.accepted === 0 && firstError && total.status !== 'INSUFFICIENT_CREDITS') {
        throw firstError;
    }
    if (total.status !== 'INSUFFICIENT_CREDITS' && total.accepted === 0) total.status = 'FAILED';
    if (batchIds.length > 0) total.batch_id = batchIds.join(', ');
    return total;
}

// ---------------------------------------------------------------------------
// Component
// ---------------------------------------------------------------------------

export function SendMessageDialog({
    open,
    onOpenChange,
    campaignId,
    campaignName,
    instituteId,
    customFields: customFieldsProp,
    leadCount,
    selectedResponseIds,
    sendGroups,
    initialChannel,
}: SendMessageDialogProps) {
    const { t } = useTranslation('audienceManagerSendMessageDialog');
    const CHANNELS = useMemo(() => buildChannels(t), [t]);
    const SYSTEM_FIELDS = useMemo(() => buildSystemFields(t), [t]);
    const STEP_TITLES = useMemo(() => buildStepTitles(t), [t]);

    // Fetch campaign details to get custom fields when not provided via props
    const needsFieldFetch = customFieldsProp.length === 0;
    const { data: fetchedCampaign } = useGetCampaignById({
        instituteId,
        audienceId: campaignId,
        enabled: open && needsFieldFetch && !!campaignId,
    });

    const fetchedFields = useMemo(() => {
        if (!fetchedCampaign?.institute_custom_fields) return [];
        return parseCustomFieldsFromJson(JSON.stringify(fetchedCampaign.institute_custom_fields));
    }, [fetchedCampaign]);

    const customFields = customFieldsProp.length > 0 ? customFieldsProp : fetchedFields;

    // Step
    const [step, setStep] = useState(1);

    // Channel
    const [channel, setChannel] = useState<Channel | ''>('');

    // WhatsApp state
    const [templates, setTemplates] = useState<WhatsAppTemplateDTO[]>([]);
    const [selectedTemplate, setSelectedTemplate] = useState<WhatsAppTemplateDTO | null>(null);
    const [languageCode, setLanguageCode] = useState('en');
    const [loadingTemplates, setLoadingTemplates] = useState(false);
    // Media URL for templates whose header is IMAGE/VIDEO/DOCUMENT. Meta requires the
    // header component on every send — omitting it fails every recipient in the blast.
    const [headerMediaUrl, setHeaderMediaUrl] = useState('');

    // Email state
    const [subject, setSubject] = useState('');
    const [body, setBody] = useState('');
    // The institute's configured senders. The type code is what the backend resolves
    // EMAIL_SETTING.data.<type> by, so the dropdown must offer the real codes — a
    // hardcoded list silently fell back to the default sender whenever it didn't match
    // (e.g. a marketing address saved as MARKETING_EMAIL).
    const [emailSenders, setEmailSenders] = useState<EmailConfiguration[]>([]);
    const [emailType, setEmailType] = useState('UTILITY_EMAIL');
    const [emailTemplates, setEmailTemplates] = useState<MessageTemplate[]>([]);
    const [loadingEmailTemplates, setLoadingEmailTemplates] = useState(false);
    const [selectedEmailTemplateId, setSelectedEmailTemplateId] = useState<string>('custom');
    const [loadingTemplateContent, setLoadingTemplateContent] = useState(false);
    const [emailBodyView, setEmailBodyView] = useState<'preview' | 'edit'>('edit');

    // Push / System Alert state
    const [pushTitle, setPushTitle] = useState('');
    const [pushBody, setPushBody] = useState('');

    // Variable mapping
    const [variableMapping, setVariableMapping] = useState<Record<string, string>>({});

    // Send state
    const [isSending, setIsSending] = useState(false);
    // The WhatsApp number to send from; empty sends from the default.
    const [waSender, setWaSender] = useState('');
    const [sendResult, setSendResult] = useState<SendAudienceMessageResponse | null>(null);
    // False when the email cost estimate says the institute cannot pay for this send.
    const [emailAllowed, setEmailAllowed] = useState(true);

    // Resolved recipient count: prefer the prop (may already be known from the lead table view),
    // else fetch a 1-row page from the leads endpoint to read totalElements.
    const [resolvedLeadCount, setResolvedLeadCount] = useState<number | null>(
        leadCount > 0 ? leadCount : null
    );

    // A ticked selection wins over the audience total everywhere: the payload, the review
    // screen and the send button. Previously the dialog ignored the selection entirely and
    // every send was a whole-audience blast.
    const isMultiList = (sendGroups?.length ?? 0) > 0;
    const multiListCount = useMemo(
        () => (sendGroups ?? []).reduce((sum, g) => sum + g.responseIds.length, 0),
        [sendGroups]
    );
    const hasSelection = isMultiList || (selectedResponseIds?.length ?? 0) > 0;
    const selectionCount = isMultiList ? multiListCount : selectedResponseIds?.length ?? 0;
    // Recipient count actually being sent to (null = unknown, "all members").
    const targetCount = hasSelection ? selectionCount : resolvedLeadCount;

    // -----------------------------------------------------------------------
    // Reset on close
    // -----------------------------------------------------------------------
    useEffect(() => {
        if (!open) {
            setStep(1);
            setChannel('');
            setTemplates([]);
            setSelectedTemplate(null);
            setLanguageCode('en');
            setHeaderMediaUrl('');
            setLoadingTemplates(false);
            setSubject('');
            setBody('');
            setEmailType('UTILITY_EMAIL');
            setEmailTemplates([]);
            setLoadingEmailTemplates(false);
            setSelectedEmailTemplateId('custom');
            setLoadingTemplateContent(false);
            setEmailBodyView('edit');
            setPushTitle('');
            setPushBody('');
            setVariableMapping({});
            setIsSending(false);
            setSendResult(null);
            setResolvedLeadCount(leadCount > 0 ? leadCount : null);
        }
    }, [open, leadCount]);

    // Opened from a channel-specific button (e.g. "Send WhatsApp"): skip the channel picker.
    useEffect(() => {
        if (open && initialChannel) {
            setChannel(initialChannel);
            setStep(2);
        }
    }, [open, initialChannel]);

    // -----------------------------------------------------------------------
    // Resolve actual lead count when caller didn't pass one.
    // -----------------------------------------------------------------------
    useEffect(() => {
        if (!open) return;
        if (leadCount > 0 || isMultiList || !campaignId) return;
        let cancelled = false;
        fetchCampaignLeads({ audience_id: campaignId, page: 0, size: 1 })
            .then((res) => {
                if (!cancelled) setResolvedLeadCount(res.totalElements ?? 0);
            })
            .catch(() => {
                /* leave as null; UI falls back to "all members" */
            });
        return () => {
            cancelled = true;
        };
    }, [open, campaignId, leadCount, isMultiList]);

    // -----------------------------------------------------------------------
    // Fetch WA templates when channel is WHATSAPP
    // -----------------------------------------------------------------------
    useEffect(() => {
        if (channel !== 'WHATSAPP') return;
        let cancelled = false;
        setLoadingTemplates(true);
        listTemplates(instituteId, undefined, waSender || undefined)
            .then((data) => {
                if (!cancelled) setTemplates(data);
            })
            .catch(() => {
                if (!cancelled) toast.error(t('toasts.loadWhatsappTemplatesFailed'));
            })
            .finally(() => {
                if (!cancelled) setLoadingTemplates(false);
            });
        return () => {
            cancelled = true;
        };
    }, [channel, instituteId, waSender]);

    // -----------------------------------------------------------------------
    // Fetch the institute's configured email senders when channel is EMAIL
    // -----------------------------------------------------------------------
    useEffect(() => {
        if (channel !== 'EMAIL') return;
        let cancelled = false;
        getEmailConfigurations()
            .then((result) => {
                if (cancelled) return;
                // A non-list answer threw inside the state update below and took the page down.
                const configs = Array.isArray(result) ? result : [];
                setEmailSenders(configs);
                // Keep the current pick if it still exists, else use the first sender.
                setEmailType((prev) =>
                    configs.some((c) => c.type === prev) ? prev : configs[0]?.type ?? prev
                );
            })
            .catch(() => {
                // Non-fatal: the select falls back to the default sender below.
                if (!cancelled) setEmailSenders([]);
            });
        return () => {
            cancelled = true;
        };
    }, [channel]);

    // -----------------------------------------------------------------------
    // Fetch saved email templates when channel is EMAIL
    // -----------------------------------------------------------------------
    useEffect(() => {
        if (channel !== 'EMAIL') return;
        let cancelled = false;
        setLoadingEmailTemplates(true);
        // Pull a generous page so the dropdown shows everything the institute has.
        getMessageTemplates('EMAIL', 0, 100)
            .then((res) => {
                if (!cancelled) setEmailTemplates(res.templates);
            })
            .catch(() => {
                if (!cancelled) toast.error(t('toasts.loadEmailTemplatesFailed'));
            })
            .finally(() => {
                if (!cancelled) setLoadingEmailTemplates(false);
            });
        return () => {
            cancelled = true;
        };
    }, [channel]);

    // -----------------------------------------------------------------------
    // Apply selected email template (load full content -> prefill subject + body)
    // -----------------------------------------------------------------------
    const handleEmailTemplateSelect = useCallback(async (templateId: string) => {
        setSelectedEmailTemplateId(templateId);
        // Reset variable mapping since placeholders will change.
        setVariableMapping({});

        if (templateId === 'custom') {
            setSubject('');
            setBody('');
            setEmailBodyView('edit');
            return;
        }

        setLoadingTemplateContent(true);
        try {
            const full = await getMessageTemplate(templateId);
            setSubject(full.subject ?? '');
            setBody(full.content ?? '');
            // Default to rendered preview when a saved template loads.
            setEmailBodyView('preview');
        } catch {
            toast.error(t('toasts.loadTemplateContentFailed'));
        } finally {
            setLoadingTemplateContent(false);
        }
    }, []);

    // -----------------------------------------------------------------------
    // Derived: approved templates
    // -----------------------------------------------------------------------
    const approvedTemplates = useMemo(
        () => templates.filter((tpl) => tpl.status === 'APPROVED'),
        [templates]
    );

    // -----------------------------------------------------------------------
    // Derived: variables to map
    // -----------------------------------------------------------------------
    const variableKeys = useMemo<string[]>(() => {
        if (channel === 'WHATSAPP' && selectedTemplate) {
            if (
                selectedTemplate.bodyVariableNames &&
                selectedTemplate.bodyVariableNames.length > 0
            ) {
                return selectedTemplate.bodyVariableNames;
            }
            return extractPlaceholders(selectedTemplate.bodyText ?? '');
        }
        if (channel === 'EMAIL') {
            const combined = `${subject} ${body}`;
            return extractPlaceholders(combined);
        }
        if (channel === 'PUSH' || channel === 'SYSTEM_ALERT') {
            const combined = `${pushTitle} ${pushBody}`;
            return extractPlaceholders(combined);
        }
        return [];
    }, [channel, selectedTemplate, subject, body, pushTitle, pushBody]);

    // -----------------------------------------------------------------------
    // Mapping options (system + custom)
    // -----------------------------------------------------------------------
    const mappingOptions = useMemo(() => {
        // A lead form usually repeats built-in fields (Full Name, Email, City). Same label twice reads
        // as one field listed twice, so the form's copy says where it comes from.
        const systemLabels = new Set(SYSTEM_FIELDS.map((f) => f.label.trim().toLowerCase()));
        const custom = customFields.map((f) => ({
            value: `custom:${f.id}`,
            label: systemLabels.has((f.fieldName ?? '').trim().toLowerCase())
                ? t('variableMapping.formFieldOption', { name: f.fieldName })
                : f.fieldName,
        }));
        return [...SYSTEM_FIELDS, ...custom];
    }, [customFields, SYSTEM_FIELDS, t]);

    /**
     * Lowercased media header kind when the selected template carries an
     * IMAGE/VIDEO/DOCUMENT header, else null. TEXT/NONE headers need no media.
     * Declared before canProceed/handleSend, which both read it.
     */
    const waHeaderKind = useMemo<'image' | 'video' | 'document' | null>(() => {
        if (channel !== 'WHATSAPP') return null;
        const raw = selectedTemplate?.headerType?.toUpperCase();
        if (raw === 'IMAGE') return 'image';
        if (raw === 'VIDEO') return 'video';
        if (raw === 'DOCUMENT') return 'document';
        return null;
    }, [channel, selectedTemplate]);

    // -----------------------------------------------------------------------
    // Can proceed to next step?
    // -----------------------------------------------------------------------
    const canProceed = useMemo(() => {
        switch (step) {
            case 1:
                return channel !== '';
            case 2:
                if (channel === 'WHATSAPP') return selectedTemplate !== null;
                if (channel === 'EMAIL') return subject.trim() !== '' && body.trim() !== '';
                if (channel === 'PUSH' || channel === 'SYSTEM_ALERT')
                    return pushTitle.trim() !== '' && pushBody.trim() !== '';
                return false;
            case 3:
                // A media-header template without its media is rejected for every
                // recipient, so block the blast here rather than fail at send time.
                if (waHeaderKind && headerMediaUrl.trim() === '') return false;
                // Mapping is optional, but if the user picked "Static value…" for a row
                // they must enter a non-empty value (sending `static:` would resolve to
                // an empty string and break WhatsApp template sends).
                return !Object.values(variableMapping).some((v) => v === 'static:');
            default:
                return false;
        }
    }, [
        step,
        channel,
        selectedTemplate,
        subject,
        body,
        pushTitle,
        pushBody,
        variableMapping,
        waHeaderKind,
        headerMediaUrl,
    ]);

    // -----------------------------------------------------------------------
    // Handlers
    // -----------------------------------------------------------------------
    const handleNext = useCallback(() => {
        if (step < 4) setStep((s) => s + 1);
    }, [step]);

    const handleBack = useCallback(() => {
        if (step > 1) setStep((s) => s - 1);
    }, [step]);

    const handleMappingChange = useCallback((varKey: string, fieldValue: string) => {
        setVariableMapping((prev) => ({ ...prev, [varKey]: fieldValue }));
    }, []);

    const handleTemplateSelect = useCallback(
        (templateName: string) => {
            const tmpl = approvedTemplates.find((tpl) => tpl.name === templateName) ?? null;
            setSelectedTemplate(tmpl);
            if (tmpl?.language) setLanguageCode(tmpl.language);
            // Pre-fill with the media approved alongside the template; still editable.
            setHeaderMediaUrl(tmpl?.headerSampleUrl ?? '');
        },
        [approvedTemplates]
    );

    const handleSend = useCallback(async () => {
        if (!channel) return;
        setIsSending(true);
        try {
            // Drop entries where the user picked "Static value…" but didn't type anything —
            // WhatsApp Cloud API rejects templates with empty body variables.
            const cleanedMapping = Object.fromEntries(
                Object.entries(variableMapping).filter(
                    ([, value]) => value !== '' && value !== 'static:'
                )
            );

            const payload: SendAudienceMessageRequest = {
                institute_id: instituteId,
                channel: channel as SendAudienceMessageRequest['channel'],
                variable_mapping:
                    Object.keys(cleanedMapping).length > 0 ? cleanedMapping : undefined,
                // Only the ticked rows when there is a selection; omitted = whole audience.
                response_ids: hasSelection ? selectedResponseIds : undefined,
            };

            if (channel === 'WHATSAPP' && selectedTemplate) {
                payload.template_name = selectedTemplate.name;
                if (waSender) payload.whatsapp_sender = waSender;
                payload.language_code = languageCode;
                // Meta rejects every recipient of a media-header template that arrives
                // without its header component, so always thread it through.
                if (waHeaderKind && headerMediaUrl.trim()) {
                    payload.header_url = headerMediaUrl.trim();
                    payload.header_type = waHeaderKind;
                }
            }
            if (channel === 'EMAIL') {
                payload.subject = subject;
                payload.body = body;
                payload.email_type = emailType;
            }
            if (channel === 'PUSH' || channel === 'SYSTEM_ALERT') {
                payload.subject = pushTitle;
                payload.body = pushBody;
            }

            const result = isMultiList
                ? await sendToEachList(sendGroups ?? [], payload)
                : await sendAudienceMessage(campaignId, payload);
            setSendResult(result);
            // Same reasoning as the learner bulk send: a partially failed batch reported as
            // "sent successfully" is how recipients get silently missed. "Accepted" is also the
            // honest word — the provider took it, delivery is confirmed separately.
            const failedCount = result.failed ?? 0;
            const acceptedCount = result.accepted ?? 0;
            const totalCount = result.recipient_count ?? acceptedCount + failedCount;
            if (result.status === 'INSUFFICIENT_CREDITS') {
                // Refused whole: nothing went out.
                toast.error(INSUFFICIENT_EMAIL_CREDITS_MESSAGE, { duration: 8000 });
            } else if (acceptedCount === 0) {
                toast.error(t('toasts.noneSent'));
            } else if (failedCount > 0) {
                toast.warning(
                    t('toasts.partialSuccess', {
                        accepted: acceptedCount,
                        total: totalCount,
                        failed: failedCount,
                    }),
                    { duration: 8000 }
                );
            } else {
                toast.success(t('toasts.sendSuccess', { count: acceptedCount }));
            }
        } catch (err: any) {
            toast.error(err?.message ?? t('toasts.sendFailed'));
        } finally {
            setIsSending(false);
        }
    }, [
        channel,
        instituteId,
        variableMapping,
        selectedTemplate,
        languageCode,
        waHeaderKind,
        headerMediaUrl,
        subject,
        body,
        emailType,
        pushTitle,
        pushBody,
        campaignId,
        hasSelection,
        selectedResponseIds,
        isMultiList,
        sendGroups,
    ]);

    // -----------------------------------------------------------------------
    // Channel icon helper
    // -----------------------------------------------------------------------
    const channelMeta = CHANNELS.find((c) => c.value === channel);

    // -----------------------------------------------------------------------
    // Render helpers
    // -----------------------------------------------------------------------

    // Step 1 ------------------------------------------------------------------
    const handleChannelPick = (value: Channel) => {
        setChannel(value);
        // Skip the redundant "Next" click — channel choice is final on click.
        setStep(2);
    };

    const renderChannelSelection = () => (
        <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
            {CHANNELS.map((ch) => (
                <ChoiceCard
                    key={ch.value}
                    title={ch.label}
                    description={ch.description}
                    icon={ch.icon}
                    selected={channel === ch.value}
                    onSelect={() => handleChannelPick(ch.value)}
                />
            ))}
        </div>
    );

    // Step 2 ------------------------------------------------------------------
    const renderContent = () => {
        if (channel === 'WHATSAPP') {
            return (
                <div className="space-y-4">
                    <WhatsAppSenderLine value={waSender} onChange={setWaSender} />
                    <div className="space-y-2">
                        <Label>{t('whatsappStep.templateLabel')}</Label>
                        {loadingTemplates ? (
                            <div className="flex items-center gap-2 text-sm text-neutral-600">
                                <CircleNotch className="h-4 w-4 animate-spin" />
                                {t('whatsappStep.loadingTemplates')}
                            </div>
                        ) : (
                            <TemplateSearchableSelect
                                options={toTemplateOptions(approvedTemplates)}
                                value={selectedTemplate?.name ?? ''}
                                onChange={handleTemplateSelect}
                                placeholder={t('whatsappStep.selectPlaceholder')}
                                emptyText={t('whatsappStep.emptyText')}
                                portal={false}
                            />
                        )}
                    </div>

                    <div className="space-y-2">
                        <Label>{t('whatsappStep.languageCodeLabel')}</Label>
                        <Input
                            value={languageCode}
                            onChange={(e) => setLanguageCode(e.target.value)}
                            placeholder="en"
                            className="w-32"
                        />
                    </div>

                    {selectedTemplate && (
                        <div className="space-y-2">
                            <Label>{t('whatsappStep.templatePreviewLabel')}</Label>
                            <div className="rounded-lg bg-neutral-50 p-4 text-sm whitespace-pre-wrap">
                                {selectedTemplate.bodyText}
                            </div>
                        </div>
                    )}
                </div>
            );
        }

        if (channel === 'EMAIL') {
            return (
                <div className="space-y-4">
                    <div className="space-y-2">
                        <Label>{t('emailStep.templateLabel')}</Label>
                        {loadingEmailTemplates ? (
                            <div className="flex items-center gap-2 text-sm text-neutral-600">
                                <CircleNotch className="h-4 w-4 animate-spin" />
                                {t('emailStep.loadingTemplates')}
                            </div>
                        ) : (
                            <TemplateSearchableSelect
                                options={toTemplateOptions(emailTemplates, 'id')}
                                value={selectedEmailTemplateId}
                                onChange={handleEmailTemplateSelect}
                                placeholder={t('emailStep.selectPlaceholder')}
                                emptyText={t('emailStep.emptyText')}
                                noneOption={{
                                    value: 'custom',
                                    label: t('emailStep.customOption'),
                                }}
                                disabled={loadingTemplateContent}
                                portal={false}
                            />
                        )}
                        {loadingTemplateContent && (
                            <div className="flex items-center gap-2 text-xs text-neutral-600">
                                <CircleNotch className="h-3 w-3 animate-spin" />
                                {t('emailStep.loadingTemplateContent')}
                            </div>
                        )}
                    </div>
                    <div className="space-y-2">
                        <Label>{t('emailStep.emailTypeLabel')}</Label>
                        <Select value={emailType} onValueChange={setEmailType}>
                            <SelectTrigger aria-label={t('emailStep.emailTypeLabel')} className="w-80">
                                <SelectValue />
                            </SelectTrigger>
                            <SelectContent>
                                {emailSenders.length > 0 ? (
                                    emailSenders.map((c) => (
                                        <SelectItem key={c.type} value={c.type}>
                                            {c.name} ({c.email})
                                        </SelectItem>
                                    ))
                                ) : (
                                    <>
                                        <SelectItem value="UTILITY_EMAIL">
                                            {t('emailStep.utilityEmail')}
                                        </SelectItem>
                                        <SelectItem value="PROMOTIONAL_EMAIL">
                                            {t('emailStep.promotionalEmail')}
                                        </SelectItem>
                                    </>
                                )}
                            </SelectContent>
                        </Select>
                        <p className="text-xs text-neutral-600">
                            {t('emailStep.emailTypeHint')}
                        </p>
                    </div>
                    <div className="space-y-2">
                        <Label>{t('emailStep.subjectLabel')}</Label>
                        <Input
                            value={subject}
                            onChange={(e) => setSubject(e.target.value)}
                            placeholder={t('emailStep.subjectPlaceholder')}
                        />
                    </div>
                    <div className="space-y-2">
                        <div className="flex items-center justify-between">
                            <Label>{t('emailStep.bodyLabel')}</Label>
                        </div>
                        <Tabs
                            value={emailBodyView}
                            onValueChange={(v) => setEmailBodyView(v as 'preview' | 'edit')}
                            className="w-full"
                        >
                            <TabsList className="grid w-fit grid-cols-2">
                                <TabsTrigger value="preview">{t('emailStep.previewTab')}</TabsTrigger>
                                <TabsTrigger value="edit">{t('emailStep.editTab')}</TabsTrigger>
                            </TabsList>
                            <TabsContent value="preview" className="mt-2">
                                {body.trim() ? (
                                    <div
                                        className="min-h-64 max-h-96 overflow-auto rounded-md border bg-white p-4 text-sm text-neutral-900"
                                        dangerouslySetInnerHTML={{ __html: sanitizeContentHtml(body) }}
                                    />
                                ) : (
                                    <div className="flex min-h-64 items-center justify-center rounded-md border bg-neutral-50 text-sm text-neutral-600">
                                        {t('emailStep.previewEmptyState')}
                                    </div>
                                )}
                            </TabsContent>
                            <TabsContent value="edit" className="mt-2">
                                <Textarea
                                    value={body}
                                    onChange={(e) => setBody(e.target.value)}
                                    placeholder={t('emailStep.bodyPlaceholder', {
                                        token: '{{variable}}',
                                    })}
                                    className="min-h-64 font-mono text-sm"
                                />
                            </TabsContent>
                        </Tabs>
                        <p className="text-xs text-neutral-600">
                            {t('emailStep.placeholderHintPrefix')}{' '}
                            <code className="font-mono">{'{{name}}'}</code>{' '}
                            {t('emailStep.placeholderHintSuffix')}
                        </p>
                    </div>
                </div>
            );
        }

        // PUSH or SYSTEM_ALERT
        return (
            <div className="space-y-4">
                <div className="space-y-2">
                    <Label>{t('pushStep.titleLabel')}</Label>
                    <Input
                        value={pushTitle}
                        onChange={(e) => setPushTitle(e.target.value)}
                        placeholder={t('pushStep.titlePlaceholder')}
                    />
                </div>
                <div className="space-y-2">
                    <Label>{t('pushStep.bodyLabel')}</Label>
                    <Textarea
                        value={pushBody}
                        onChange={(e) => setPushBody(e.target.value)}
                        placeholder={t('pushStep.bodyPlaceholder')}
                        className="min-h-32"
                    />
                </div>
            </div>
        );
    };

    // Media header input — shown for any template whose header is IMAGE/VIDEO/DOCUMENT.
    // Required: without it the provider rejects every recipient of the blast.
    const renderHeaderMediaField = () => {
        if (!waHeaderKind) return null;
        const url = headerMediaUrl.trim();
        const kindLabel = t(`headerMedia.kindLabels.${waHeaderKind}`);
        return (
            <div className="mb-4 space-y-2 rounded-lg bg-neutral-50 p-4">
                <Label>
                    {t('headerMedia.label', { kind: kindLabel })}
                    <span className="ms-0.5 text-danger-600">*</span>
                </Label>
                <Input
                    value={headerMediaUrl}
                    onChange={(e) => setHeaderMediaUrl(e.target.value)}
                    placeholder="https://..."
                />
                <p className="text-xs text-neutral-600">
                    {t('headerMedia.hint', { kind: kindLabel })}
                </p>
                {waHeaderKind === 'image' && url && (
                    <img
                        src={url}
                        alt={t('headerMedia.imagePreviewAlt')}
                        className="max-h-40 rounded-md border object-contain"
                    />
                )}
            </div>
        );
    };

    // Step 3 ------------------------------------------------------------------
    const renderVariableMapping = () => {
        if (variableKeys.length === 0) {
            return (
                <div>
                    {renderHeaderMediaField()}
                    <p className="py-6 text-body text-neutral-600">
                        {t('variableMapping.noVariables')}
                    </p>
                </div>
            );
        }

        return (
            <div className="space-y-1">
                {renderHeaderMediaField()}
                <p className="mb-3 text-sm text-neutral-600">
                    {t('variableMapping.mapHint')}
                </p>
                <div className="rounded-md border">
                    <div className="grid grid-cols-2 gap-4 border-b bg-neutral-50 px-4 py-2 text-xs font-semibold text-neutral-600">
                        <span>{t('variableMapping.columnVariable')}</span>
                        <span>{t('variableMapping.columnMappedField')}</span>
                    </div>
                    {variableKeys.map((varKey) => {
                        const currentValue = variableMapping[varKey] ?? '';
                        const isStatic = currentValue.startsWith('static:');
                        const selectValue = isStatic ? '__static__' : currentValue;
                        const staticText = isStatic ? currentValue.substring('static:'.length) : '';

                        return (
                            <div
                                key={varKey}
                                className="grid grid-cols-2 items-center gap-4 border-b px-4 py-2 last:border-b-0"
                            >
                                <span className="rounded bg-neutral-100 px-2 py-1 font-mono text-sm">
                                    {`{{${varKey}}}`}
                                </span>
                                <div className="flex flex-col gap-2">
                                    <Select
                                        value={selectValue}
                                        onValueChange={(val) => {
                                            if (val === '__static__') {
                                                handleMappingChange(varKey, 'static:');
                                            } else {
                                                handleMappingChange(varKey, val);
                                            }
                                        }}
                                    >
                                        <SelectTrigger aria-label={t(
                                                    'variableMapping.selectFieldPlaceholder'
                                                )}>
                                            <SelectValue
                                                placeholder={t(
                                                    'variableMapping.selectFieldPlaceholder'
                                                )}
                                            />
                                        </SelectTrigger>
                                        {/* The full field list is taller than the room in this dialog; keep it scrollable on screen. */}
                                        <SelectContent className="max-h-60">
                                            <SelectItem value="__static__">
                                                {t('variableMapping.staticValueOption')}
                                            </SelectItem>
                                            {mappingOptions.map((opt) => (
                                                <SelectItem key={opt.value} value={opt.value}>
                                                    {opt.label}
                                                </SelectItem>
                                            ))}
                                        </SelectContent>
                                    </Select>
                                    {isStatic && (
                                        <Input
                                            value={staticText}
                                            onChange={(e) =>
                                                handleMappingChange(
                                                    varKey,
                                                    `static:${e.target.value}`
                                                )
                                            }
                                            placeholder={t('variableMapping.staticValuePlaceholder')}
                                        />
                                    )}
                                </div>
                            </div>
                        );
                    })}
                </div>
            </div>
        );
    };

    // Step 4 ------------------------------------------------------------------
    const renderReview = () => {
        if (sendResult) {
            const isSuccess = sendResult.status === 'SUCCESS' || sendResult.accepted > 0;
            return (
                <div className="flex flex-col gap-4 py-2">
                    <div className="flex items-start gap-3">
                        {isSuccess ? (
                            <CheckCircle size={24} className="shrink-0 text-success-600" />
                        ) : (
                            <XCircle size={24} className="shrink-0 text-danger-600" />
                        )}
                        <div>
                            <h3 className="text-title text-neutral-900">
                                {isSuccess ? t('review.messageSent') : t('review.sendCompleted')}
                            </h3>
                            {sendResult.status === 'INSUFFICIENT_CREDITS' && (
                                <p className="text-body text-danger-700">
                                    {INSUFFICIENT_EMAIL_CREDITS_MESSAGE}
                                </p>
                            )}
                            {sendResult.batch_id && (
                                <p className="text-body text-neutral-600">
                                    {t('review.processingNotice', { batchId: sendResult.batch_id })}
                                </p>
                            )}
                        </div>
                    </div>
                    <dl className="divide-y divide-neutral-100 border-y border-neutral-100 text-body">
                        {[
                            {
                                key: 'status',
                                label: t('review.statusLabel'),
                                value: getStatusLabel(t, sendResult.status),
                            },
                            {
                                key: 'recipients',
                                label: t('review.recipientsLabel'),
                                value: sendResult.recipient_count,
                            },
                            {
                                key: 'accepted',
                                label: t('review.acceptedLabel'),
                                value: sendResult.accepted,
                            },
                            {
                                key: 'failed',
                                label: t('review.failedLabel'),
                                value: sendResult.failed,
                                bad: sendResult.failed > 0,
                            },
                            ...((sendResult.skipped ?? 0) > 0
                                ? [
                                      {
                                          key: 'skipped',
                                          label: t('review.skippedLabel'),
                                          value: sendResult.skipped,
                                      },
                                  ]
                                : []),
                        ].map((row) => (
                            <div key={row.key} className="flex justify-between gap-4 py-2">
                                <dt className="text-neutral-600">{row.label}</dt>
                                <dd
                                    className={cn(
                                        'font-medium tabular-nums text-neutral-900',
                                        row.bad && 'text-danger-700'
                                    )}
                                >
                                    {row.value}
                                </dd>
                            </div>
                        ))}
                    </dl>
                    <div className="flex justify-end">
                        <MyButton
                            buttonType="secondary"
                            scale="medium"
                            onClick={() => onOpenChange(false)}
                        >
                            {t('review.close')}
                        </MyButton>
                    </div>
                </div>
            );
        }

        const contentLabel =
            channel === 'WHATSAPP'
                ? selectedTemplate?.name
                : channel === 'EMAIL'
                  ? subject
                  : pushTitle;

        return (
            <div className="space-y-4">
                <dl className="divide-y divide-neutral-100 border-y border-neutral-100 text-body">
                    {[
                        {
                            key: 'channel',
                            label: t('review.channelHeading'),
                            value: channelMeta?.label,
                        },
                        {
                            key: 'content',
                            label:
                                channel === 'WHATSAPP'
                                    ? t('review.whatsappContentLabel')
                                    : t('review.otherContentLabel'),
                            value: contentLabel || t('review.contentFallback'),
                        },
                        {
                            key: 'recipients',
                            label: t('review.recipientsLabel'),
                            value: hasSelection
                                ? t('review.recipientsSelected', { count: selectionCount })
                                : resolvedLeadCount !== null
                                  ? t('review.recipientsAllKnown', { count: resolvedLeadCount })
                                  : t('review.recipientsAllUnknown'),
                        },
                    ].map((row) => (
                        <div key={row.key} className="grid gap-x-4 py-2.5 sm:grid-cols-3">
                            <dt className="text-neutral-600">{row.label}</dt>
                            <dd className="break-words font-medium text-neutral-900 sm:col-span-2">
                                {row.value}
                            </dd>
                        </div>
                    ))}
                    {Object.keys(variableMapping).length > 0 && (
                        <div className="grid gap-x-4 py-2.5 sm:grid-cols-3">
                            <dt className="text-neutral-600">{t('review.variableMappingsLabel')}</dt>
                            <dd className="space-y-1 sm:col-span-2">
                                {Object.entries(variableMapping).map(([varKey, field]) => {
                                    const fieldLabel = field.startsWith('static:')
                                        ? t('review.staticValueLabel', {
                                              value: field.substring('static:'.length),
                                          })
                                        : mappingOptions.find((o) => o.value === field)?.label ??
                                          field;
                                    return (
                                        <div key={varKey} className="flex items-center gap-2">
                                            <span className="rounded bg-neutral-100 px-1.5 py-0.5 font-mono text-caption text-neutral-700">
                                                {`{{${varKey}}}`}
                                            </span>
                                            <CaretRight
                                                size={12}
                                                className="text-neutral-500 rtl:-scale-x-100"
                                            />
                                            <span className="text-neutral-900">{fieldLabel}</span>
                                        </div>
                                    );
                                })}
                            </dd>
                        </div>
                    )}
                </dl>

                {/* A multi-recipient email the institute cannot pay for is refused whole. */}
                <EmailCostEstimate
                    instituteId={instituteId}
                    recipients={targetCount ?? 0}
                    enabled={channel === 'EMAIL' && (targetCount ?? 0) > 1}
                    onAllowedChange={setEmailAllowed}
                />
            </div>
        );
    };

    // -----------------------------------------------------------------------
    // Main render
    // -----------------------------------------------------------------------
    return (
        <Dialog open={open} onOpenChange={onOpenChange}>
            <DialogContent className="w-dialog-md max-h-dialog-tall overflow-y-auto overflow-x-hidden">
                <DialogHeader>
                    <DialogTitle>{t('dialogTitle')}</DialogTitle>
                    <DialogDescription>
                        {hasSelection
                            ? t('dialogDescriptionSelected', { count: selectionCount })
                            : t('dialogDescription', { campaignName })}
                    </DialogDescription>
                </DialogHeader>

                <Steps
                    label={t('dialogTitle')}
                    steps={stepStates(STEP_TITLES.length, step - 1).map((state, i) => ({
                        key: String(i),
                        label: STEP_TITLES[i],
                        state,
                    }))}
                />

                {step === 1 && renderChannelSelection()}
                {step === 2 && renderContent()}
                {step === 3 && renderVariableMapping()}
                {step === 4 && renderReview()}

                {/* Footer navigation (hidden after send result) */}
                {!sendResult && (
                    <div className="flex items-center justify-between gap-2 border-t border-neutral-200 pt-4">
                        {step > 1 ? (
                            <MyButton buttonType="text" scale="medium" onClick={handleBack}>
                                {t('footer.back')}
                            </MyButton>
                        ) : (
                            <span />
                        )}
                        {step < 4 ? (
                            <MyButton
                                buttonType="primary"
                                scale="medium"
                                onClick={handleNext}
                                disable={!canProceed}
                            >
                                {t('footer.next')}
                            </MyButton>
                        ) : (
                            <MyButton
                                buttonType="primary"
                                scale="medium"
                                onClick={handleSend}
                                disable={isSending || (channel === 'EMAIL' && !emailAllowed)}
                            >
                                {isSending ? (
                                    <CircleNotch size={16} className="animate-spin" />
                                ) : (
                                    <PaperPlaneTilt size={16} />
                                )}
                                {isSending
                                    ? t('review.sending')
                                    : targetCount !== null
                                      ? t('review.sendButtonKnown', { count: targetCount })
                                      : t('review.sendButtonUnknown')}
                            </MyButton>
                        )}
                    </div>
                )}
            </DialogContent>
        </Dialog>
    );
}
