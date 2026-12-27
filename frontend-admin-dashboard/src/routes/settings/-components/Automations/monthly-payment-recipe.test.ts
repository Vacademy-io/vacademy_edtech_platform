import { describe, expect, it } from 'vitest';
import {
    AUTOMATION_FEATURES,
    findRecipeById,
    PAYMENT_REPORT_RECIPE_IDS,
    PAYMENT_REPORT_TEMPLATE_KEYS,
    PAYMENT_REPORT_VARIABLES,
} from './automation-recipes';
import { buildRecipeWorkflow } from './buildRecipeWorkflow';
import {
    buildCron,
    clampDays,
    describeCron,
    describeSchedule,
    periodFor,
    scheduleShape,
    type ScheduleAnswers,
} from './schedule-model';
import { buildWhatsApp, defaultMapping, isFullyMapped, previewMessage } from './payment-report-whatsapp';

/**
 * The payment-report recipes (also created from the gear on Manage Payments): each one builds a
 * SCHEDULED workflow in the chosen timezone, mails only the ticked team members, asks the query
 * for the right report and window, and only reads keys the queries put on the context (an unknown
 * key renders empty in every email).
 */

const QUERY_KEYS = new Set([
    ...PAYMENT_REPORT_TEMPLATE_KEYS,
    'adminContacts',
    'item',
    'instituteName',
]);

const sched = (over: Partial<ScheduleAnswers>): ScheduleAnswers => ({
    frequency: 'monthly',
    timeOfDay: '09:00',
    ...over,
});

describe('schedules', () => {
    it('builds the cron for every frequency', () => {
        expect(buildCron(sched({ frequency: 'daily' }))).toBe('0 0 9 * * ?');
        expect(buildCron(sched({ frequency: 'weekly', dayOfWeek: 'FRI' }))).toBe('0 0 9 ? * FRI');
        expect(buildCron(sched({ frequency: 'fortnightly', dayOfMonth: 7 }))).toBe('0 0 9 1,16 * ?');
        expect(buildCron(sched({ frequency: 'monthly', dayOfMonth: 15 }))).toBe('0 0 9 15 * ?');
        expect(buildCron(sched({ frequency: 'bimonthly', dayOfMonth: 2 }))).toBe('0 0 9 2 1/2 ?');
        expect(buildCron(sched({ frequency: 'quarterly', dayOfMonth: 2 }))).toBe('0 0 9 2 1/3 ?');
        expect(buildCron(sched({ frequency: 'half_yearly', dayOfMonth: 2 }))).toBe('0 0 9 2 1/6 ?');
        expect(buildCron(sched({ frequency: 'yearly', dayOfMonth: 1, month: 4 }))).toBe('0 0 9 1 4 ?');
    });

    it('keeps the day of month within 1–28 so every month has it', () => {
        expect(buildCron(sched({ frequency: 'monthly', dayOfMonth: 31 }))).toBe('0 0 9 28 * ?');
        expect(buildCron(sched({ frequency: 'monthly', dayOfMonth: 0 }))).toBe('0 0 9 1 * ?');
    });

    it('asks for the window that tiles with the next run', () => {
        expect(periodFor(sched({ frequency: 'daily' }))).toBe('PREVIOUS_DAY');
        expect(periodFor(sched({ frequency: 'daily', dailyCovers: 'TODAY' }))).toBe('TODAY');
        expect(periodFor(sched({ frequency: 'weekly' }))).toBe('LAST_7_DAYS');
        expect(periodFor(sched({ frequency: 'fortnightly' }))).toBe('PREVIOUS_HALF_MONTH');
        expect(periodFor(sched({ frequency: 'monthly' }))).toBe('PREVIOUS_MONTH');
        expect(periodFor(sched({ frequency: 'quarterly' }))).toBe('PREVIOUS_3_MONTHS');
        expect(periodFor(sched({ frequency: 'half_yearly' }))).toBe('PREVIOUS_6_MONTHS');
        expect(periodFor(sched({ frequency: 'yearly' }))).toBe('PREVIOUS_12_MONTHS');
        expect(periodFor(sched({ frequency: 'bimonthly' }))).toBe('PREVIOUS_2_MONTHS');
        expect(periodFor(undefined)).toBe('PREVIOUS_MONTH');
    });

    it('lets "report covers" override the natural window, except on daily', () => {
        expect(periodFor(sched({ frequency: 'monthly', covers: 'PREVIOUS_3_MONTHS' }))).toBe('PREVIOUS_3_MONTHS');
        expect(periodFor(sched({ frequency: 'monthly', covers: 'ALL_TIME' }))).toBe('ALL_TIME');
        expect(periodFor(sched({ frequency: 'weekly', covers: 'ALL_TIME' }))).toBe('ALL_TIME');
        expect(periodFor(sched({ frequency: 'monthly', covers: 'AUTO' }))).toBe('PREVIOUS_MONTH');
        expect(periodFor(sched({ frequency: 'daily', covers: 'ALL_TIME' }))).toBe('PREVIOUS_DAY');
    });

    it('describes every cron it builds in words', () => {
        expect(describeCron('0 0 9 * * ?')).toBe('every day at 9:00 AM');
        expect(describeCron('0 0 18 ? * FRI')).toBe('every Friday at 6:00 PM');
        expect(describeCron('0 0 9 1,16 * ?')).toBe('the 1st and 16th of every month at 9:00 AM');
        expect(describeCron('0 0 9 15 * ?')).toBe('day 15 of every month at 9:00 AM');
        expect(describeCron('0 0 9 2 1/2 ?')).toBe('day 2 of every other month (Jan, Mar, May...) at 9:00 AM');
        expect(describeCron('0 0 9 2 1/3 ?')).toBe('day 2 of Jan, Apr, Jul and Oct at 9:00 AM');
        expect(describeCron('0 0 9 2 1/6 ?')).toBe('day 2 of Jan and Jul at 9:00 AM');
        expect(describeCron('0 0 9 1 4 ?')).toBe('1 Apr every year at 9:00 AM');
        expect(describeCron('weird')).toBe('weird');
    });
});

