import type { MetaWhatsAppTemplate } from '@/types/message-template-types';

/** What a template blank can be filled with. Keys mirror the backend's PoolMessageField. */
export const MESSAGE_FIELDS = [
    { key: 'counsellor_name', label: 'Counsellor’s name' },
    { key: 'lead_name', label: 'Lead’s name' },
    { key: 'lead_phone', label: 'Lead’s phone' },
    { key: 'lead_email', label: 'Lead’s email' },
    { key: 'campaign_name', label: 'Campaign' },
    { key: 'pool_name', label: 'Pool name' },
] as const;

const TOKEN = /\{\{([^}]+)\}\}/g;

/** The {{blanks}} of a template's body, in order, each once. */
export function bodyTokens(template: MetaWhatsAppTemplate | undefined): string[] {
    const body = template?.components?.find((c) => c.type === 'BODY')?.text ?? '';
    return Array.from(new Set(Array.from(body.matchAll(TOKEN), (m) => (m[1] ?? '').trim())));
}

/** Only body blanks are filled in, so a template needing anything else would be refused. */
export function isUsableTemplate(template: MetaWhatsAppTemplate): boolean {
    if (template.status !== 'APPROVED') return false;
    return (template.components ?? []).every((c) => {
        if (c.type === 'HEADER') {
            return (!c.format || c.format === 'TEXT') && !c.text?.includes('{{');
        }
        if (c.type === 'BUTTONS') return !c.buttons?.some((b) => b.url?.includes('{{'));
        return true;
    });
}

/** Pre-fill for a named blank; numbered ones ({{1}}) say nothing, so they are left to the admin. */
export function guessField(token: string): string | undefined {
    const name = token.toLowerCase().replace(/counselor/g, 'counsellor');
    return MESSAGE_FIELDS.find((f) => f.key === name)?.key;
}
