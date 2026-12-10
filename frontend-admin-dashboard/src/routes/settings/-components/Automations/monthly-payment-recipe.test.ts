import { describe, expect, it } from 'vitest';
import { findRecipeById } from './automation-recipes';
import { buildRecipeWorkflow } from './buildRecipeWorkflow';

/**
 * The monthly payments report recipe (also created from the gear on Manage Payments): it must
 * build a monthly SCHEDULED workflow in the chosen timezone, mail only the ticked team members,
 * and only read keys that fetch_monthly_payment_export / fetch_institute_admin_emails put on the
 * context (an unknown key renders empty in every email).
 */

const EXPORT_KEYS = [
    'periodLabel', 'periodStart', 'periodEnd', 'totalPayments', 'paidCount', 'paidAmount',
    'pendingCount', 'pendingAmount', 'failedCount', 'failedAmount', 'invoiceCount', 'invoiceZipUrl',
    'hasInvoiceZip', 'paymentsCsvUrl', 'paymentsCsvRows', 'hasPaymentsCsv', 'linkValidDays',
    'downloadsHtml',
];

describe('admin_monthly_payment_export recipe', () => {
    const recipe = findRecipeById('admin_monthly_payment_export')!.recipe;

    it('is a monthly scheduled admin recipe', () => {
        expect(recipe.mode).toBe('scheduled');
        expect(recipe.frequencies).toEqual(['monthly']);
        expect(recipe.defaultFrequency).toBe('monthly');
    });

    it('builds a monthly cron in the chosen timezone for the ticked members only', () => {
        const dto = buildRecipeWorkflow(
            recipe,
            {
                templateName: 'Monthly Payments Report',
                schedule: { frequency: 'monthly', timeOfDay: '09:00', dayOfMonth: 15, timezone: 'Asia/Dubai' },
                recipientUserIds: ['u1', 'u2'],
                recipientRoles: ['ADMIN', 'TEACHER'],
            },
            'inst-1',
        );
        expect(dto.workflow_type).toBe('SCHEDULED');
        expect(dto.description).toContain('[auto:admin_monthly_payment_export]');
        expect(dto.schedule).toMatchObject({
            schedule_type: 'CRON',
            cron_expression: '0 0 9 15 * ?',
            timezone: 'Asia/Dubai',
        });
        const query = (key: string) =>
            dto.nodes.find((n) => (n.config as any).prebuiltKey === key)!.config as any;
        expect(query('fetch_monthly_payment_export').params.period).toBe('PREVIOUS_MONTH');
        expect(query('fetch_institute_admin_emails').params).toEqual({
            roles: 'ADMIN,TEACHER',
            userIds: 'u1,u2',
        });
        // The first node is the start node and everything is chained to an end.
        expect(dto.nodes.filter((n) => n.is_start_node)).toHaveLength(1);
        expect(dto.nodes.filter((n) => n.is_end_node)).toHaveLength(1);
    });

    it('falls back to every ADMIN and Asia/Kolkata when nothing is chosen', () => {
        const dto = buildRecipeWorkflow(
            recipe,
            { templateName: 'T', schedule: { frequency: 'monthly', timeOfDay: '08:00', dayOfMonth: 1 } },
            'inst-1',
        );
        expect(dto.schedule?.timezone).toBe('Asia/Kolkata');
        const admins = dto.nodes.find((n) => (n.config as any).prebuiltKey === 'fetch_institute_admin_emails')!
            .config as any;
        expect(admins.params).toEqual({ roles: 'ADMIN' });
    });

    it('only reads keys the queries actually provide', () => {
        const { nodes } = recipe.customGenerator!({ templateName: 'T' } as any);
        const used = [...JSON.stringify(nodes).matchAll(/#ctx\['([^']+)'\]/g)].map((m) => m[1]!);
        const allowed = new Set([...EXPORT_KEYS, 'adminContacts', 'item', 'instituteName']);
        expect(used.length).toBeGreaterThan(10);
        used.forEach((k) => expect(allowed.has(k), k).toBe(true));
    });
});
