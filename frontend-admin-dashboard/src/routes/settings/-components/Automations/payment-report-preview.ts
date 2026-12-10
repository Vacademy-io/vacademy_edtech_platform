/**
 * Fills the ready-made email template with example values so the admin can see what the mail
 * looks like before turning the report on. Only ever fed our own sample templates (never
 * user-authored HTML), and shown in a sandboxed frame.
 */
import { PAYMENT_REPORT_VARIABLES } from './automation-recipes';

// Email HTML takes inline styles, so these are literal colours, not tokens.
const SAMPLE_BUTTON_STYLE =
    'display:inline-block;padding:10px 16px;margin:4px 0;background:#2563eb;color:#ffffff;text-decoration:none;border-radius:6px;font-size:14px'; // design-lint-ignore: email inline style needs hex

export const SAMPLE_DOWNLOADS_HTML =
    `<p style="margin:8px 0"><a href="#" style="${SAMPLE_BUTTON_STYLE}">Download invoices (ZIP) &ndash; 138 invoices</a></p>` +
    `<p style="margin:8px 0"><a href="#" style="${SAMPLE_BUTTON_STYLE}">Download payments (CSV) &ndash; 157 payments</a></p>` +
    '<p style="color:#888;font-size:12px">These links are private and expire in 7 days.</p>'; // design-lint-ignore: email inline style needs hex

export function renderSamplePreview(html: string, reportTitle: string): string {
    const values: Record<string, string> = {
        reportTitle,
        paymentsCsvRows: '157',
        upcomingDays: '7',
        downloadsHtml: SAMPLE_DOWNLOADS_HTML,
        invoiceZipUrl: '#',
        paymentsCsvUrl: '#',
    };
    for (const v of PAYMENT_REPORT_VARIABLES) {
        if (!(v.key in values)) values[v.key] = v.example;
    }
    return html.replace(/\{\{\s*([^}]+?)\s*\}\}/g, (whole, key: string) => values[key] ?? whole);
}
