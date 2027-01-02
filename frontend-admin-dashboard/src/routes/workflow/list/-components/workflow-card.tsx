import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { codeToWords, formatDate, formatDateTime, formatRelative } from '@/lib/formatters';
import { WorkflowStatusBadge } from '@/routes/workflow/-components/workflow-status-badge';
import type { Workflow } from '@/types/workflow/workflow-types';

const SCHEDULES_SHOWN = 3;

/** "0 0 9 * * ?" in words: "Every day at 9:00 AM". An expression it cannot read stays as it is. */
function cronInWords(expr: string, t: TFunction): string {
    const parts = expr.trim().split(/\s+/);
    if (parts.length < 6) return expr;
    const [sec, min, hour, dom, mon, dow] = parts as [
        string,
        string,
        string,
        string,
        string,
        string,
    ];

    const to12h = (h: number, m: number) => {
        const period = h >= 12 ? t('cron.pm') : t('cron.am');
        const h12 = h % 12 === 0 ? 12 : h % 12;
        const mm = m.toString().padStart(2, '0');
        return `${h12}:${mm} ${period}`;
    };

    const isStar = (v: string) => v === '*' || v === '?';
    const nMin = parseInt(min, 10);
    const nHour = parseInt(hour, 10);
    if (!Number.isNaN(nMin) && !Number.isNaN(nHour) && sec === '0') {
        const timeStr = to12h(nHour, nMin);
        if (isStar(dom) && isStar(mon) && isStar(dow)) {
            return t('cron.everyDayAt', { time: timeStr });
        }
        const dowNames: Record<string, string> = {
            SUN: t('cron.days.sunday'),
            MON: t('cron.days.monday'),
            TUE: t('cron.days.tuesday'),
            WED: t('cron.days.wednesday'),
            THU: t('cron.days.thursday'),
            FRI: t('cron.days.friday'),
            SAT: t('cron.days.saturday'),
            '1': t('cron.days.sunday'),
            '2': t('cron.days.monday'),
            '3': t('cron.days.tuesday'),
            '4': t('cron.days.wednesday'),
            '5': t('cron.days.thursday'),
            '6': t('cron.days.friday'),
            '7': t('cron.days.saturday'),
        };
        if (!isStar(dow)) {
            const days = dow
                .split(',')
                .map((d) => dowNames[d] || d)
                .join(', ');
            return t('cron.everyDaysAt', { days, time: timeStr });
        }
        if (!isStar(dom) && isStar(mon)) {
            return t('cron.onDayOfEveryMonthAt', { day: dom, time: timeStr });
        }
        const monNames: Record<string, string> = {
            JAN: t('cron.months.january'),
            FEB: t('cron.months.february'),
            MAR: t('cron.months.march'),
            APR: t('cron.months.april'),
            MAY: t('cron.months.may'),
            JUN: t('cron.months.june'),
            JUL: t('cron.months.july'),
            AUG: t('cron.months.august'),
            SEP: t('cron.months.september'),
            OCT: t('cron.months.october'),
            NOV: t('cron.months.november'),
            DEC: t('cron.months.december'),
        };
        if (!isStar(dom) && !isStar(mon)) {
            const months = mon
                .split(',')
                .map((m) => monNames[m] || m)
                .join(', ');
            return t('cron.onDayOfMonthsAt', { day: dom, months, time: timeStr });
        }
        if (isStar(dom) && !isStar(mon)) {
            const months = mon
                .split(',')
                .map((m) => monNames[m] || m)
                .join(', ');
            return t('cron.everyDayOfMonthsAt', { months, time: timeStr });
        }
    }
    return expr;
    }

/** The API may send a space instead of the ISO "T", which Safari refuses to read. */
const isoTime = (value: string | null | undefined) => (value ?? '').replace(' ', 'T');

/** What starts it, one line per schedule or trigger. */
function startLines(workflow: Workflow, t: TFunction): string[] {
    if (workflow.workflow_type === 'SCHEDULED') {
        const schedules = workflow.schedules ?? [];
        if (schedules.length === 0) return [t('noScheduleAdded')];
        const lines = schedules
            .slice(0, SCHEDULES_SHOWN)
            .map((s) =>
                [
                    s.cron_expression
                        ? cronInWords(s.cron_expression, t)
                        : codeToWords(s.schedule_type),
                    s.timezone && `(${s.timezone})`,
                    s.last_run_at && t('lastRun', { time: formatDateTime(isoTime(s.last_run_at)) }),
                    s.next_run_at && t('nextRun', { time: formatDateTime(isoTime(s.next_run_at)) }),
                ]
                    .filter(Boolean)
                    .join(' · ')
            );
        const more = schedules.length - lines.length;
        return more > 0 ? [...lines, t('andMore', { count: more })] : lines;
    }
    const trigger = workflow.trigger;
    if (!trigger) return [t('noTriggerDetails')];
    const off = trigger.trigger_status && trigger.trigger_status !== 'ACTIVE';
    return [
        [
            trigger.trigger_event_name &&
                `${t('trigger')}: ${codeToWords(trigger.trigger_event_name)}`,
            trigger.event_applied_type &&
                t('appliesTo', { type: codeToWords(trigger.event_applied_type) }),
            off && codeToWords(trigger.trigger_status),
            trigger.trigger_description,
        ]
            .filter(Boolean)
            .join(' · '),
    ].filter(Boolean);
}

/** One workflow in the list: its name, what it is for, what starts it, and whether it is live. */
export function WorkflowRow({ workflow }: { workflow: Workflow }) {
    const { t } = useTranslation('workflowCard');
    return (
        <li className="relative flex flex-col gap-x-8 gap-y-2 px-4 py-4 transition-colors hover:bg-neutral-50 sm:flex-row sm:items-start sm:justify-between md:px-5">
            <div className="min-w-0 max-w-prose">
                <h2 className="text-body font-semibold text-neutral-900">
                    <Link
                        to="/workflow/$workflowId"
                        params={{ workflowId: workflow.id }}
                        className="outline-none after:absolute after:inset-0 focus-visible:after:ring-2 focus-visible:after:ring-inset focus-visible:after:ring-ring"
                    >
                        {workflow.name}
                    </Link>
                </h2>
                {workflow.description && (
                    <p className="mt-0.5 line-clamp-2 text-pretty text-body text-neutral-600">
                        {workflow.description}
                    </p>
                )}
                {startLines(workflow, t).map((line) => (
                    <p key={line} className="mt-1 break-words text-caption text-neutral-600">
                        {line}
                    </p>
                ))}
            </div>
            <div className="flex shrink-0 flex-wrap items-center gap-x-3 gap-y-1 text-caption text-neutral-500 sm:flex-col sm:items-end">
                <WorkflowStatusBadge status={workflow.status} />
                <span>
                    {t('updated', {
                        time: formatRelative(isoTime(workflow.updated_at)) || t('unknownDate'),
                    })}
                </span>
                <span>
                    {t('created', {
                        time: formatDate(isoTime(workflow.created_at)) || t('unknownDate'),
                    })}
                </span>
            </div>
        </li>
    );
}
