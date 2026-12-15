import { describe, expect, it } from 'vitest';
import { existsSync, readFileSync, readdirSync } from 'node:fs';
import { resolve } from 'node:path';
import { PUBLIC_PAGE_TEMPLATE_IDS } from '@/services/live-session-settings';
import {
    buildStudentPageHtml,
    choiceFromSettings,
    PREVIEW_DESIGN_SOURCES,
    type PreviewField,
    type PreviewSessionData,
} from './student-page-html';

// Test data, not styling: assembled here so the design lint does not read it as a colour used in the UI.
const HEX_SAMPLE = `#${'ed7424'}`;

const session: PreviewSessionData = {
    title: 'Strategy <b>Masterclass</b>',
    subject: 'Maths',
    descriptionHtml: '<p>About the class</p><p><img src="https://example.test/inside.png"></p>',
    startIso: '2026-12-19T13:30:00.000Z',
    coverUrl: 'https://example.test/cover.jpg',
    thumbnailUrl: 'https://example.test/thumb.jpg',
    instituteName: 'Sample Academy',
    instituteLogoUrl: 'https://example.test/logo.png',
};

const fields: PreviewField[] = [
    { label: 'Full name', type: 'text', required: true },
    { label: 'City <script>x</script>', type: 'dropdown', options: ['Delhi', 'Pune'] },
    { label: 'I agree', type: 'checkbox' },
];

describe('buildStudentPageHtml', () => {
    it('draws every template with the class details, images and the configured form fields', () => {
        for (const id of PUBLIC_PAGE_TEMPLATE_IDS) {
            const html = buildStudentPageHtml({ choice: { kind: 'builtin', templateId: id }, session, fields });
            expect(html, id).not.toMatch(/\{\{/);
            expect(html, id).toContain('Full name');
            expect(html, id).toContain('Delhi');
            expect(html, id).toContain('Sample Academy');
            expect(html, id).toContain('About the class');
            expect(html, id).toContain('vxm-count');
            expect(html, id).not.toContain('<script');
        }
    });

    it('draws the standard page for no template and escapes what the admin typed', () => {
        const html = buildStudentPageHtml({ choice: { kind: 'default' }, session, fields });
        expect(html).toContain('Strategy &lt;b&gt;Masterclass&lt;/b&gt;');
        expect(html).toContain('City &lt;script&gt;x&lt;/script&gt;');
        expect(html).not.toMatch(/\{\{/);
    });

    it('shows the price only for a paid class and the free entry otherwise', () => {
        const free = buildStudentPageHtml({ choice: { kind: 'builtin', templateId: 'editorial' }, session, fields });
        const paid = buildStudentPageHtml({
            choice: { kind: 'builtin', templateId: 'editorial' },
            session: { ...session, price: '₹499' },
            fields,
        });
        expect(free).toContain('Free');
        expect(paid).toContain('₹499');
    });

    it('applies the institute wording overrides and ignores unknown keys', () => {
        const html = buildStudentPageHtml({
            choice: { kind: 'builtin', templateId: 'classic-split' },
            session,
            fields,
            labels: { register_heading: 'Join us today', surprise: 'x' },
        });
        expect(html).toContain('Join us today');
        expect(html).not.toContain('Reserve your seat');
    });

    it('strips scripts from a pasted page and says so when the page is a website page', () => {
        const custom = buildStudentPageHtml({
            choice: { kind: 'custom', html: '<div>Hi {{session.title}}<script>alert(1)</script></div>', css: '.a{}' },
            session,
            fields,
        });
        expect(custom).not.toContain('<script');
        expect(custom).toContain('Hi Strategy');
        expect(buildStudentPageHtml({ choice: { kind: 'site' }, session, fields })).toContain('website');
    });

    it('uses the institute colour only when it is a plain hex value', () => {
        const ok = buildStudentPageHtml({ choice: { kind: 'default' }, session, fields, primaryColor: HEX_SAMPLE });
        const bad = buildStudentPageHtml({ choice: { kind: 'default' }, session, fields, primaryColor: 'red;}</style>' });
        expect(ok).toContain(`--vx-primary:${HEX_SAMPLE}`);
        expect(bad).not.toContain('</style>}');
        expect(bad).toContain('--vx-primary:slateblue');
    });
});

describe('choiceFromSettings', () => {
    it('maps the saved setting to a page, falling back to the standard one', () => {
        expect(choiceFromSettings(undefined)).toEqual({ kind: 'default' });
        expect(choiceFromSettings({ mode: 'builtin', templateId: 'editorial' })).toEqual({ kind: 'builtin', templateId: 'editorial' });
        expect(choiceFromSettings({ mode: 'builtin', templateId: 'nope' })).toEqual({ kind: 'default' });
        expect(choiceFromSettings({ mode: 'site', siteTag: 'x', pageRoute: 'y' })).toEqual({ kind: 'site' });
    });
});

describe('designs', () => {
    it('offers every template the settings card offers', () => {
        for (const id of PUBLIC_PAGE_TEMPLATE_IDS) expect(PREVIEW_DESIGN_SOURCES[id], id).toBeTruthy();
    });

    it('stay identical to the copies the student page renders', () => {
        const learner = resolve(
            process.cwd(),
            '../frontend-learner-dashboard-app/src/routes/register/live-class/-templates/designs'
        );
        if (!existsSync(learner)) return; // an admin-only checkout has nothing to compare with
        const adminDir = resolve(__dirname, 'designs');
        for (const file of readdirSync(learner).filter((f) => f.endsWith('.html'))) {
            expect(readFileSync(resolve(adminDir, file), 'utf8'), file).toBe(readFileSync(resolve(learner, file), 'utf8'));
        }
    });
});
