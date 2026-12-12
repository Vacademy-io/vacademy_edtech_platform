/**
 * Fills the ready-made email template with example values so the admin can see what the mail
 * looks like before turning the report on. Only ever fed our own sample templates (never
 * user-authored HTML), and shown in a sandboxed frame.
 */
import { PAYMENT_REPORT_VARIABLES } from './automation-recipes';

// Email HTML takes inline styles, so these are literal colours, not tokens.
const SAMPLE_BUTTON_STYLE =
    'display:inline-block;padding:10px 16px;margin:4px 0;background:#2563eb;color:#ffffff;text-decoration:none;border-radius:6px;font-size:14px'; // design-lint-ignore: email inline style needs hex

/** Which download buttons a report's mail has: summary and paid add the invoices ZIP; instalments due lists learners. */
export type PreviewDownloads = 'zip' | 'list' | 'due';

const link = (label: string) => `<p style="margin:8px 0"><a href="#" style="${SAMPLE_BUTTON_STYLE}">${label}</a></p>`;

/** The downloads block as the real mail will show it, with example numbers. */
export function sampleDownloadsHtml(kind: PreviewDownloads): string {
    const buttons =
        kind === 'zip'
            ? link('Download invoices (ZIP) &ndash; 138 invoices') + link('Download payments (CSV) &ndash; 157 payments')
            : kind === 'due'
              ? link('Download learners with dues (CSV) &ndash; 14 learners')
              : link('Download payments (CSV) &ndash; 157 payments');
    return buttons + '<p style="color:#888;font-size:12px">These links are private and expire in 7 days.</p>'; // design-lint-ignore: email inline style needs hex
}

/** The institute details the preview shows in the header and footer (the real mail reads them server-side). */
export interface PreviewBrand {
    name?: string;
    logoUrl?: string;
    address?: string;
    contact?: string;
    email?: string;
    website?: string;
    /** Hex colour of the rule under the header. */
    color?: string;
}

const esc = (v: string) => v.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');

/** Mirrors the header block MonthlyPaymentExportService builds for the real mail. */
export function previewBrandHeader(b: PreviewBrand): string {
    if (!b.name && !b.logoUrl) return '';
    const color = /^#[0-9a-f]{3,8}$/i.test(b.color ?? '') ? b.color : '#007bff'; // design-lint-ignore: email inline style needs hex
    const logo = b.logoUrl
        ? `<td style="padding:0 12px 12px 0;width:1%"><img src="${esc(b.logoUrl)}" alt="${esc(b.name ?? '')}" style="max-height:48px;max-width:160px;display:block" /></td>`
        : '';
    const name = b.name
        ? `<td style="padding:0 0 12px 0;font-family:Arial,sans-serif;font-size:18px;font-weight:bold;color:#1a1a1a">${esc(b.name)}</td>` // design-lint-ignore: email inline style needs hex
        : '';
    return `<table role="presentation" width="100%" cellspacing="0" cellpadding="0" style="border-bottom:3px solid ${color};margin-bottom:20px"><tr>${logo}${name}</tr></table>`;
}

/** Mirrors the footer block the real mail carries. */
export function previewBrandFooter(b: PreviewBrand): string {
    const lines: string[] = [];
    if (b.name) lines.push(`<strong style="color:#444">${esc(b.name)}</strong>`); // design-lint-ignore: email inline style needs hex
    if (b.address) lines.push(esc(b.address));
    const reach = [b.contact, b.email && b.email !== b.contact ? b.email : '', b.website].filter(Boolean) as string[];
    if (reach.length) lines.push(reach.map(esc).join(' &middot; '));
    if (!lines.length) return '';
    return `<div style="margin-top:32px;padding-top:12px;border-top:1px solid #e5e7eb;font-family:Arial,sans-serif;font-size:12px;line-height:1.6;color:#888">${lines.join('<br>')}</div>`; // design-lint-ignore: email inline style needs hex
}

export function renderSamplePreview(
    html: string,
    reportTitle: string,
    brand: PreviewBrand = {},
    downloads: PreviewDownloads = 'zip'
): string {
    const values: Record<string, string> = {
        reportTitle,
        paymentsCsvRows: '157',
        upcomingDays: '7',
        outstandingLearners: '41',
        downloadsHtml: sampleDownloadsHtml(downloads),
        brandHeaderHtml: previewBrandHeader(brand),
        brandFooterHtml: previewBrandFooter(brand),
        instituteLogoUrl: brand.logoUrl ?? '',
        invoiceZipUrl: '#',
        paymentsCsvUrl: '#',
    };
    if (brand.name) values.instituteName = brand.name;
    for (const v of PAYMENT_REPORT_VARIABLES) {
        if (!(v.key in values)) values[v.key] = v.example;
    }
    return html.replace(/\{\{\s*([^}]+?)\s*\}\}/g, (whole, key: string) => values[key] ?? whole);
}
