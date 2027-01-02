/**
 * Mapping a WhatsApp template's placeholders to the values of a payment report.
 *
 * Meta counts a template's placeholders exactly, and a wrong guess puts wrong text in front of a
 * real person — so every placeholder is filled from an explicit choice. The choices start from
 * the report's suggested template (its variables arrive in a known order), stay visible and
 * editable, and the automation is only built once every placeholder has one.
 */
import { PAYMENT_REPORT_VARIABLES } from './automation-recipes';
import type { RecipeWhatsApp } from './buildRecipeWorkflow';

const BY_KEY = new Map(PAYMENT_REPORT_VARIABLES.map((v) => [v.key, v]));

/** Starting pick per placeholder: the n-th placeholder gets the n-th variable of the suggestion. */
export function defaultMapping(placeholders: string[], order: string[]): Record<string, string> {
    const out: Record<string, string> = {};
    placeholders.forEach((key, i) => {
        const pick = order[i];
        if (pick && BY_KEY.has(pick)) out[key] = pick;
    });
    return out;
}

/** True once every placeholder the template declares has a variable. */
export function isFullyMapped(placeholders: string[], mapping: Record<string, string>): boolean {
    return placeholders.every((k) => !!mapping[k] && BY_KEY.has(mapping[k]!));
}

/** The template body with each placeholder replaced by an example of the chosen value. */
export function previewMessage(
    body: string | undefined,
    mapping: Record<string, string>
): string {
    if (!body) return '';
    return body.replace(/\{\{\s*([^}]+?)\s*\}\}/g, (whole, key: string) => {
        const variable = BY_KEY.get(mapping[key] ?? '');
        return variable ? variable.example : whole;
    });
}

/**
 * The WhatsApp half of the recipe form, or null while anything is missing (no template, a
 * placeholder without a value, or nobody ticked).
 */
export function buildWhatsApp(args: {
    templateName: string | undefined;
    placeholders: string[];
    mapping: Record<string, string>;
    /** placeholder → label, from the template (stored as _templateParams). */
    labels?: Record<string, string>;
    userIds: string[];
    roles: string[];
}): RecipeWhatsApp | null {
    if (!args.templateName || args.userIds.length === 0) return null;
    if (!isFullyMapped(args.placeholders, args.mapping)) return null;
    const vars: Record<string, string> = {};
    for (const key of args.placeholders) {
        vars[key] = BY_KEY.get(args.mapping[key]!)!.expr;
    }
    return {
        templateName: args.templateName,
        vars,
        ...(args.labels && Object.keys(args.labels).length > 0 ? { params: args.labels } : {}),
        userIds: args.userIds,
        roles: args.roles,
    };
}
