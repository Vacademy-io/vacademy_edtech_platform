/**
 * "Generate default" for the WhatsApp half of a payment report: create the report's suggested
 * template in the institute's own WhatsApp templates and send it to Meta for approval, the same
 * two calls the WhatsApp templates screen makes.
 *
 * Meta approves templates by hand (usually within a day), so what comes back may still be
 * PENDING: the automation can be saved right away and its messages start once the template is
 * approved. A template with that name that already exists (any status) is reused, never created
 * twice, and a rejected one is reported rather than quietly resubmitted.
 */
import { listTemplates, createTemplateDraft, submitToMeta } from '@/routes/communication/whatsapp-templates/-services/template-api';
import { PAYMENT_REPORT_VARIABLES, type AutomationRecipe } from './automation-recipes';

export type Suggestion = NonNullable<AutomationRecipe['whatsappSuggestion']>;

export interface DefaultWhatsAppTemplate {
    name: string;
    /** APPROVED, PENDING, REJECTED… as Meta reports it. */
    status: string;
    /** True when this call created it; false when it was already there. */
    created: boolean;
    /** The blanks, in order: ['1', '2', …]. */
    placeholders: string[];
    /** blank → its label ("Team member’s name"), stored as _templateParams. */
    labels: Record<string, string>;
    body: string;
}

const BLANK = /\{\{\s*(\d+)\s*\}\}/g;

/** The blanks a template body declares, in order, as ['1', '2', …]. */
export function bodyPlaceholders(body: string): string[] {
    return Array.from(body.matchAll(BLANK)).map((m) => m[1]!);
}

/** Example value for each blank, in order; Meta rejects a template whose blanks have no example. */
export function sampleValuesFor(suggestion: Suggestion): string[] {
    return suggestion.order.map(
        (key) => PAYMENT_REPORT_VARIABLES.find((v) => v.key === key)?.example ?? 'Sample'
    );
}

export function labelsFor(suggestion: Suggestion): Record<string, string> {
    const out: Record<string, string> = {};
    suggestion.order.forEach((key, i) => {
        out[String(i + 1)] = PAYMENT_REPORT_VARIABLES.find((v) => v.key === key)?.label ?? key;
    });
    return out;
}

export async function ensureDefaultWhatsAppTemplate(
    instituteId: string,
    suggestion: Suggestion
): Promise<DefaultWhatsAppTemplate> {
    const base = {
        name: suggestion.name,
        placeholders: bodyPlaceholders(suggestion.body),
        labels: labelsFor(suggestion),
        body: suggestion.body,
    };

    const existing = (await listTemplates(instituteId, 'WHATSAPP')).find(
        (t) => t.name === suggestion.name
    );
    if (existing) {
        if ((existing.status ?? '').toUpperCase() === 'REJECTED') {
            throw new Error(
                `A template named "${suggestion.name}" was rejected by Meta${
                    existing.rejectionReason ? `: ${existing.rejectionReason}` : ''
                }. Edit it under Communication → WhatsApp templates, or pick another template.`
            );
        }
        return { ...base, status: existing.status ?? 'PENDING', created: false, body: existing.bodyText || base.body };
    }

    const draft = await createTemplateDraft({
        instituteId,
        name: suggestion.name,
        language: 'en',
        category: 'UTILITY',
        headerType: 'NONE',
        bodyText: suggestion.body,
        bodySampleValues: sampleValuesFor(suggestion),
    });
    const submitted = draft.id ? await submitToMeta(draft.id) : draft;
    return { ...base, status: submitted.status ?? 'PENDING', created: true };
}
