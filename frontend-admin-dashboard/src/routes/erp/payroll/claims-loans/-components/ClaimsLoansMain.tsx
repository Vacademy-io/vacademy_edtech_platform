import { useMemo, useState } from 'react';
import type { ColumnDef } from '@tanstack/react-table';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { Bank, CheckCircle, Plus, Receipt, XCircle } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MoneyCell, formatMoney } from '@/components/design-system/money-cell';
import { MyTable } from '@/components/design-system/table';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { formatDate } from '@/lib/formatters';
import { reportApiError } from '@/lib/report-api-error';
import { useHrRole } from '@/hooks/use-hr-role';
import { humanizeToken } from '@/routes/erp/people/-components/EmployeeFields';
import { SingleFilterChip } from '@/routes/erp/people/-components/SingleFilterChip';
import {
    HrEmptyState,
    HrErrorState,
    HrLoadingRows,
    HrNoAccessCard,
} from '@/routes/erp/people/-components/HrStates';
import {
    MyHrStatusChip,
    type EmployeeLoanDTO,
    type ReimbursementDTO,
} from '@/routes/erp/my-hr/-components/my-hr-shared';
import {
    useDecideClaim,
    useDecideLoan,
    useInstituteClaims,
    useInstituteLoans,
} from '../-hooks/use-claims-loans';
import { DecisionDialog, type Decision } from './DecisionDialog';
import { NewLoanDialog } from './NewLoanDialog';

const CLAIM_STATUSES = ['PENDING', 'APPROVED', 'REJECTED'] as const;
const LOAN_STATUSES = ['PENDING', 'ACTIVE', 'CLOSED', 'REJECTED'] as const;

const asTable = <T,>(rows: T[]) => ({
    content: rows,
    total_pages: 1,
    page_no: 0,
    page_size: rows.length,
    total_elements: rows.length,
    last: true,
});

const EmployeeCell = ({ name, code }: { name?: string; code?: string }) => {
    const { t } = useTranslation('erpClaimsLoansMain');
    return (
        <div className="flex flex-col">
            <span className="truncate text-body font-semibold text-foreground">
                {name || code || t('defaultEmployee')}
            </span>
            {name && code && <span className="text-caption text-muted-foreground">{code}</span>}
        </div>
    );
};

const DecisionButtons = ({ onDecide }: { onDecide: (d: Decision) => void }) => {
    const { t } = useTranslation('erpClaimsLoansMain');
    return (
        <div className="flex items-center gap-2">
            <MyButton
                type="button"
                buttonType="secondary"
                scale="small"
                onClick={() => onDecide('APPROVED')}
            >
                <CheckCircle size={15} className="text-success-600" /> {t('approve')}
            </MyButton>
            <MyButton
                type="button"
                buttonType="text"
                scale="small"
                onClick={() => onDecide('REJECTED')}
            >
                <XCircle size={15} className="text-danger-600" /> {t('reject')}
            </MyButton>
        </div>
    );
};

/**
 * Claims & Loans — the admin side of what employees raise in My HR → Claims.
 *
 * Both tabs open on PENDING: that is the only state with work in it. Approved
 * claims are paid with the next payroll run; approved loans start an EMI that
 * payroll deducts every month until the balance is zero.
 */
export const ClaimsLoansMain = () => {
    const { t } = useTranslation('erpClaimsLoansMain');
    const { isHrStaff } = useHrRole();

    if (!isHrStaff) return <HrNoAccessCard />;

    return (
        <div className="flex flex-col gap-5">
            <div className="flex flex-col gap-1">
                <h2 className="text-h2-semibold text-foreground">{t('heading')}</h2>
                <p className="max-w-3xl text-body text-muted-foreground">{t('description')}</p>
            </div>
            <Tabs defaultValue="claims" className="flex flex-col gap-2">
                <TabsList className="h-auto w-full flex-wrap justify-start sm:w-fit">
                    <TabsTrigger value="claims">{t('tabs.claims')}</TabsTrigger>
                    <TabsTrigger value="loans">{t('tabs.loans')}</TabsTrigger>
                </TabsList>
                <TabsContent value="claims" className="mt-4 flex flex-col gap-4">
                    <ClaimsTab />
                </TabsContent>
                <TabsContent value="loans" className="mt-4 flex flex-col gap-4">
                    <LoansTab />
                </TabsContent>
            </Tabs>
        </div>
    );
};

// ───────────────────────── Claims ─────────────────────────