describe('every N days', () => {
    it('is an INTERVAL schedule: a daily cron for the hour, N whole days as minutes', () => {
        expect(scheduleShape(sched({ frequency: 'every_n_days', everyDays: 15 }))).toEqual({
            schedule_type: 'INTERVAL',
            cron_expression: '0 0 9 * * ?',
            interval_minutes: 15 * 1440,
        });
        expect(scheduleShape(sched({ frequency: 'every_n_days', everyDays: 40, timeOfDay: '18:00' }))).toMatchObject({
            cron_expression: '0 0 18 * * ?',
            interval_minutes: 40 * 1440,
        });
        // Every other frequency stays a plain cron with no interval.
        expect(scheduleShape(sched({ frequency: 'monthly', dayOfMonth: 3 }))).toEqual({
            schedule_type: 'CRON',
            cron_expression: '0 0 9 3 * ?',
        });
    });

    it('covers exactly the N days since the last run', () => {
        expect(periodFor(sched({ frequency: 'every_n_days', everyDays: 15 }))).toBe('LAST_15_DAYS');
        expect(periodFor(sched({ frequency: 'every_n_days', everyDays: 40 }))).toBe('LAST_40_DAYS');
    });

    it('keeps N within 2–365 and falls back to 15 for nonsense', () => {
        expect(clampDays(1)).toBe(2);
        expect(clampDays(1000)).toBe(365);
        expect(clampDays(Number.NaN)).toBe(15);
        expect(clampDays(undefined)).toBe(15);
        expect(clampDays(40.4)).toBe(40);
    });

    it('is described in words, and a plain cron still reads as before', () => {
        expect(describeSchedule('0 0 9 * * ?', 'INTERVAL', 15 * 1440)).toBe('every 15 days at 9:00 AM');
        expect(describeSchedule('0 0 9 15 * ?', 'CRON', null)).toBe('day 15 of every month at 9:00 AM');
        expect(describeSchedule('0 0 9 * * ?', null, null)).toBe('every day at 9:00 AM');
    });

    it('saves a report as an INTERVAL workflow whose window matches the step', () => {
        const recipe = findRecipeById('admin_payment_report_pending')!.recipe;
        const dto = buildRecipeWorkflow(
            recipe,
            {
                templateName: 'T',
                schedule: { frequency: 'every_n_days', timeOfDay: '09:00', everyDays: 40, timezone: 'Asia/Kolkata' },
            },
            'inst-1',
        );
        expect(dto.schedule).toMatchObject({
            schedule_type: 'INTERVAL',
            cron_expression: '0 0 9 * * ?',
            interval_minutes: 40 * 1440,
            timezone: 'Asia/Kolkata',
        });
        const q = dto.nodes.find((n) => (n.config as any).prebuiltKey === 'fetch_monthly_payment_export')!
            .config as any;
        expect(q.params).toMatchObject({ report: 'PENDING', period: 'LAST_40_DAYS' });
    });
});

