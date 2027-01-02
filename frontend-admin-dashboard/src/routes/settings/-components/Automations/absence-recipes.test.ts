import { describe, expect, it } from 'vitest';
import { ABSENCE_WA_MAX_PARAMS, findRecipeById } from './automation-recipes';
import { buildRecipeWorkflow } from './buildRecipeWorkflow';

/**
 * Absence follow-up recipes: AbsenceFollowupService puts the finished words on the LEARNER_ABSENCE
 * and LEARNER_ABSENCE_STAFF_ALERT contexts (putMessage), so the workflows only pass them on, the
 * same way as the fee reminder recipe.
 */

// eslint-disable-next-line @typescript-eslint/no-explicit-any
const cfg = (n: { config: unknown }) => n.config as any;

const ctxKeys = (configs: unknown[]) =>
    Array.from(JSON.stringify(configs).matchAll(/#ctx\[''?([A-Za-z0-9_]+)''?\]/g), (m) => m[1]!);

const WA_KEYS = Array.from({ length: ABSENCE_WA_MAX_PARAMS }, (_, i) => `wa${i + 1}`);

describe('absence_student_messages recipe', () => {
    const found = findRecipeById('absence_student_messages');
    const recipe = found!.recipe;

    it('sits in Attendance & Engagement, on the learner absence event, with a channel choice', () => {
        expect(found?.feature.id).toBe('attendance');
        expect(recipe.triggerEvent).toBe('LEARNER_ABSENCE');
        expect(recipe.mode).toBe('event');
        expect(recipe.label).toBe('Message students who miss class');
        expect(recipe.channelChoice).toBe(true);
        expect(recipe.defaultChannels).toEqual({ email: false, whatsapp: true });
    });

    it('sends WhatsApp only when no channels are given', () => {
        const dto = buildRecipeWorkflow(recipe, {}, 'inst-1');
        expect(dto.workflow_type).toBe('EVENT_DRIVEN');
        expect(dto.trigger?.trigger_event_name).toBe('LEARNER_ABSENCE');
        expect(dto.description?.startsWith('[auto:absence_student_messages]')).toBe(true);
        expect(dto.nodes.map((n) => n.node_type)).toEqual(['TRIGGER', 'SEND_WHATSAPP']);
    });

    it('emails the literal subject and body, then WhatsApps, when both are picked', () => {
        const dto = buildRecipeWorkflow(
            recipe,
            { channels: { email: true, whatsapp: true } },
            'inst-1'
        );
        expect(dto.nodes.map((n) => n.node_type)).toEqual([
            'TRIGGER',
            'SEND_EMAIL',
            'SEND_WHATSAPP',
        ]);
        expect(dto.nodes.filter((n) => n.is_end_node).map((n) => n.node_type)).toEqual([
            'SEND_WHATSAPP',
        ]);
        const email = cfg(dto.nodes[1]!);
        expect(email.templateName).toBeUndefined();
        expect(email.recipientField).toBe('email');
        expect(email.on).toContain("'email': #ctx['learnerEmail']");
        expect(email.forEach.eval).toBe(
            "{'subject': '#ctx[''messageSubject'']', 'body': '#ctx[''messageHtml'']'}"
        );
    });

    it('sends the WhatsApp template named on the context to the learner, params sized to the message', () => {
        const dto = buildRecipeWorkflow(
            recipe,
            { channels: { email: false, whatsapp: true } },
            'inst-1'
        );
        const wa = cfg(dto.nodes[1]!);
        expect(wa.templateName).toBe("#ctx['whatsappTemplate']");
        expect(wa.recipientField).toBe('mobileNumber');
        expect(wa.templateVars).toBeUndefined();
        const evalExpr: string = wa.forEach.eval;
        expect(evalExpr).toContain("'mobileNumber': #ctx['learnerMobile']");
        expect(evalExpr).toContain("'userId': #ctx['userId']");
        for (const key of WA_KEYS) expect(evalExpr).toContain(`#ctx['${key}']`);
        expect(evalExpr).not.toContain(`#ctx['wa${ABSENCE_WA_MAX_PARAMS + 1}']`);
        expect(evalExpr).toContain(".?[#this != null].![#this == '' ? '-' : #this]");
    });

    it('only reads keys the absence job puts on the context', () => {
        const allowed = new Set([
            'learnerEmail',
            'learnerMobile',
            'learnerName',
            'userId',
            'messageSubject',
            'messageHtml',
            'whatsappTemplate',
            ...WA_KEYS,
        ]);
        const dto = buildRecipeWorkflow(
            recipe,
            { channels: { email: true, whatsapp: true } },
            'inst-1'
        );
        for (const key of ctxKeys(dto.nodes.map((n) => n.config)))
            expect(allowed.has(key), key).toBe(true);
    });
});

describe('absence_staff_whatsapp recipe', () => {
    const found = findRecipeById('absence_staff_whatsapp');
    const recipe = found!.recipe;

    it('sits in the admin Attendance group, on the staff alert event, WhatsApp only', () => {
        expect(found?.feature.id).toBe('admin_attendance');
        expect(recipe.triggerEvent).toBe('LEARNER_ABSENCE_STAFF_ALERT');
        expect(recipe.label).toBe('WhatsApp staff about absent students');
        expect(recipe.channelOptions).toEqual(['whatsapp']);
    });

    it('never emails, even when asked to', () => {
        const dto = buildRecipeWorkflow(
            recipe,
            { channels: { email: true, whatsapp: true } },
            'inst-1'
        );
        expect(dto.trigger?.trigger_event_name).toBe('LEARNER_ABSENCE_STAFF_ALERT');
        expect(dto.nodes.map((n) => n.node_type)).toEqual(['TRIGGER', 'SEND_WHATSAPP']);
    });

    it('WhatsApps the staff member with the template and params on the context', () => {
        const dto = buildRecipeWorkflow(recipe, {}, 'inst-1');
        const wa = cfg(dto.nodes[1]!);
        expect(wa.templateName).toBe("#ctx['whatsappTemplate']");
        expect(wa.recipientField).toBe('mobileNumber');
        expect(wa.on).toContain("'mobileNumber': #ctx['staffMobile']");
        const evalExpr: string = wa.forEach.eval;
        expect(evalExpr).toContain("'mobileNumber': #ctx['staffMobile']");
        expect(evalExpr).toContain("'userId': #ctx['staffUserId']");
        expect(evalExpr).not.toContain('learnerMobile');
        for (const key of WA_KEYS) expect(evalExpr).toContain(`#ctx['${key}']`);
    });

    it('only reads keys the staff alert puts on the context', () => {
        const allowed = new Set([
            'staffEmail',
            'staffMobile',
            'staffUserId',
            'staffName',
            'whatsappTemplate',
            ...WA_KEYS,
        ]);
        const dto = buildRecipeWorkflow(recipe, {}, 'inst-1');
        for (const key of ctxKeys(dto.nodes.map((n) => n.config)))
            expect(allowed.has(key), key).toBe(true);
    });
});
