/**
 * The WhatsApp half of a payment report: pick an approved template, say what fills each of its
 * placeholders, and see the message before it is used. WhatsApp templates are approved by Meta by
 * hand, so when there is none yet the panel shows the suggested wording to create one with.
 */
import { useQuery } from '@tanstack/react-query';
import { useNavigate } from '@tanstack/react-router';
import { toast } from 'sonner';
import { Label } from '@/components/ui/label';
import { MyButton } from '@/components/design-system/button';
import { whatsappTemplateParamSpec } from '@/components/shared/leads/lead-template-variables';
import { getWhatsAppProviderStatus } from '@/services/whatsapp-provider-service';
import {
    fetchWhatsAppTemplates,
    whatsappTemplateParamKeys,
    type TemplateItem,
} from '@/services/workflow-service';
import {
    PAYMENT_REPORT_VARIABLES,
    type AutomationRecipe,
} from '@/routes/settings/-components/Automations/automation-recipes';
import { previewMessage } from '@/routes/settings/-components/Automations/payment-report-whatsapp';

/** The institute's approved WhatsApp templates; only fetched once someone is ticked for WhatsApp. */
export function useApprovedWhatsAppTemplates(instituteId: string, enabled: boolean) {
    return useQuery({
        queryKey: ['payment-report-whatsapp-templates', instituteId],
        queryFn: () => fetchWhatsAppTemplates(instituteId, { approvedOnly: true }),
        enabled: enabled && !!instituteId,
        staleTime: 60 * 1000,
    });
}

/** Placeholders (in order) and their labels for a template; both empty when it has none. */
export function templatePlaceholders(template: TemplateItem | undefined): {
    keys: string[];
    labels: Record<string, string>;
} {
    return {
        keys: whatsappTemplateParamKeys(template),
        labels: whatsappTemplateParamSpec(template),
    };
}

interface Props {
    suggestion: NonNullable<AutomationRecipe['whatsappSuggestion']>;
    templates: TemplateItem[];
    loading: boolean;
    onRefresh: () => void;
    templateName: string;
    onTemplateChange: (name: string) => void;
    /** placeholder → variable key (the effective mapping, defaults included) */
    mapping: Record<string, string>;
    onMappingChange: (placeholder: string, variableKey: string) => void;
    /** Creates the suggested template and submits it to Meta (see payment-report-whatsapp-default). */
    onGenerate: () => void;
    generating: boolean;
}

const SELECT_CLASS = 'rounded-md border border-neutral-300 bg-white px-2 py-1.5 text-sm shadow-sm';

export function PaymentReportWhatsApp({
    suggestion,
    templates,
    loading,
    onRefresh,
    templateName,
    onTemplateChange,
    mapping,
    onMappingChange,
    onGenerate,
    generating,
}: Props) {
    const template = templates.find((t) => t.name === templateName);
    const { keys } = templatePlaceholders(template);
    const unmapped = keys.filter((k) => !mapping[k]);
    // The suggested template is "there" once the list holds it, approved or still waiting.
    const hasDefault = templates.some((t) => t.name === suggestion.name);
    const waitingForMeta = !!template && (template.status ?? '').toUpperCase() !== 'APPROVED';

    const copySuggestion = async () => {
        try {
            await navigator.clipboard.writeText(suggestion.body);
            toast.success('Template text copied.');
        } catch {
            toast.error('Could not copy. Select the text and copy it.');
        }
    };

    return (
        <div className="flex flex-col gap-2 rounded-lg border border-neutral-200 p-3">
            <div className="flex flex-wrap items-center justify-between gap-2">
                <Label className="text-xs font-medium text-neutral-700">WhatsApp message</Label>
                {!loading && !hasDefault && (
                    <MyButton
                        buttonType="secondary"
                        scale="small"
                        onClick={onGenerate}
                        disable={generating}
                    >
                        {generating ? 'Creating…' : 'Generate default template'}
                    </MyButton>
                )}
            </div>

            {loading ? (
                <p className="text-caption text-neutral-500">Loading your WhatsApp templates…</p>
            ) : templates.length === 0 ? (
                <p className="text-caption text-warning-700">
                    You have no approved WhatsApp template yet.
                </p>
            ) : (
                <select
                    className={SELECT_CLASS}
                    value={templateName}
                    onChange={(e) => onTemplateChange(e.target.value)}
                >
                    <option value="">Choose a template…</option>
                    {templates.map((t) => (
                        <option key={t.id} value={t.name}>
                            {t.name}
                        </option>
                    ))}
                </select>
            )}

            {waitingForMeta && (
                <p className="rounded-md bg-warning-50 p-2 text-2xs text-warning-700">
                    This template is waiting for Meta’s approval (usually within a day). You can
                    save the automation now; WhatsApp messages start going out once it is
                    approved.
                </p>
            )}

            {template && (
                <div className="flex flex-col gap-2">
                    {keys.length > 0 && (
                        <div className="flex flex-col gap-1">
                            <span className="text-2xs font-medium text-neutral-600">
                                What goes in each blank
                            </span>
                            {keys.map((k) => (
                                <div key={k} className="flex flex-wrap items-center gap-2 text-sm">
                                    <span className="w-10 text-neutral-600">{`{{${k}}}`}</span>
                                    <select
                                        className={`${SELECT_CLASS} max-w-xs`}
                                        value={mapping[k] ?? ''}
                                        onChange={(e) => onMappingChange(k, e.target.value)}
                                    >
                                        <option value="">Choose…</option>
                                        {PAYMENT_REPORT_VARIABLES.map((v) => (
                                            <option key={v.key} value={v.key}>
                                                {v.label}
                                            </option>
                                        ))}
                                    </select>
                                </div>
                            ))}
                        </div>
                    )}
                    <div className="rounded-md bg-neutral-50 p-2">
                        <span className="text-2xs font-medium text-neutral-600">Preview</span>
                        <p className="mt-0.5 whitespace-pre-wrap text-caption text-neutral-700">
                            {previewMessage(template.content, mapping) || template.name}
                        </p>
                    </div>
                    {unmapped.length > 0 && (
                        <p className="text-2xs text-danger-600">
                            Choose what goes in {unmapped.map((k) => `{{${k}}}`).join(', ')} first.
                        </p>
                    )}
                </div>
            )}

            <details className="text-2xs text-neutral-500" open={!loading && templates.length === 0}>
                <summary className="cursor-pointer font-medium text-neutral-600">
                    Need a template? Suggested wording
                </summary>
                <div className="mt-1.5 flex flex-col gap-1.5">
                    <p>
                        Create it as <span className="font-medium">{suggestion.name}</span>
                        , category Utility, under Communication → WhatsApp templates. Meta approves
                        it (usually within a day), then press Refresh here.
                    </p>
                    <p className="whitespace-pre-wrap rounded-md bg-neutral-50 p-2 text-caption text-neutral-700">
                        {suggestion.body}
                    </p>
                    <p>
                        Blanks, in order:{' '}
                        {suggestion.order
                            .map((key, i) => {
                                const v = PAYMENT_REPORT_VARIABLES.find((x) => x.key === key);
                                return `{{${i + 1}}} ${v?.label ?? key}`;
                            })
                            .join(' · ')}
                    </p>
                    <div className="flex gap-2">
                        <MyButton
                            buttonType="secondary"
                            scale="small"
                            onClick={() => void copySuggestion()}
                        >
                            Copy text
                        </MyButton>
                        <MyButton buttonType="secondary" scale="small" onClick={onRefresh}>
                            Refresh templates
                        </MyButton>
                    </div>
                </div>
            </details>
        </div>
    );
}