describe('payment report recipes', () => {
    it('are six scheduled admin recipes that offer every frequency', () => {
        const feature = AUTOMATION_FEATURES.find((f) => f.id === 'admin_payment_reports')!;
        expect(feature.section).toBe('admin');
        expect(PAYMENT_REPORT_RECIPE_IDS).toEqual([
            'admin_monthly_payment_export',
            'admin_payment_report_paid',
            'admin_payment_report_failed',
            'admin_payment_report_pending',
            'admin_payment_report_abandoned',
            'admin_payment_report_due',
        ]);
        for (const r of feature.recipes) {
            expect(r.mode).toBe('scheduled');
            expect(r.frequencies).toHaveLength(9);
            expect(r.frequencies).toContain('bimonthly');
            expect(r.frequencies).toContain('every_n_days');
        }
    });

    it('asks for date-only payment lists only when "show the time" is unticked', () => {
        const paramsOf = (id: string, includeTime?: boolean) => {
            const recipe = findRecipeById(id)!.recipe;
            const dto = buildRecipeWorkflow(
                recipe,
                { templateName: 'T', schedule: sched({}), ...(includeTime === undefined ? {} : { includeTime }) },
                'inst-1',
            );
            return (dto.nodes.find((n) => (n.config as any).prebuiltKey === 'fetch_monthly_payment_export')!
                .config as any).params;
        };
        for (const id of PAYMENT_REPORT_RECIPE_IDS) {
            const recipe = findRecipeById(id)!.recipe;
            expect(recipe.reportTimeChoice).toBe(id !== 'admin_payment_report_due');
            expect(paramsOf(id)).not.toHaveProperty('includeTime');
            expect(paramsOf(id, true)).not.toHaveProperty('includeTime');
        }
        expect(paramsOf('admin_payment_report_paid', false).includeTime).toBe(false);
        expect(paramsOf('admin_monthly_payment_export', false).includeTime).toBe(false);
        // The instalments-due list has no payment dates to trim.
        expect(paramsOf('admin_payment_report_due', false)).not.toHaveProperty('includeTime');
    });

    it('builds a scheduled workflow in the chosen timezone for the ticked members only', () => {
        const recipe = findRecipeById('admin_payment_report_failed')!.recipe;
        const dto = buildRecipeWorkflow(
            recipe,
            {
                templateName: 'Payment Status Report',
                schedule: { frequency: 'weekly', timeOfDay: '08:00', dayOfWeek: 'MON', timezone: 'Asia/Dubai' },
                recipientUserIds: ['u1', 'u2'],
                recipientRoles: ['ADMIN', 'TEACHER'],
            },
            'inst-1',
        );
        expect(dto.workflow_type).toBe('SCHEDULED');
        expect(dto.description).toContain('[auto:admin_payment_report_failed]');
        expect(dto.schedule).toMatchObject({
            schedule_type: 'CRON',
            cron_expression: '0 0 8 ? * MON',
            timezone: 'Asia/Dubai',
        });
        const query = (key: string) =>
            dto.nodes.find((n) => (n.config as any).prebuiltKey === key)!.config as any;
        expect(query('fetch_monthly_payment_export').params).toEqual({
            report: 'FAILED',
            period: 'LAST_7_DAYS',
            timezone: 'Asia/Dubai',
        });
        expect(query('fetch_institute_admin_emails').params).toEqual({
            roles: 'ADMIN,TEACHER',
            userIds: 'u1,u2',
        });
        expect(dto.nodes.filter((n) => n.is_start_node)).toHaveLength(1);
        expect(dto.nodes.filter((n) => n.is_end_node)).toHaveLength(1);
    });

    it('asks for the right report type from each recipe', () => {
        const expected: Record<string, string> = {
            admin_monthly_payment_export: 'SUMMARY',
            admin_payment_report_paid: 'PAID',
            admin_payment_report_failed: 'FAILED',
            admin_payment_report_pending: 'PENDING',
            admin_payment_report_abandoned: 'ABANDONED',
            admin_payment_report_due: 'DUE',
        };
        for (const [id, report] of Object.entries(expected)) {
            const recipe = findRecipeById(id)!.recipe;
            const { nodes } = recipe.customGenerator!({ templateName: 'T' } as any);
            const q = nodes.find((n: any) => n.data?.config?.prebuiltKey === 'fetch_monthly_payment_export') as any;
            expect(q.data.config.params.report).toBe(report);
        }
    });

    it('falls back to every ADMIN, Asia/Kolkata and the monthly window when nothing is chosen', () => {
        const recipe = findRecipeById('admin_monthly_payment_export')!.recipe;
        const dto = buildRecipeWorkflow(
            recipe,
            { templateName: 'T', schedule: { frequency: 'monthly', timeOfDay: '08:00', dayOfMonth: 1 } },
            'inst-1',
        );
        expect(dto.schedule?.timezone).toBe('Asia/Kolkata');
        const find = (key: string) =>
            dto.nodes.find((n) => (n.config as any).prebuiltKey === key)!.config as any;
        expect(find('fetch_institute_admin_emails').params).toEqual({ roles: 'ADMIN' });
        expect(find('fetch_monthly_payment_export').params.period).toBe('PREVIOUS_MONTH');
    });

    it('only reads keys the queries actually provide', () => {
        for (const id of PAYMENT_REPORT_RECIPE_IDS) {
            const recipe = findRecipeById(id)!.recipe;
            const { nodes } = recipe.customGenerator!({ templateName: 'T' } as any);
            const used = [...JSON.stringify(nodes).matchAll(/#ctx\['([^']+)'\]/g)].map((m) => m[1]!);
            expect(used.length).toBeGreaterThan(10);
            used.forEach((k) => expect(QUERY_KEYS.has(k), `${id}: ${k}`).toBe(true));
        }
    });
});


describe('WhatsApp channel', () => {
    const recipe = findRecipeById('admin_payment_report_failed')!.recipe;
    const waForm = (over: Record<string, unknown> = {}) => ({
        templateName: 'Payment Status Report',
        schedule: { frequency: 'daily' as const, timeOfDay: '09:00', timezone: 'Asia/Kolkata' },
        whatsapp: {
            templateName: 'payment_status_report',
            vars: { '1': "#ctx['item'].fullName", '2': "#ctx['reportTitle']" },
            params: { '1': 'Name', '2': 'Report' },
            userIds: ['w1', 'w2'],
            roles: ['ADMIN'],
        },
        ...over,
    });

    it('adds a WhatsApp step with its own member list, listed by mobile number', () => {
        const dto = buildRecipeWorkflow(recipe, { ...waForm(), recipientUserIds: ['e1'], recipientRoles: ['ADMIN'] }, 'inst-1');
        const types = dto.nodes.map((n) => n.node_type);
        expect(types).toEqual(['QUERY', 'QUERY', 'SEND_EMAIL', 'QUERY', 'SEND_WHATSAPP']);
        const wa = dto.nodes.find((n) => n.node_type === 'SEND_WHATSAPP')!.config as any;
        expect(wa).toMatchObject({
            templateName: 'payment_status_report',
            on: "#ctx['adminContacts']",
            recipientField: 'mobileNumber',
            templateVars: { '1': "#ctx['item'].fullName", '2': "#ctx['reportTitle']" },
            _templateParams: { '1': 'Name', '2': 'Report' },
        });
        const waFetch = dto.nodes.filter((n) => (n.config as any).prebuiltKey === 'fetch_institute_admin_emails')[1]!
            .config as any;
        expect(waFetch.params).toEqual({ roles: 'ADMIN', userIds: 'w1,w2', contact: 'MOBILE' });
        // The email lookup still lists by email and keeps only its own members.
        const mailFetch = dto.nodes.filter((n) => (n.config as any).prebuiltKey === 'fetch_institute_admin_emails')[0]!
            .config as any;
        expect(mailFetch.params).toEqual({ roles: 'ADMIN', userIds: 'e1' });
        expect(dto.nodes.filter((n) => n.is_end_node)).toHaveLength(1);
    });

    it('sends on WhatsApp only when nobody is ticked for email', () => {
        const dto = buildRecipeWorkflow(recipe, { ...waForm(), recipientUserIds: [] }, 'inst-1');
        expect(dto.nodes.map((n) => n.node_type)).toEqual(['QUERY', 'QUERY', 'SEND_WHATSAPP']);
    });

    it('stays email-only to every ADMIN when no WhatsApp is configured', () => {
        const dto = buildRecipeWorkflow(recipe, { templateName: 'T', schedule: { frequency: 'daily', timeOfDay: '09:00' } }, 'inst-1');
        expect(dto.nodes.map((n) => n.node_type)).toEqual(['QUERY', 'QUERY', 'SEND_EMAIL']);
    });

    it('maps placeholders in the suggested order and previews the message', () => {
        const order = recipe.whatsappSuggestion!.order;
        const mapping = defaultMapping(['1', '2', '3', '4', '5', '6'], order);
        expect(mapping['1']).toBe('adminName');
        expect(mapping['5']).toBe('focusCount');
        expect(isFullyMapped(['1', '2', '3', '4', '5', '6'], mapping)).toBe(true);
        expect(isFullyMapped(['1', '2', '3', '4', '5', '6', '7'], mapping)).toBe(false);
        expect(previewMessage('Hi {{1}}, {{5}} {{7}}', mapping)).toBe('Hi Asha, 9 {{7}}');
    });

    it('builds the WhatsApp config only when every placeholder has a value', () => {
        const base = {
            templateName: 'tpl',
            placeholders: ['1', '2'],
            userIds: ['u1'],
            roles: ['ADMIN'],
        };
        expect(buildWhatsApp({ ...base, mapping: { '1': 'adminName' } })).toBeNull();
        expect(buildWhatsApp({ ...base, mapping: { '1': 'adminName', '2': 'nope' } })).toBeNull();
        expect(buildWhatsApp({ ...base, userIds: [], mapping: { '1': 'adminName', '2': 'periodLabel' } })).toBeNull();
        expect(buildWhatsApp({ ...base, templateName: undefined, mapping: { '1': 'adminName', '2': 'periodLabel' } })).toBeNull();
        const ok = buildWhatsApp({ ...base, mapping: { '1': 'adminName', '2': 'periodLabel' } })!;
        expect(ok.vars).toEqual({ '1': "#ctx['item'].fullName", '2': "#ctx['periodLabel']" });
    });

    it('only reads keys the queries provide, WhatsApp variables included', () => {
        const allowed = new Set([...PAYMENT_REPORT_TEMPLATE_KEYS, 'adminContacts', 'item', 'instituteName']);
        for (const v of PAYMENT_REPORT_VARIABLES) {
            const key = /#ctx\['([^']+)'\]/.exec(v.expr)![1]!;
            expect(allowed.has(key), v.key).toBe(true);
        }
    });
});
