import { describe, expect, it } from 'vitest';
import type { TFunction } from 'i18next';
import { AUTOMATION_FEATURES, PAYMENT_REPORT_RECIPE_IDS } from './automation-recipes';
import { bodyPlaceholders, labelsFor, sampleValuesFor } from './payment-report-whatsapp-default';
import { validateForSubmit } from '@/routes/communication/whatsapp-templates/-utils/template-validation';

/**
 * The default WhatsApp templates are submitted to Meta without the admin editing them, so each
 * one has to pass the same rules the WhatsApp templates screen enforces before it submits.
 */
const recipes = AUTOMATION_FEATURES.find((f) => f.id === 'admin_payment_reports')!.recipes.filter((r) =>
    PAYMENT_REPORT_RECIPE_IDS.includes(r.id)
);
const t = ((key: string) => key) as unknown as TFunction;

describe('default WhatsApp templates', () => {
    it.each(recipes.map((r) => [r.id, r.whatsappSuggestion!] as const))(
        '%s passes the WhatsApp template validation',
        (_id, s) => {
            const problems = validateForSubmit(t, {
                name: s.name,
                language: 'en',
                category: 'UTILITY',
                headerType: 'NONE',
                headerText: '',
                headerSampleUrl: '',
                bodyText: s.body,
                footerText: '',
                buttons: [],
                bodySampleValues: sampleValuesFor(s),
            });
            expect(problems, JSON.stringify(problems)).toEqual([]);
        },
    );

    it('has one example and one label for every blank, in order', () => {
        for (const r of recipes) {
            const s = r.whatsappSuggestion!;
            const blanks = bodyPlaceholders(s.body);
            expect(blanks).toEqual(s.order.map((_, i) => String(i + 1)));
            expect(sampleValuesFor(s)).toHaveLength(blanks.length);
            expect(Object.keys(labelsFor(s))).toEqual(blanks);
        }
    });

    it('uses names Meta accepts (lowercase letters, digits, underscores)', () => {
        for (const r of recipes) expect(r.whatsappSuggestion!.name).toMatch(/^[a-z0-9_]+$/);
    });
});