const ClaimsTab = () => {
    const { t } = useTranslation('erpClaimsLoansMain');
    const [status, setStatus] = useState<string>('PENDING');
    const [pending, setPending] = useState<{ claim: ReimbursementDTO; decision: Decision } | null>(
        null
    );
    const query = useInstituteClaims(status);
    const decide = useDecideClaim();
    const rows = useMemo(() => query.data ?? [], [query.data]);

    const columns = useMemo<ColumnDef<ReimbursementDTO>[]>(() => {
        const base: ColumnDef<ReimbursementDTO>[] = [
            {
                id: 'employee',
                header: t('columns.employee'),
                size: 200,
                cell: ({ row }) => (
                    <EmployeeCell
                        name={row.original.employee_name}
                        code={row.original.employee_code}
                    />
                ),
            },
            {
                id: 'type',
                header: t('columns.type'),
                size: 120,
                cell: ({ row }) => (
                    <span className="text-body text-foreground">
                        {humanizeToken(row.original.type) || '—'}
                    </span>
                ),
            },
            {
                id: 'amount',
                header: t('columns.amount'),
                size: 130,
                cell: ({ row }) => (
                    <MoneyCell
                        value={row.original.amount ?? null}
                        currency={row.original.currency}
                        className="text-start font-medium"
                    />
                ),
            },
            {
                id: 'spent',
                header: t('columns.spentOn'),
                size: 120,
                cell: ({ row }) => (
                    <span className="text-body text-foreground">
                        {row.original.expense_date ? formatDate(row.original.expense_date) : '—'}
                    </span>
                ),
            },
            {
                id: 'description',
                header: t('columns.description'),
                size: 280,
                cell: ({ row }) => (
                    <span className="line-clamp-2 text-body text-muted-foreground">
                        {row.original.description || '—'}
                    </span>
                ),
            },
        ];
        if (status === 'PENDING') {
            base.push({
                id: 'actions',
                header: t('columns.decision'),
                size: 190,
                cell: ({ row }) => (
                    <DecisionButtons
                        onDecide={(decision) => setPending({ claim: row.original, decision })}
                    />
                ),
            });
        } else {
            base.push({
                id: 'outcome',
                header: t('columns.outcome'),
                size: 220,
                cell: ({ row }) => (
                    <div className="flex flex-col gap-1">
                        <MyHrStatusChip status={row.original.status} />
                        <span className="truncate text-caption text-muted-foreground">
                            {row.original.status === 'REJECTED'
                                ? row.original.rejection_reason || ''
                                : row.original.paid_in_payroll
                                  ? t('claimPaid')
                                  : t('claimToBePaid')}
                        </span>
                    </div>
                ),
            });
        }
        return base;
    }, [status, t]);

    const claim = pending?.claim;
    const isReject = pending?.decision === 'REJECTED';

    return (
        <>
            <div className="flex flex-wrap items-center gap-3">
                <SingleFilterChip
                    label={t('statusFilterLabel')}
                    options={CLAIM_STATUSES.map((s) => ({ id: s, label: humanizeToken(s) }))}
                    value={status}
                    onChange={(next) => setStatus(next ?? 'PENDING')}
                />
                <span className="text-caption text-muted-foreground">
                    {t('claimsCount', {
                        count: rows.length,
                        status: humanizeToken(status).toLowerCase(),
                    })}
                </span>
            </div>
            {query.isLoading ? (
                <HrLoadingRows rows={4} />
            ) : query.isError ? (
                <HrErrorState message={t('claimsLoadError')} onRetry={() => void query.refetch()} />
            ) : rows.length === 0 ? (
                <HrEmptyState
                    icon={<Receipt size={36} className="text-muted-foreground" />}
                    title={status === 'PENDING' ? t('emptyClaimsPending') : t('emptyOther')}
                    description={t('emptyClaimsDescription')}
                />
            ) : (
                <MyTable<ReimbursementDTO>
                    data={asTable(rows)}
                    columns={columns}
                    isLoading={false}
                    error={null}
                    currentPage={0}
                    scrollable
                />
            )}
            <DecisionDialog
                open={!!pending}
                onOpenChange={(open) => !open && setPending(null)}
                decision={pending?.decision ?? 'APPROVED'}
                heading={isReject ? t('dialog.rejectClaim') : t('dialog.approveClaim')}
                confirmLabel={isReject ? t('dialog.rejectClaim') : t('dialog.approveClaim')}
                notice={isReject ? t('dialog.rejectClaimNotice') : t('dialog.approveClaimNotice')}
                summary={
                    claim && (
                        <>
                            <p className="text-body font-semibold text-foreground">
                                {claim.employee_name || claim.employee_code || t('defaultEmployee')}
                            </p>
                            <p className="text-subtitle font-semibold text-foreground">
                                {formatMoney(claim.amount ?? null, claim.currency ?? 'INR')}
                                <span className="ms-2 text-caption font-normal text-muted-foreground">
                                    {humanizeToken(claim.type)}
                                    {claim.expense_date
                                        ? ` · ${formatDate(claim.expense_date)}`
                                        : ''}
                                </span>
                            </p>
                            {claim.description && (
                                <p className="text-body text-foreground">“{claim.description}”</p>
                            )}
                        </>
                    )
                }
                onConfirm={async (reason) => {
                    if (!claim?.id || !pending) return;
                    try {
                        await decide.mutateAsync({
                            id: claim.id,
                            decision: pending.decision,
                            reason,
                        });
                        toast.success(
                            isReject ? t('toasts.claimRejected') : t('toasts.claimApproved')
                        );
                        setPending(null);
                    } catch (error) {
                        reportApiError(error, {
                            feature: 'erp-claims',
                            tags: { action: isReject ? 'reject-claim' : 'approve-claim' },
                            fallbackMessage: t('toasts.saveFailed'),
                        });
                    }
                }}
            />
        </>
    );
};

