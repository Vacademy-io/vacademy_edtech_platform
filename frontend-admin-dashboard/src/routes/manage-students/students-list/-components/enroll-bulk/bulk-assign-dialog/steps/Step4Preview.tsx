import { BulkAssignResponse, SelectedPackageSession } from '../../../../-types/bulk-assign-types';
import { cn } from '@/lib/utils';
import { formatNumber, formatDate } from '@/lib/formatters';
import { adminCouponErrorMessage } from '@/services/admin-discounts';
import { CheckCircle, XCircle, SkipForward } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { TFunction } from 'i18next';
import {
    getTerminology,
    getTerminologyPlural,
} from '@/components/common/layout-container/sidebar/utils';
import {
    ContentTerms,
    RoleTerms,
    SystemTerms,
} from '@/routes/settings/-components/NamingSettings';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';

interface Props {
    previewResponse: BulkAssignResponse;
    selectedPackageSessions: SelectedPackageSession[];
}

const buildStatusConfig = (t: TFunction) =>
    ({
        SUCCESS: {
            label: t('status.willEnroll'),
            icon: CheckCircle,
            className: 'text-success-700 bg-success-50',
            iconClass: 'text-success-500',
        },
        SKIPPED: {
            label: t('status.willSkip'),
            icon: SkipForward,
            className: 'text-warning-700 bg-warning-50',
            iconClass: 'text-warning-500',
        },
        FAILED: {
            label: t('status.willFail'),
            icon: XCircle,
            className: 'text-danger-700 bg-danger-50',
            iconClass: 'text-danger-500',
        },
    }) as const;

/** Human labels for `action_taken` — never show the raw enum value to the admin. */
const buildActionTakenLabels = (t: TFunction): Record<string, string> => ({
    CREATED: t('table.actionTaken.created'),
    RE_ENROLLED: t('table.actionTaken.reEnrolled'),
    NONE: t('table.emptyValue'),
});

const fmtAmount = (n: number | null | undefined): string =>
    n == null ? '' : formatNumber(n, { minimumFractionDigits: 0, maximumFractionDigits: 2 });

/**
 * The backend reports an invite whose payment option has no plan as
 * "Config resolution failed: No active PaymentPlan found for PaymentOption=<uuid>",
 * which tells nobody what to do about it. Everything else is passed through untouched
 * rather than guessed at.
 */
const explainFailure = (message: string, tr: (k: string) => string): string =>
    /No active PaymentPlan found/i.test(message)
        ? tr('noPlanConfigured')
        : adminCouponErrorMessage(message.trim()) ?? message;

/** "15 Oct 2026" from a YYYY-MM-DD date, without a timezone shift. */
const fmtScheduleDate = (iso: string) => {
    const [y, m, d] = iso.split('-').map(Number);
    if (!y || !m || !d) return iso;
    return formatDate(new Date(y, m - 1, d));
};

/** The admission package as the backend split it: courses, totals and the package installments. */
const PackageSummary = ({
    pkg,
    courseName,
}: {
    pkg: NonNullable<BulkAssignResponse['admission_package']>;
    courseName: (packageSessionId: string) => string;
}) => {
    const { t } = useTranslation('manageStudentsAdmissionPackage');
    const money = (n: number) => `₹${fmtAmount(n)}`;
    // Package installments: every course's part of each due date, to pay (after discount).
    const byDate = new Map<string, number>();
    for (const c of pkg.courses) {
        for (const r of c.rows) {
            byDate.set(r.due_date, (byDate.get(r.due_date) ?? 0) + (r.amount - r.discount));
        }
    }
    const installments = [...byDate.entries()].sort(([a], [b]) => a.localeCompare(b));
    return (
        <div className="rounded-lg border border-primary-200 bg-primary-50/40 p-4">
            <p className="mb-2 text-sm font-semibold text-neutral-800">{t('preview.heading')}</p>
            <Table compact>
                <TableHeader className="bg-neutral-50">
                    <TableRow>
                        <TableHead>{t('preview.course')}</TableHead>
                        <TableHead className="text-end">{t('preview.fee')}</TableHead>
                        <TableHead className="text-end">{t('preview.discount')}</TableHead>
                        <TableHead className="text-end">{t('preview.toPay')}</TableHead>
                        <TableHead className="text-end">{t('preview.paidNow')}</TableHead>
                    </TableRow>
                </TableHeader>
                <TableBody>
                    {pkg.courses.map((c) => (
                        <TableRow key={c.package_session_id}>
                            <TableCell>{courseName(c.package_session_id)}</TableCell>
                            <TableCell className="text-end">{money(c.fee)}</TableCell>
                            <TableCell className="text-end">
                                {c.discount > 0 ? `−${money(c.discount)}` : '—'}
                            </TableCell>
                            <TableCell className="text-end">{money(c.net)}</TableCell>
                            <TableCell className="text-end">
                                {c.paid_at_admission > 0 ? money(c.paid_at_admission) : '—'}
                            </TableCell>
                        </TableRow>
                    ))}
                    <TableRow className="font-semibold">
                        <TableCell>{t('preview.total')}</TableCell>
                        <TableCell className="text-end">{money(pkg.fee_total)}</TableCell>
                        <TableCell className="text-end">
                            {pkg.discount_total > 0 ? `−${money(pkg.discount_total)}` : '—'}
                        </TableCell>
                        <TableCell className="text-end">{money(pkg.net_total)}</TableCell>
                        <TableCell className="text-end">
                            {pkg.paid_at_admission > 0 ? money(pkg.paid_at_admission) : '—'}
                        </TableCell>
                    </TableRow>
                </TableBody>
            </Table>
            <p className="mt-2 text-xs text-neutral-600">
                {t('preview.installments', {
                    list: installments.map(([d, amt]) => `${fmtScheduleDate(d)} ${money(amt)}`).join(' · '),
                })}
            </p>
            {pkg.paid_at_admission > 0 && <p className="mt-1 text-xs text-neutral-500">{t('preview.receipt')}</p>}
        </div>
    );
};

