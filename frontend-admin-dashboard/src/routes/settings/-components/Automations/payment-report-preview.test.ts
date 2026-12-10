import { describe, expect, it } from 'vitest';
import type { TFunction } from 'i18next';
import { buildSampleTemplates } from '@/routes/workflow/create/-components/sample-email-templates';
import { AUTOMATION_FEATURES, PAYMENT_REPORT_RECIPE_IDS, PAYMENT_REPORT_TEMPLATE_KEYS } from './automation-recipes';
import { previewBrandFooter, previewBrandHeader, renderSamplePreview, sampleDownloadsHtml } from './payment-report-preview';

/**
 * The institute's logo, name and contact lines must reach every payment-report mail: the default
 * templates carry the header and footer blocks, and every placeholder they use must be one the
 * report query provides (an unknown one would print as "{{…}}" in the inbox).
 */
const sampleTemplates = buildSampleTemplates(((k: string) => k) as unknown as TFunction);
const recipes = AUTOMATION_FEATURES.find((f) => f.id === 'admin_payment_reports')!.recipes.filter((r) =>
    PAYMENT_REPORT_RECIPE_IDS.includes(r.id)
);
const brand = {
    name: 'Sunrise Academy',
    logoUrl: 'https://cdn.example/logo.png',
    address: '12 Main Road, Pune',
    contact: '9876543210',
    email: 'hello@sunrise.example',
};

describe('branded report emails', () => {
    it.each(recipes.map((r) => [r.id, r.defaultSampleTemplateKey!] as const))(
        '%s: the default template carries the institute header and footer',
        (_id, key) => {
            const t = sampleTemplates[key]!;
            expect(t.html).toContain('{{brandHeaderHtml}}');
            expect(t.html).toContain('{{brandFooterHtml}}');
            expect(t.variables).toContain('brandHeaderHtml');
            expect(t.variables).toContain('brandFooterHtml');
        },
    );

    it.each(recipes.map((r) => [r.id, r.defaultSampleTemplateKey!] as const))(
        '%s: fills with the institute logo, name and contact, and leaves no placeholder behind',
        (_id, key) => {
            const html = renderSamplePreview(sampleTemplates[key]!.html, 'Failed payments', brand);
            expect(html).toContain('<img src="https://cdn.example/logo.png"');
            expect(html).toContain('Sunrise Academy');
            expect(html).toContain('12 Main Road, Pune');
            expect(html).toContain('9876543210 &middot; hello@sunrise.example');
            expect(html).not.toMatch(/\{\{/);
        },
    );

    it('every placeholder in the default templates is a key the recipes pass in', () => {
        const passed = new Set([...PAYMENT_REPORT_TEMPLATE_KEYS, 'adminName', 'instituteName']);
        for (const t of new Set(recipes.map((r) => sampleTemplates[r.defaultSampleTemplateKey!]!))) {
            const used = [...(t.html + t.subject).matchAll(/\{\{\s*([^}]+?)\s*\}\}/g)].map((m) => m[1]!);
            for (const k of used) expect(passed.has(k), `${t.name}: {{${k}}}`).toBe(true);
        }
    });

    it('shows just the name when there is no logo, and nothing when there is neither', () => {
        expect(previewBrandHeader({ name: 'Sunrise Academy' })).not.toContain('<img');
        expect(previewBrandHeader({})).toBe('');
        expect(previewBrandFooter({})).toBe('');
    });

    it('escapes the institute name and keeps an unsafe colour out of the style attribute', () => {
        const h = previewBrandHeader({ name: 'A<script>x</script>', logoUrl: 'https://x/l.png" onerror="x', color: 'red;background:url(x)' });
        expect(h).not.toContain('<script>');
        expect(h).not.toContain('onerror="x');
        expect(h).toContain('#007bff'); // design-lint-ignore: the fallback colour the mail uses
    });

    it('is a new template name, so institutes that already added the old plain default get the branded one', () => {
        expect(recipes.map((r) => sampleTemplates[r.defaultSampleTemplateKey!]!.name)).toEqual([
            'Payments Summary Email',
            'Payment Status Email',
            'Payment Status Email',
            'Payment Status Email',
            'Payment Status Email',
            'Instalments Due Email',
        ]);
    });

    it('previews the download buttons each report really has', () => {
        expect(sampleDownloadsHtml('zip')).toContain('invoices (ZIP)');
        expect(sampleDownloadsHtml('zip')).toContain('payments (CSV)');
        expect(sampleDownloadsHtml('list')).not.toContain('(ZIP)');
        expect(sampleDownloadsHtml('list')).toContain('payments (CSV)');
        expect(sampleDownloadsHtml('due')).toContain('learners with dues (CSV)');
        expect(sampleDownloadsHtml('due')).not.toContain('(ZIP)');
    });
});
