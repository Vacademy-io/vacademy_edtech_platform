import { useEffect, useMemo, useRef, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import {
    ChalkboardTeacher,
    EnvelopeSimple,
    Eye,
    FilePdf,
    Sparkle,
    UsersThree,
    WhatsappLogo,
} from '@phosphor-icons/react';
import { MyDialog } from '@/components/design-system/dialog';
import { MyButton } from '@/components/design-system/button';
import { EmailTemplatePreview } from '@/components/messaging/EmailTemplatePreview';
import { Checkbox } from '@/components/ui/checkbox';
import { Switch } from '@/components/ui/switch';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import {
    TemplateSearchableSelect,
    toTemplateOptions,
} from '@/components/templates/TemplateSearchableSelect';
import { listTemplates } from '@/routes/communication/whatsapp-templates/-services/template-api';
import { getMessageTemplatesByType } from '@/services/message-template-service';
import { getInstituteId } from '@/constants/helper';
import { getEmailConfigurations } from '@/services/email-configuration-service';
import {
    getChannelMappings,
    getWhatsAppProviderStatus,
    type ChannelMapping,
} from '@/services/whatsapp-provider-service';
import { LearnerAiStatusCard } from '@/routes/manage-students/students-list/-components/students-list/student-side-view/student-reports/LearnerAiReport';
import { ReportSectionPicker } from '@/routes/manage-students/students-list/-components/students-list/student-side-view/student-reports/report-pages';
import { cn } from '@/lib/utils';
import {
    BATCH_AI_SECTIONS,
    BATCH_AI_SECTION_META,
    BATCH_REPORT_SECTIONS,
    BATCH_REPORT_SECTION_META,
    downloadBatchReportPdf,
    fetchBatchReportAiStatus,
    fetchBatchReportPreview,
    getBatchReportTemplateQuery,
    runBatchReportAi,
    sendBatchReport,
    type BatchAiSection,
    type BatchReportAudience,
    type BatchReportChannel,
    type BatchReportSection,
    type BatchSummaryRequest,
} from '@/services/batch-summary-report';

const DEFAULT_EMAIL = '__default__';
const DEFAULT_SENDER = 'UTILITY_EMAIL';

/** The AI analysis of one report: reused when it was already run, started only by {@code run}. */
const useBatchReportAi = (request: BatchSummaryRequest | null, enabled: boolean) => {
    const queryClient = useQueryClient();
    const queryKey = ['BATCH_REPORT_AI', request];
    const status = useQuery({
        queryKey,
        queryFn: () => fetchBatchReportAiStatus(request as BatchSummaryRequest),
        enabled: enabled && !!request,
        refetchInterval: (query) => (query.state.data?.status === 'PROCESSING' ? 5000 : false),
    });
    const start = useMutation({
        mutationFn: () => runBatchReportAi(request as BatchSummaryRequest),
        onSuccess: (data) => queryClient.setQueryData(queryKey, data),
    });
    const state = status.data?.status;
    const offer = status.data?.earlier;
    const [chosen, setChosen] = useState<{ id: string; generatedAt: string } | null>(null);
    useEffect(() => {
        if (!enabled) setChosen(null);
    }, [enabled]);
    // An analysis for these very dates always wins over the earlier one.
    const usesEarlier = !!chosen && !!offer && chosen.id === offer.id;
    return {
        status:
            start.isPending || state === 'PROCESSING'
                ? ('RUNNING' as const)
                : usesEarlier
                  ? ('READY' as const)
                : start.isError || status.isError || state === 'FAILED'
                  ? ('FAILED' as const)
                  : state === 'COMPLETED'
                    ? ('READY' as const)
                    : state === 'NONE'
                      ? ('NONE' as const)
                      : ('LOADING' as const),
        generatedAt: (usesEarlier ? chosen?.generatedAt : status.data?.generated_at) ?? undefined,
        run: () => start.mutate(),
        earlierId: usesEarlier ? chosen?.id : undefined,
        earlier:
            offer && !usesEarlier
                ? {
                      id: offer.id,
                      generatedAt: offer.generated_at,
                      start: offer.start_date,
                      end: offer.end_date,
                  }
                : null,
        pickEarlier: () => {
            if (offer) setChosen({ id: offer.id, generatedAt: offer.generated_at });
        },
    };
};

/** Who the message comes from: the institute email senders, or the one active WhatsApp number. */
const useReportSenders = (channel: BatchReportChannel, enabled: boolean) => {
    const emails = useQuery({
        queryKey: ['EMAIL_CONFIGURATIONS', getInstituteId()],
        queryFn: getEmailConfigurations,
        enabled: enabled && channel === 'EMAIL',
        staleTime: 5 * 60_000,
    });
    const whatsApp = useQuery({
        queryKey: ['WHATSAPP_ACTIVE_SENDER', getInstituteId()],
        queryFn: async () => {
            const [status, mappings] = await Promise.all([
                getWhatsAppProviderStatus(),
                getChannelMappings().catch((): ChannelMapping[] => []),
            ]);
            const credentials: Record<string, string> =
                status.providers.find((p) => p.name === status.activeProvider)?.credentials ?? {};
            const channelId =
                credentials.phoneNumberId ?? credentials.phone_number_id ?? credentials.whatsappNumber;
            const number =
                mappings.find((m) => m.channelId === channelId)?.displayChannelNumber ??
                credentials.whatsappNumber;
            return { provider: status.activeProvider, number };
        },
        enabled: enabled && channel === 'WHATSAPP',
        staleTime: 5 * 60_000,
    });
    return { emails: emails.data ?? [], emailsLoaded: emails.isSuccess, whatsApp: whatsApp.data };
};

/**
 * Generate a batch report from the institute's template (Settings → Batch reports). The
 * sections start from the template and can be adjusted for this one report; the preview is
 * the exact HTML the PDF and the emails are made from.
 */
export function GenerateBatchReportDialog({
    request,
    disabled,
}: {
    request: BatchSummaryRequest | null;
    disabled?: boolean;
}) {
    const [open, setOpen] = useState(false);
    const [sections, setSections] = useState<BatchReportSection[]>([]);
    const [html, setHtml] = useState<string | null>(null);
    const [busy, setBusy] = useState<'preview' | 'pdf' | BatchReportAudience | null>(null);
    const [confirm, setConfirm] = useState<BatchReportAudience | null>(null);
    const [channel, setChannel] = useState<BatchReportChannel>('EMAIL');
    const [waTemplate, setWaTemplate] = useState<string | undefined>(undefined);
    const [emailTemplate, setEmailTemplate] = useState<string>(DEFAULT_EMAIL);
    const [emailType, setEmailType] = useState(DEFAULT_SENDER);
    const [aiOn, setAiOn] = useState(true);
    const [aiSections, setAiSections] = useState<BatchAiSection[]>([...BATCH_AI_SECTIONS]);
    const ai = useBatchReportAi(request, open && aiOn);
    const aiReady = aiOn && ai.status === 'READY';
    const senders = useReportSenders(channel, open && !!confirm);
    const sender = senders.emails.find((s) => s.type === emailType);
    const template = useQuery({ ...getBatchReportTemplateQuery(), enabled: open });
    const instituteId = getInstituteId();
    const waTemplates = useQuery({
        queryKey: ['WHATSAPP_TEMPLATES', instituteId],
        queryFn: () => listTemplates(instituteId ?? '', 'WHATSAPP'),
        enabled: open && channel === 'WHATSAPP' && !!instituteId,
        staleTime: 5 * 60_000,
    });
    const emailTemplates = useQuery({
        queryKey: ['EMAIL_TEMPLATES', instituteId],
        queryFn: () => getMessageTemplatesByType('EMAIL'),
        enabled: open && !!confirm && channel === 'EMAIL',
        staleTime: 5 * 60_000,
    });
    // Approved WhatsApp templates; those with a document header (where the PDF goes) first.
    const approved = useMemo(
        () =>
            (waTemplates.data ?? [])
                .filter(
                    (t) =>
                        (t.channelType ?? 'WHATSAPP') === 'WHATSAPP' &&
                        (t.status ?? '').toUpperCase() === 'APPROVED'
                )
                .sort(
                    (a, b) =>
                        Number((b.headerType ?? '').toUpperCase() === 'DOCUMENT') -
                        Number((a.headerType ?? '').toUpperCase() === 'DOCUMENT')
                ),
        [waTemplates.data]
    );
    const picked = approved.find((t) => t.name === waTemplate);
    const pickedHasDocument = (picked?.headerType ?? '').toUpperCase() === 'DOCUMENT';

    useEffect(() => {
        if (open && template.data) setSections(template.data.sections);
    }, [open, template.data]);

    useEffect(() => {
        if (!open) {
            setHtml(null);
            setConfirm(null);
            setChannel('EMAIL');
            setWaTemplate(undefined);
            setEmailTemplate(DEFAULT_EMAIL);
            setEmailType(DEFAULT_SENDER);
            setAiOn(true);
            setAiSections([...BATCH_AI_SECTIONS]);
        }
    }, [open]);

    // The AI options open at the top of the section list, which may be scrolled away.
    const aiRef = useRef<HTMLDivElement>(null);
    useEffect(() => {
        if (aiOn) aiRef.current?.scrollIntoView({ block: 'nearest', behavior: 'smooth' });
    }, [aiOn]);
    // A preview made before the AI part changed no longer matches the report.
    useEffect(() => setHtml(null), [aiReady, aiSections]);

    const body = (): BatchSummaryRequest | null =>
        request
            ? {
                  ...request,
                  sections,
                  ...(aiReady && aiSections.length > 0 ? { ai_sections: aiSections } : {}),
                  ...(aiReady && ai.earlierId ? { ai_id: ai.earlierId } : {}),
              }
            : null;

    const toggle = (key: BatchReportSection) => {
        setHtml(null);
        setSections((prev) =>
            prev.includes(key)
                ? prev.filter((k) => k !== key)
                : BATCH_REPORT_SECTIONS.filter((k) => k === key || prev.includes(k))
        );
    };

    const preview = async () => {
        const b = body();
        if (!b) return;
        setBusy('preview');
        try {
            setHtml(await fetchBatchReportPreview(b));
        } catch {
            toast.error('Could not build the preview');
        } finally {
            setBusy(null);
        }
    };

    const pdf = async () => {
        const b = body();
        if (!b) return;
        setBusy('pdf');
        try {
            const blob = await downloadBatchReportPdf(b);
            const url = URL.createObjectURL(blob);
            const a = document.createElement('a');
            a.href = url;
            a.download = `batch-report-${b.start_date}-to-${b.end_date}.pdf`;
            a.click();
            URL.revokeObjectURL(url);
        } catch {
            toast.error('Could not create the PDF');
        } finally {
            setBusy(null);
        }
    };

    const send = async (audience: BatchReportAudience) => {
        const b = body();
        if (!b) return;
        setBusy(audience);
        try {
            const result = await sendBatchReport({
                ...b,
                audience,
                channel,
                ...(channel === 'WHATSAPP' && picked
                    ? { template_name: picked.name, language_code: picked.language || 'en' }
                    : {}),
                ...(channel === 'EMAIL' && emailTemplate !== DEFAULT_EMAIL
                    ? { email_template_id: emailTemplate }
                    : {}),
                ...(channel === 'EMAIL' ? { email_type: emailType } : {}),
            });
            const who = audience === 'TEACHERS' ? 'teacher' : 'parent';
            if (result.sent > 0) {
                toast.success(`${result.queued ? 'Sending' : 'Sent'} to ${result.sent} ${who}${result.sent === 1 ? '' : 's'}`, {
                    description: result.notes?.join(' ') || undefined,
                });
            } else {
                toast.warning('Nothing was sent', {
                    description: result.notes?.join(' ') || undefined,
                });
            }
            setConfirm(null);
        } catch {
            toast.error('Sending failed. Only admins can send reports.');
        } finally {
            setBusy(null);
        }
    };

    const noSections = sections.length === 0;
    // Sending goes to one batch's teachers or parents, so it needs a batch.
    const canSend = !!request?.package_session_id;

    return (
        <MyDialog
            open={open}
            onOpenChange={setOpen}
            trigger={<MyButton disabled={disabled || !request}>Generate report</MyButton>}
            heading="Generate batch report"
            dialogWidth="w-full max-w-[960px]"
            content={
                template.isLoading ? (
                    <DashboardLoader />
                ) : (
                    <div className="flex flex-col gap-4 lg:flex-row">
                        <div className="flex flex-col gap-3 lg:w-72 lg:shrink-0">
                            {aiOn && (
                                <div ref={aiRef} className="flex flex-col gap-4 pb-2">
                                    <LearnerAiStatusCard ai={ai} instituteId={instituteId ?? ''} />
                                    <ReportSectionPicker
                                        title="AI sections"
                                        order={BATCH_AI_SECTIONS}
                                        meta={BATCH_AI_SECTION_META}
                                        selected={aiSections}
                                        onChange={setAiSections}
                                    />
                                </div>
                            )}
                            <div>
                                <p className="text-sm font-semibold text-neutral-700">Sections</p>
                                <p className="text-xs text-neutral-500">
                                    Defaults come from Settings → Batch reports.
                                </p>
                            </div>
                            {BATCH_REPORT_SECTIONS.map((key) => {
                                const meta = BATCH_REPORT_SECTION_META[key];
                                return (
                                    <label
                                        key={key}
                                        className="flex cursor-pointer items-start gap-2"
                                    >
                                        <Checkbox
                                            checked={sections.includes(key)}
                                            onCheckedChange={() => toggle(key)}
                                            className="mt-0.5"
                                        />
                                        <span className="flex flex-col">
                                            <span className="text-sm text-neutral-700">
                                                {meta.label}
                                            </span>
                                            <span className="text-xs text-neutral-500">
                                                {meta.description}
                                            </span>
                                        </span>
                                    </label>
                                );
                            })}
                            <p className="rounded-md bg-neutral-50 p-2 text-xs text-neutral-500">
                                Parents get only their own child&apos;s result plus the sections
                                that name no other learner.
                            </p>
                        </div>
                        <div className="flex min-h-[420px] flex-1 flex-col overflow-hidden rounded-md border border-neutral-200">
                            {busy === 'preview' ? (
                                <DashboardLoader />
                            ) : html ? (
                                <iframe
                                    title="Batch report preview"
                                    srcDoc={html}
                                    sandbox=""
                                    className="h-[520px] w-full bg-white"
                                />
                            ) : (
                                <div className="flex flex-1 flex-col items-center justify-center gap-2 p-6 text-center text-sm text-neutral-500">
                                    <Eye className="size-6" />
                                    Preview the report to see exactly what will be downloaded or
                                    sent.
                                </div>
                            )}
                        </div>
                    </div>
                )
            }
            footer={
                confirm ? (
                    <div className="flex w-full flex-col gap-3">
                        <div className="flex flex-wrap items-center gap-3">
                            <span className="text-sm font-medium text-neutral-700">Send by</span>
                            <div className="flex rounded-lg bg-neutral-100 p-1">
                                {(
                                    [
                                        { key: 'EMAIL', label: 'Email', icon: EnvelopeSimple },
                                        { key: 'WHATSAPP', label: 'WhatsApp', icon: WhatsappLogo },
                                    ] as const
                                ).map(({ key, label, icon: Icon }) => (
                                    <button
                                        key={key}
                                        type="button"
                                        onClick={() => setChannel(key)}
                                        className={cn(
                                            'flex items-center gap-1.5 rounded-md px-3 py-1.5 text-xs font-medium transition-colors',
                                            channel === key
                                                ? 'bg-white text-neutral-800 shadow-sm'
                                                : 'text-neutral-500 hover:text-neutral-700'
                                        )}
                                    >
                                        <Icon className="size-4" />
                                        {label}
                                    </button>
                                ))}
                            </div>
                        </div>
                        {channel === 'EMAIL' && senders.emailsLoaded && (
                            <div className="flex flex-wrap items-center gap-2 text-xs text-neutral-600">
                                <span className="font-medium">From</span>
                                {senders.emails.length > 1 || (senders.emails.length === 1 && !sender) ? (
                                    <select
                                        value={sender ? emailType : ''}
                                        onChange={(e) => setEmailType(e.target.value)}
                                        className="h-8 rounded-md border border-neutral-200 bg-white px-2 text-xs"
                                    >
                                        {!sender && <option value="">Default sender</option>}
                                        {senders.emails.map((s) => (
                                            <option key={s.type} value={s.type}>
                                                {s.name ? `${s.name} (${s.email})` : s.email}
                                            </option>
                                        ))}
                                    </select>
                                ) : (
                                    <span>{sender?.email ?? 'Default sender'}</span>
                                )}
                            </div>
                        )}
                        {channel === 'WHATSAPP' && senders.whatsApp && (
                            <div className="flex flex-wrap items-center gap-2 text-xs text-neutral-600">
                                <span className="font-medium">From</span>
                                <span>
                                    {[senders.whatsApp.number, senders.whatsApp.provider]
                                        .filter(Boolean)
                                        .join(' · ') || 'No WhatsApp account connected'}
                                </span>
                            </div>
                        )}
                        {channel === 'EMAIL' && (
                            <div className="flex flex-col gap-1">
                                <span className="text-xs font-medium text-neutral-600">
                                    Template (the report is attached as a PDF)
                                </span>
                                <TemplateSearchableSelect
                                    options={toTemplateOptions(emailTemplates.data ?? [], 'id')}
                                    value={emailTemplate}
                                    onChange={setEmailTemplate}
                                    loading={emailTemplates.isLoading}
                                    portal={false}
                                    noneOption={{
                                        value: DEFAULT_EMAIL,
                                        label: 'Default report email',
                                    }}
                                    emptyText="No email templates."
                                />
                            </div>
                        )}
                        {channel === 'EMAIL' && emailTemplate !== DEFAULT_EMAIL && (
                            <EmailTemplatePreview
                                subject={
                                    emailTemplates.data?.find((tpl) => tpl.id === emailTemplate)
                                        ?.subject
                                }
                                content={
                                    emailTemplates.data?.find((tpl) => tpl.id === emailTemplate)
                                        ?.content
                                }
                                collapsed
                            />
                        )}
                        {channel === 'WHATSAPP' && picked?.bodyText && (
                            <p className="whitespace-pre-wrap rounded-md bg-neutral-50 px-3 py-2 text-caption text-neutral-700">
                                {picked.bodyText}
                            </p>
                        )}
                        {channel === 'WHATSAPP' && (
                            <div className="flex flex-col gap-1">
                                <span className="text-xs font-medium text-neutral-600">
                                    Template (the report goes as a PDF in its document header)
                                </span>
                                <TemplateSearchableSelect
                                    options={toTemplateOptions(approved)}
                                    value={waTemplate}
                                    onChange={setWaTemplate}
                                    loading={waTemplates.isLoading}
                                    portal={false}
                                    placeholder="Pick an approved WhatsApp template"
                                    emptyText="No approved WhatsApp templates."
                                />
                                {picked && !pickedHasDocument && (
                                    <span className="text-xs text-warning-600">
                                        This template has no document header, so WhatsApp will
                                        not show the PDF. Pick one with a document header.
                                    </span>
                                )}
                            </div>
                        )}
                        <div className="flex flex-col gap-2 sm:flex-row sm:items-center sm:justify-between">
                            <p className="text-sm text-neutral-600">
                                {channel === 'WHATSAPP'
                                    ? confirm === 'TEACHERS'
                                        ? 'Send this report on WhatsApp to every teacher assigned to this batch?'
                                        : 'Send each parent their own child’s report on WhatsApp? Learners without a parent mobile are skipped.'
                                    : confirm === 'TEACHERS'
                                      ? 'Email this report to every teacher assigned to this batch?'
                                      : 'Email each parent their own child’s report? Learners without a parent email are skipped.'}
                                {confirm === 'PARENTS' &&
                                    aiReady &&
                                    ' The AI part comes from each child’s own AI report, where one was run in the AI Analysis tab.'}
                            </p>
                            <div className="flex gap-2">
                                <MyButton
                                    buttonType="secondary"
                                    onClick={() => setConfirm(null)}
                                    disabled={!!busy}
                                >
                                    Cancel
                                </MyButton>
                                <MyButton
                                    onClick={() => send(confirm)}
                                    disabled={
                                        !!busy ||
                                        (channel === 'WHATSAPP' && (!picked || !pickedHasDocument))
                                    }
                                >
                                    {busy === confirm ? 'Sending…' : 'Send now'}
                                </MyButton>
                            </div>
                        </div>
                    </div>
                ) : (
                    <div className="flex w-full flex-wrap items-center justify-end gap-2">
                        {aiOn && !aiReady && (
                            <span className="mr-auto text-xs text-neutral-500">
                                The AI sections are not in the report yet.
                            </span>
                        )}
                        <MyButton
                            buttonType="secondary"
                            onClick={preview}
                            disabled={noSections || !!busy}
                        >
                            <Eye className="size-4" />
                            Preview
                        </MyButton>
                        <label className="flex cursor-pointer items-center gap-2 rounded-lg border border-primary-300 bg-primary-50 px-3 py-2">
                            <Sparkle className="size-5 text-primary-500" weight="fill" />
                            <span className="text-sm font-semibold text-neutral-800">
                                Include AI analysis
                            </span>
                            <Switch checked={aiOn} onCheckedChange={setAiOn} />
                        </label>
                        <MyButton
                            buttonType="secondary"
                            onClick={pdf}
                            disabled={noSections || !!busy}
                        >
                            <FilePdf className="size-4" />
                            {busy === 'pdf' ? 'Preparing…' : 'Download PDF'}
                        </MyButton>
                        <MyButton
                            buttonType="secondary"
                            onClick={() => setConfirm('TEACHERS')}
                            disabled={noSections || !canSend || !!busy}
                            title={canSend ? undefined : 'Pick one batch to send'}
                        >
                            <ChalkboardTeacher className="size-4" />
                            Send to teachers
                        </MyButton>
                        <MyButton
                            onClick={() => setConfirm('PARENTS')}
                            disabled={noSections || !canSend || !!busy}
                            title={canSend ? undefined : 'Pick one batch to send'}
                        >
                            <UsersThree className="size-4" />
                            Send to parents
                        </MyButton>
                    </div>
                )
            }
        />
    );
}
