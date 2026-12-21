import { describe, expect, it } from 'vitest';
import { AUTOMATION_FEATURES, FEE_REMINDER_WA_MAX_PARAMS, findRecipeById } from './automation-recipes';
import { buildRecipeWorkflow } from './buildRecipeWorkflow';

/**
 * "Send fee reminders by email and WhatsApp": the backend (FeeReminderService) puts the finished
 * words on the MEMBERSHIP_PAYMENT_DUE context, so the workflow only passes them on. These checks
 * pin the node configs to what SendEmailNodeHandler / SendWhatsAppNodeHandler read.
 */

const found = findRecipeById('membership_fee_reminders');
const recipe = found!.recipe;

// eslint-disable-next-line @typescript-eslint/no-explicit-any
const cfg = (n: { config: unknown }) => n.config as any;

describe('membership_fee_reminders recipe', () => {
    it('sits in Payments & Fees, on the fee reminder event, with a channel choice', () => {
        expect(found?.feature.id).toBe('payments');
        expect(AUTOMATION_FEATURES.find((f) => f.id === 'payments')!.title).toBe('Payments & Fees');
        expect(recipe.triggerEvent).toBe('MEMBERSHIP_PAYMENT_DUE');
        expect(recipe.mode).toBe('event');
        expect(recipe.label).toBe('Send fee reminders by email and WhatsApp');
        expect(recipe.channelChoice).toBe(true);
    });

    it('sends on both channels by default', () => {
        const dto = buildRecipeWorkflow(recipe, {}, 'inst-1');
        expect(dto.workflow_type).toBe('EVENT_DRIVEN');
        expect(dto.trigger?.trigger_event_name).toBe('MEMBERSHIP_PAYMENT_DUE');
        expect(dto.description?.startsWith('[auto:membership_fee_reminders]')).toBe(true);
        expect(dto.nodes.map((n) => n.node_type)).toEqual(['TRIGGER', 'SEND_EMAIL', 'SEND_WHATSAPP']);
        expect(cfg(dto.nodes[0]!).triggerEvent).toBe('MEMBERSHIP_PAYMENT_DUE');
        // One chain, one end.
        expect(dto.nodes.filter((n) => n.is_end_node).map((n) => n.node_type)).toEqual(['SEND_WHATSAPP']);
        expect(cfg(dto.nodes[0]!).routing).toEqual([
            { label: '', type: 'goto', targetNodeId: dto.nodes[1]!.id },
        ]);
    });

    it('emails the literal subject and body, with no template', () => {
        const dto = buildRecipeWorkflow(recipe, { channels: { email: true, whatsapp: false } }, 'inst-1');
        expect(dto.nodes.map((n) => n.node_type)).toEqual(['TRIGGER', 'SEND_EMAIL']);
        const email = cfg(dto.nodes[1]!);
        expect(email.templateName).toBeUndefined();
        expect(email.templateVars).toBeUndefined();
        // The flat context wrapped as a one-item list (the handler needs a list on 'on').
        expect(email.on).toBe(
            "{{'email': #ctx['learnerEmail'], 'mobileNumber': #ctx['learnerMobile'], " +
                "'userId': #ctx['userId'], 'fullName': #ctx['learnerName']}}"
        );
        expect(email.recipientField).toBe('email');
        expect(email.forEach.operation).toBe('SEND_EMAIL');
        // Evaluates to {subject: "#ctx['messageSubject']", body: "#ctx['messageHtml']"}, which the
        // handler's subject/body branch evaluates again against the context.
        expect(email.forEach.eval).toBe(
            "{'subject': '#ctx[''messageSubject'']', 'body': '#ctx[''messageHtml'']'}"
        );
    });

    it('sends the WhatsApp template named on the context, with parameters sized to the message', () => {
        const dto = buildRecipeWorkflow(recipe, { channels: { email: false, whatsapp: true } }, 'inst-1');
        expect(dto.nodes.map((n) => n.node_type)).toEqual(['TRIGGER', 'SEND_WHATSAPP']);
        const wa = cfg(dto.nodes[1]!);
        expect(wa.templateName).toBe("#ctx['whatsappTemplate']");
        expect(wa.recipientField).toBe('mobileNumber');
        expect(wa.forEach.operation).toBe('SEND_WHATSAPP');
        // No templateVars: fixed slots would send an empty {{6}} for a five-placeholder message,
        // which the handler skips. 'params' (a list) carries exactly the wa keys that are set.
        expect(wa.templateVars).toBeUndefined();
        expect(wa._templateParams).toBeUndefined();
        const evalExpr: string = wa.forEach.eval;
        expect(evalExpr).toContain("'templateName': #ctx['whatsappTemplate']");
        expect(evalExpr).toContain("'mobileNumber': #ctx['learnerMobile']");
        expect(evalExpr).toContain("'userId': #ctx['userId']");
        for (let i = 1; i <= FEE_REMINDER_WA_MAX_PARAMS; i++) {
            expect(evalExpr).toContain(`#ctx['wa${i}']`);
        }
        expect(evalExpr).not.toContain(`#ctx['wa${FEE_REMINDER_WA_MAX_PARAMS + 1}']`);
        expect(evalExpr).toContain(".?[#this != null].![#this == '' ? '-' : #this]");
    });

    it('only reads keys the reminder job puts on the context', () => {
        const allowed = new Set([
            'learnerEmail',
            'learnerMobile',
            'learnerName',
            'userId',
            'messageSubject',
            'messageHtml',
            'whatsappTemplate',
            ...Array.from({ length: FEE_REMINDER_WA_MAX_PARAMS }, (_, i) => `wa${i + 1}`),
        ]);
        const dto = buildRecipeWorkflow(recipe, {}, 'inst-1');
        const text = JSON.stringify(dto.nodes.map((n) => n.config));
        for (const m of text.matchAll(/#ctx\[''?([A-Za-z0-9_]+)''?\]/g)) {
            expect(allowed.has(m[1]!), m[1]).toBe(true);
        }
    });
});