// ───────────────────────── Loans ─────────────────────────

const LoansTab = () => {
    const { t } = useTranslation('erpClaimsLoansMain');
    const { isHrAdmin } = useHrRole();
    const [status, setStatus] = useState<string>('PENDING');
    const [newOpen, setNewOpen] = useState(false);
    const [pending, setPending] = useState<{ loan: EmployeeLoanDTO; decision: Decision } | null>(
        null
    );
    const query = useInstituteLoans(status);
    const decide = useDecideLoan();
    const rows = useMemo(() => query.data ?? [], [query.data]);

    const columns = useMemo<ColumnDef<EmployeeLoanDTO>[]>(() => {
        const base: ColumnDef<EmployeeLoanDTO>[] = [
            {
                id: 'employee',
                header: t('columns.employee'),
                size: 200,
                cell: ({ row }) => (
                    <EmployeeCell
                        name={row.original.employee_name}
                        code={row.original.employee_code}
                    />
                ),
            },
            {
                id: 'type',
                header: t('columns.type'),
                size: 140,
                cell: ({ row }) => (
                    <span className="text-body text-foreground">
                        {humanizeToken(row.original.loan_type) || '—'}
                    </span>
                ),
            },
            {
                id: 'amount',
                header: t('columns.amount'),
                size: 130,
                cell: ({ row }) => (
                    <MoneyCell
                        value={row.original.principal_amount ?? null}
                        currency={row.original.currency}
                        className="text-start font-medium"
                    />
                ),
            },
            {
                id: 'repayment',
                header: t('columns.repayment'),
                size: 200,
                cell: ({ row }) => (
                    <div className="flex flex-col text-caption">
                        <span className="text-foreground">
                            {t('emiLine', {
                                emi: formatMoney(
                                    row.original.emi_amount ?? null,
                                    row.original.currency ?? 'INR'
                                ),
                                count: row.original.tenure_months ?? 0,
                            })}
                        </span>
                        <span className="text-muted-foreground">
                            {Number(row.original.interest_rate ?? 0) > 0
                                ? t('interestLine', { rate: Number(row.original.interest_rate) })
                                : t('noInterest')}
                        </span>
                    </div>
                ),
            },
            {
                id: 'start',
                header: t('columns.starts'),
                size: 110,
                cell: ({ row }) => (
                    <span className="text-body text-foreground">
                        {row.original.start_month && row.original.start_year
                            ? `${String(row.original.start_month).padStart(2, '0')}/${row.original.start_year}`
                            : '—'}
                    </span>
                ),
            },
        ];
        if (status === 'ACTIVE' || status === 'CLOSED') {
            base.push({
                id: 'balance',
                header: t('columns.balance'),
                size: 130,
                cell: ({ row }) => (
                    <MoneyCell
                        value={row.original.balance_amount ?? null}
                        currency={row.original.currency}
                        className="text-start"
                    />
                ),
            });
        }
        base.push({
            id: 'notes',
            header: t('columns.notes'),
            size: 220,
            cell: ({ row }) => (
                <span className="line-clamp-2 text-body text-muted-foreground">
                    {(row.original.status === 'REJECTED'
                        ? row.original.rejection_reason
                        : row.original.notes) || '—'}
                </span>
            ),
        });
        if (status === 'PENDING' && isHrAdmin) {
            base.push({
                id: 'actions',
                header: t('columns.decision'),
                size: 190,
                cell: ({ row }) => (
                    <DecisionButtons
                        onDecide={(decision) => setPending({ loan: row.original, decision })}
                    />
                ),
            });
        } else if (status !== 'PENDING') {
            base.push({
                id: 'status',
                header: t('columns.outcome'),
                size: 110,
                cell: ({ row }) => <MyHrStatusChip status={row.original.status} />,
            });
        }
        return base;
    }, [isHrAdmin, status, t]);

    const loan = pending?.loan;
    const isReject = pending?.decision === 'REJECTED';
    const currency = loan?.currency ?? 'INR';

    return (
        <>
            <div className="flex flex-wrap items-center justify-between gap-3">
                <div className="flex flex-wrap items-center gap-3">
                    <SingleFilterChip
                        label={t('statusFilterLabel')}
                        options={LOAN_STATUSES.map((s) => ({ id: s, label: humanizeToken(s) }))}
                        value={status}
                        onChange={(next) => setStatus(next ?? 'PENDING')}
                    />
                    <span className="text-caption text-muted-foreground">
                        {t('loansCount', {
                            count: rows.length,
                            status: humanizeToken(status).toLowerCase(),
                        })}
                    </span>
                </div>
                {isHrAdmin && (
                    <MyButton
                        type="button"
                        buttonType="primary"
                        scale="medium"
                        onClick={() => setNewOpen(true)}
                    >
                        <Plus size={16} /> {t('newLoan')}
                    </MyButton>
                )}
            </div>
            {query.isLoading ? (
                <HrLoadingRows rows={4} />
            ) : query.isError ? (
                <HrErrorState message={t('loansLoadError')} onRetry={() => void query.refetch()} />
            ) : rows.length === 0 ? (
                <HrEmptyState
                    icon={<Bank size={36} className="text-muted-foreground" />}
                    title={status === 'PENDING' ? t('emptyLoansPending') : t('emptyOther')}
                    description={t('emptyLoansDescription')}
                />
            ) : (
                <MyTable<EmployeeLoanDTO>
                    data={asTable(rows)}
                    columns={columns}
                    isLoading={false}
                    error={null}
                    currentPage={0}
                    scrollable
                />
            )}
            {!isHrAdmin && (
                <p className="text-caption text-muted-foreground">{t('loansAdminOnly')}</p>
            )}

            <NewLoanDialog
                open={newOpen}
                onOpenChange={setNewOpen}
                onCreated={() => setStatus('PENDING')}
            />
            <DecisionDialog
                open={!!pending}
                onOpenChange={(open) => !open && setPending(null)}
                decision={pending?.decision ?? 'APPROVED'}
                heading={isReject ? t('dialog.rejectLoan') : t('dialog.approveLoan')}
                confirmLabel={isReject ? t('dialog.rejectLoan') : t('dialog.approveLoan')}
                notice={
                    isReject
                        ? t('dialog.rejectLoanNotice')
                        : t('dialog.approveLoanNotice', {
                              emi: formatMoney(loan?.emi_amount ?? null, currency),
                              count: loan?.tenure_months ?? 0,
                              start:
                                  loan?.start_month && loan?.start_year
                                      ? `${String(loan.start_month).padStart(2, '0')}/${loan.start_year}`
                                      : '—',
                          })
                }
                summary={
                    loan && (
                        <>
                            <p className="text-body font-semibold text-foreground">
                                {loan.employee_name || loan.employee_code || t('defaultEmployee')}
                            </p>
                            <p className="text-subtitle font-semibold text-foreground">
                                {formatMoney(loan.principal_amount ?? null, currency)}
                                <span className="ms-2 text-caption font-normal text-muted-foreground">
                                    {humanizeToken(loan.loan_type)}
                                </span>
                            </p>
                            {loan.notes && (
                                <p className="text-body text-foreground">“{loan.notes}”</p>
                            )}
                        </>
                    )
                }
                onConfirm={async (reason) => {
                    if (!loan?.id || !pending) return;
                    try {
                        await decide.mutateAsync({
                            id: loan.id,
                            decision: pending.decision,
                            reason,
                        });
                        toast.success(
                            isReject ? t('toasts.loanRejected') : t('toasts.loanApproved')
                        );
                        setPending(null);
                    } catch (error) {
                        reportApiError(error, {
                            feature: 'erp-loans',
                            tags: { action: isReject ? 'reject-loan' : 'approve-loan' },
                            fallbackMessage: t('toasts.saveFailed'),
                        });
                    }
                }}
            />
        </>
    );
};