export const Step4Preview = ({ previewResponse, selectedPackageSessions }: Props) => {
    const { t } = useTranslation('manageStudentsStep4Preview');
    const { summary, results } = previewResponse;
    const courseMap = Object.fromEntries(
        selectedPackageSessions.map((ps) => [ps.packageSessionId, ps])
    );

    const courseTerm = getTerminology(ContentTerms.Course, SystemTerms.Course);
    const levelTerm = getTerminology(ContentTerms.Level, SystemTerms.Level);
    const learnerTerm = getTerminology(RoleTerms.Learner, SystemTerms.Learner);
    const learnersTerm = getTerminologyPlural(RoleTerms.Learner, SystemTerms.Learner);

    const statusConfig = buildStatusConfig(t);
    const actionTakenLabels = buildActionTakenLabels(t);
    const emptyValue = t('table.emptyValue');
    // Price columns only when an admin discount is in play for at least one row.
    const showPricing = results.some((r) => (r.discount_amount ?? 0) > 0);

    return (
        <div className="flex flex-col gap-5 px-6 py-5">
            {/* Summary banner */}
            <StatStrip compact className="grid-cols-4">
                <Stat label={t('cards.total')} value={summary.total_requested} />
                <Stat label={t('status.willEnroll')} value={summary.successful} />
                <Stat label={t('status.willSkip')} value={summary.skipped} />
                <Stat label={t('status.willFail')} value={summary.failed} tone="danger" />
            </StatStrip>

            {previewResponse.admission_package && (
                <PackageSummary
                    pkg={previewResponse.admission_package}
                    courseName={(id) => courseMap[id]?.courseName ?? id}
                />
            )}

            {summary.re_enrolled > 0 && (
                <div className="rounded-md border border-neutral-200 bg-neutral-50 px-4 py-2 text-sm text-neutral-700">
                    <strong>{summary.re_enrolled}</strong>{' '}
                    {t('reenrolledBanner', {
                        count: summary.re_enrolled,
                        term: (summary.re_enrolled !== 1
                            ? learnersTerm
                            : learnerTerm
                        ).toLowerCase(),
                    })}
                </div>
            )}

            {/* Sub-org destinations, so the admin can confirm the organisation + role
                choice before the enrollment is actually written. */}
            {selectedPackageSessions.some((ps) => ps.isOrgAssociated) && (
                <div className="rounded-md border border-neutral-200 bg-neutral-50 px-4 py-2.5">
                    <p className="mb-1.5 text-xs font-semibold text-neutral-600">
                        {t('subOrg.heading')}
                    </p>
                    <ul className="flex flex-col gap-1">
                        {selectedPackageSessions
                            .filter((ps) => ps.isOrgAssociated)
                            .map((ps) => (
                                <li
                                    key={ps.packageSessionId}
                                    className="flex flex-wrap items-center gap-x-2 text-xs text-neutral-600"
                                >
                                    <span className="font-medium text-neutral-700">
                                        {ps.courseName}
                                    </span>
                                    <span className="text-neutral-500">→</span>
                                    <span>
                                        {ps.subOrgSkipped
                                            ? t('subOrg.noLink')
                                            : ps.subOrgName ||
                                              (ps.newSubOrg?.name
                                                  ? t('subOrg.newSuffix', {
                                                        name: ps.newSubOrg.name,
                                                    })
                                                  : t('subOrg.notSelected'))}
                                    </span>
                                    {!ps.subOrgSkipped && (
                                        <span className="rounded-full bg-white px-2 py-0.5 text-caption font-medium text-neutral-600 ring-1 ring-inset ring-neutral-200">
                                            {ps.subOrgRole === 'ADMIN_ONLY'
                                                ? t('subOrg.role.adminOnly')
                                                : ps.subOrgRole === 'ADMIN'
                                                  ? t('subOrg.role.admin', { term: learnerTerm })
                                                  : t('subOrg.role.staff', { term: learnerTerm })}
                                        </span>
                                    )}
                                </li>
                            ))}
                    </ul>
                </div>
            )}

            {summary.successful === 0 && summary.re_enrolled === 0 && (
                <div className="rounded-md border border-warning-200 bg-warning-50 px-4 py-2 text-sm text-warning-700">
                    {t('emptyState', { term: learnersTerm.toLowerCase() })}
                </div>
            )}

            {/* Results table */}
            <div className="overflow-hidden rounded-xl border border-neutral-200">
                <Table>
                    <TableHeader className="bg-neutral-50">
                        <TableRow>
                            <TableHead>
                                {learnerTerm}
                            </TableHead>
                            <TableHead>
                                {courseTerm} / {levelTerm}
                            </TableHead>
                            <TableHead>
                                {t('table.headers.action')}
                            </TableHead>
                            <TableHead>
                                {t('table.headers.status')}
                            </TableHead>
                            {showPricing && (
                                <>
                                    <TableHead className="text-end">
                                        {t('table.headers.gross', { defaultValue: 'Price' })}
                                    </TableHead>
                                    <TableHead className="text-end">
                                        {t('table.headers.discount', { defaultValue: 'Discount' })}
                                    </TableHead>
                                    <TableHead className="text-end">
                                        {t('table.headers.net', { defaultValue: 'Net' })}
                                    </TableHead>
                                </>
                            )}
                            <TableHead>
                                {t('table.headers.note')}
                            </TableHead>
                        </TableRow>
                    </TableHeader>
                    <TableBody>
                        {results.map((r, idx) => {
                            const config = statusConfig[r.status];
                            const Icon = config.icon;
                            const course = courseMap[r.package_session_id];
                            return (
                                <TableRow key={idx}>
                                    <TableCell>
                                        <p className="font-medium text-neutral-800">
                                            {r.user_email || r.user_id || emptyValue}
                                        </p>
                                    </TableCell>
                                    <TableCell className="text-neutral-600">
                                        {course
                                            ? `${course.courseName} / ${course.levelName}`
                                            : r.package_session_id}
                                    </TableCell>
                                    <TableCell className="text-neutral-600">
                                        {(r.action_taken && actionTakenLabels[r.action_taken]) ||
                                            emptyValue}
                                    </TableCell>
                                    <TableCell>
                                        <span
                                            className={cn(
                                                'inline-flex items-center gap-1 rounded-full px-2 py-0.5 text-caption font-medium',
                                                config.className
                                            )}
                                        >
                                            <Icon
                                                size={12}
                                                className={config.iconClass}
                                            />
                                            {config.label}
                                        </span>
                                    </TableCell>
                                    {showPricing && (
                                        <>
                                            <TableCell className="text-end text-neutral-600">
                                                {r.gross_amount != null
                                                    ? fmtAmount(r.gross_amount)
                                                    : emptyValue}
                                            </TableCell>
                                            <TableCell className="text-end">
                                                {(r.discount_amount ?? 0) > 0
                                                    ? `−${fmtAmount(r.discount_amount)}`
                                                    : emptyValue}
                                            </TableCell>
                                            <TableCell className="text-end font-medium">
                                                {r.net_amount != null
                                                    ? fmtAmount(r.net_amount)
                                                    : emptyValue}
                                            </TableCell>
                                        </>
                                    )}
                                    <TableCell className="text-caption text-neutral-500">
                                        {r.payment_option_type === 'CPO' ? (
                                            <div className="flex flex-col gap-0.5">
                                                <span className="font-medium text-amber-700">
                                                    {t('table.cpo.badge')}
                                                    {r.cpo_installment_count != null
                                                        ? t('table.cpo.installments', {
                                                              count: r.cpo_installment_count,
                                                          })
                                                        : ''}
                                                    {r.cpo_total_amount != null
                                                        ? t('table.cpo.totalAmount', {
                                                              amount: r.cpo_total_amount,
                                                          })
                                                        : ''}
                                                </span>
                                                {r.cpo_schedule &&
                                                    r.cpo_schedule.installments.length > 0 && (
                                                        <span className="text-neutral-500">
                                                            {t('table.cpo.schedule', {
                                                                count: r.cpo_schedule.installments.length,
                                                                first: fmtScheduleDate(
                                                                    r.cpo_schedule.installments[0]!.due_date
                                                                ),
                                                                last: fmtScheduleDate(
                                                                    r.cpo_schedule.installments[
                                                                        r.cpo_schedule.installments.length - 1
                                                                    ]!.due_date
                                                                ),
                                                            })}
                                                        </span>
                                                    )}
                                                <span className="text-neutral-500">
                                                    {r.cpo_initial_payment_mode === 'OFFLINE' &&
                                                    r.cpo_initial_payment_amount
                                                        ? t('table.cpo.recordingNow', {
                                                              amount: r.cpo_initial_payment_amount,
                                                          })
                                                        : t('table.cpo.noInitialPayment')}
                                                </span>
                                                {r.message && (
                                                    <span className="text-neutral-500">
                                                        {explainFailure(r.message, t)}
                                                    </span>
                                                )}
                                            </div>
                                        ) : (
                                            (r.message && explainFailure(r.message, t)) ||
                                            emptyValue
                                        )}
                                    </TableCell>
                                </TableRow>
                            );
                        })}
                    </TableBody>
                </Table>
            </div>
        </div>
    );
};