export type WhatsAppConnection = 'loading' | 'connected' | 'missing' | 'unknown';

/**
 * Is a WhatsApp provider connected for this institute? 'unknown' (the status call failed) is
 * treated as usable by the caller: not being able to check must not block the feature.
 */
export function useWhatsAppConnection(enabled: boolean): WhatsAppConnection {
    const { data, isLoading, isError } = useQuery({
        queryKey: ['whatsapp-provider-status'],
        queryFn: getWhatsAppProviderStatus,
        enabled,
        staleTime: 60 * 1000,
    });
    if (isLoading) return 'loading';
    if (isError || !data) return 'unknown';
    const connected = (data.providers ?? []).some(
        (p) => (p.isConfigured || p.configured) && (p.isActive || p.name === data.activeProvider)
    );
    return connected ? 'connected' : 'missing';
}

/**
 * Shown instead of the WhatsApp choices while no provider is connected: what to do first, in
 * order, and the wording to register the template with once it is.
 */
export function WhatsAppNotConnected({
    suggestion,
    onNavigate,
}: {
    suggestion: NonNullable<AutomationRecipe['whatsappSuggestion']>;
    /** Called before leaving, so the dialog can close. */
    onNavigate: () => void;
}) {
    const navigate = useNavigate();
    const go = (to: '/settings' | '/communication/whatsapp-templates') => {
        onNavigate();
        if (to === '/settings') void navigate({ to, search: { selectedTab: 'whatsapp' } });
        else void navigate({ to });
    };
    const copy = async () => {
        try {
            await navigator.clipboard.writeText(suggestion.body);
            toast.success('Template text copied.');
        } catch {
            toast.error('Could not copy. Select the text and copy it.');
        }
    };

    return (
        <div className="flex flex-col gap-2 rounded-lg border border-warning-200 bg-warning-50 p-3">
            <p className="text-subtitle font-semibold text-warning-700">
                WhatsApp is not connected yet
            </p>
            <ol className="list-decimal space-y-1.5 pl-5 text-caption text-neutral-700">
                <li>
                    Connect your WhatsApp provider.{' '}
                    <button
                        type="button"
                        className="font-semibold text-primary-600 hover:text-primary-700"
                        onClick={() => go('/settings')}
                    >
                        Open WhatsApp settings
                    </button>
                </li>
                <li>
                    Register a message template in the format below and wait for Meta’s approval
                    (usually within a day).{' '}
                    <button
                        type="button"
                        className="font-semibold text-primary-600 hover:text-primary-700"
                        onClick={() => go('/communication/whatsapp-templates')}
                    >
                        Open WhatsApp templates
                    </button>
                </li>
                <li>Come back here and tick WhatsApp for the people who should get it.</li>
            </ol>
            <details className="text-2xs text-neutral-600">
                <summary className="cursor-pointer font-medium">Suggested template format</summary>
                <div className="mt-1.5 flex flex-col gap-1.5">
                    <p>
                        Name <span className="font-medium">{suggestion.name}</span>, category
                        Utility.
                    </p>
                    <p className="whitespace-pre-wrap rounded-md bg-white p-2 text-caption text-neutral-700">
                        {suggestion.body}
                    </p>
                    <p>
                        Blanks, in order:{' '}
                        {suggestion.order
                            .map((key, i) => {
                                const v = PAYMENT_REPORT_VARIABLES.find((x) => x.key === key);
                                return `{{${i + 1}}} ${v?.label ?? key}`;
                            })
                            .join(' · ')}
                    </p>
                    <div>
                        <MyButton buttonType="secondary" scale="small" onClick={() => void copy()}>
                            Copy text
                        </MyButton>
                    </div>
                    <p>The format is a suggestion: any template works, you choose what fills each blank.</p>
                </div>
            </details>
        </div>
    );
}
