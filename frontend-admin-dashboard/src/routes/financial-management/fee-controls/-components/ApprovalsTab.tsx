/**
 * Approvals: the concession requests and refund requests waiting for the signed-in user's
 * decision, in one place. A request this user raised is listed but cannot be decided by them.
 */
import { useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import type { ColumnDef } from '@tanstack/react-table';
import { ArrowUUpLeft, Check, X } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyPagination } from '@/components/design-system/pagination';
import { MyTable } from '@/components/design-system/table';
import {
    AlertDialog,
    AlertDialogAction,
    AlertDialogCancel,
    AlertDialogContent,
    AlertDialogDescription,
    AlertDialogFooter,
    AlertDialogHeader,
    AlertDialogTitle,
} from '@/components/ui/alert-dialog';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import {
    FEE_CONTROLS_NS,
    LoadFailed,
    NothingHere,
    money,
    refusalText,
    useFeeRefusalToast,
    whenText,
} from '@/components/fee-controls/parts';
import { currentUserId, usePendingApprovals } from '@/components/fee-controls/useFeeControls';
import { useUserNames } from '@/routes/announcement/history/-hooks/useRecipientNames';
import { useClientPage } from '@/routes/settings/-components/ClassroomPanels/TableParts';
import {
    getPendingAdjustmentsQueryKey,
    retractAdjustment,
    reviewAdjustment,
} from '@/services/manage-finances';
import {
    PENDING_APPROVALS_QUERY_KEY,
    REFUNDS_QUERY_KEY,
    decideRefund,
    withdrawRefund,
    type FeeRefund,
    type PendingConcession,
} from '@/services/fee-controls';
import { useCentreNames } from '../-hooks/useCentreNames';
import { NoteDialog } from './DecisionDialogs';

type ConcessionDecision = { row: PendingConcession; approve: boolean } | null;
type RefundDecision = { row: FeeRefund; approve: boolean } | null;

export function ApprovalsTab() {
    const { t } = useTranslation(FEE_CONTROLS_NS);
    const queryClient = useQueryClient();
    const showRefusal = useFeeRefusalToast();
    const { query, enabled } = usePendingApprovals();
    const { hasCentres, centreTerm, centreName } = useCentreNames();
    const me = currentUserId();

    const [concessionDecision, setConcessionDecision] = useState<ConcessionDecision>(null);
    const [refundDecision, setRefundDecision] = useState<RefundDecision>(null);
    const [concessionWithdrawal, setConcessionWithdrawal] = useState<PendingConcession | null>(
        null
    );
    const [refundWithdrawal, setRefundWithdrawal] = useState<FeeRefund | null>(null);
    const [busy, setBusy] = useState(false);

    const concessions = useMemo(() => query.data?.concessions ?? [], [query.data]);
    const refunds = useMemo(() => query.data?.refunds ?? [], [query.data]);

    const { names } = useUserNames(
        useMemo(
            () => [
                ...concessions.map((row) => row.requested_by),
                ...refunds.flatMap((row) => [row.requested_by, row.user_id]),
            ],
            [concessions, refunds]
        )
    );
    const person = (id: string | null | undefined) => (id && names.get(id)) || t('someone');
    const centreOf = (subOrgId: string | null | undefined) =>
        centreName(subOrgId, t('centre.institute'), t('centre.other', { centre: centreTerm }));

    const refresh = () =>
        Promise.all([
            queryClient.invalidateQueries({ queryKey: [PENDING_APPROVALS_QUERY_KEY] }),
            queryClient.invalidateQueries({ queryKey: [REFUNDS_QUERY_KEY] }),
            queryClient.invalidateQueries({ queryKey: getPendingAdjustmentsQueryKey() }),
        ]);

    const decideConcession = async (decision: NonNullable<ConcessionDecision>) => {
        setBusy(true);
        try {
            await reviewAdjustment({
                student_fee_payment_id: decision.row.student_fee_payment_id,
                action: decision.approve ? 'APPROVED' : 'REJECTED',
            });
            toast.success(
                decision.approve ? t('approvals.toasts.approved') : t('approvals.toasts.rejected')
            );
        } catch (error) {
            showRefusal(error, t('approvals.toasts.failed'));
        } finally {
            setBusy(false);
            await refresh();
        }
    };

    const decideRefundRequest = async (decision: NonNullable<RefundDecision>, note: string) => {
        try {
            await decideRefund(decision.row.id, decision.approve, note);
            toast.success(
                decision.approve ? t('approvals.toasts.approved') : t('approvals.toasts.rejected')
            );
            await refresh();
        } catch (error) {
            showRefusal(error, t('approvals.toasts.failed'));
            throw error;
        }
    };

    // A request is never decided by the person who raised it; they can take it back instead.
    const withdrawConcession = async (row: PendingConcession) => {
        setBusy(true);
        try {
            await retractAdjustment({ student_fee_payment_id: row.student_fee_payment_id });
            toast.success(t('withdraw.done'));
        } catch (error) {
            showRefusal(error, t('withdraw.failed'));
        } finally {
            setBusy(false);
            await refresh();
        }
    };

    const withdrawRefundRequest = async (row: FeeRefund, reason: string) => {
        try {
            await withdrawRefund(row.id, reason);
            toast.success(t('withdraw.done'));
            await refresh();
        } catch (error) {
            showRefusal(error, t('withdraw.failed'));
            throw error;
        }
    };

    const actions = (
        own: boolean,
        onApprove: () => void,
        onReject: () => void,
        onWithdraw: () => void,
        label: string
    ) =>
        own ? (
            <div className="flex flex-wrap items-center justify-end gap-2">
                <span className="text-caption text-neutral-500">{t('approvals.ownRequest')}</span>
                <MyButton
                    type="button"
                    buttonType="secondary"
                    scale="small"
                    disable={busy}
                    aria-label={`${t('withdraw.action')}: ${label}`}
                    onClick={onWithdraw}
                >
                    <ArrowUUpLeft />
                    {t('withdraw.action')}
                </MyButton>
            </div>
        ) : (
            <div className="flex items-center justify-end gap-2">
                <MyButton
                    type="button"
                    buttonType="secondary"
                    scale="small"
                    disable={busy}
                    aria-label={`${t('approvals.reject')}: ${label}`}
                    onClick={onReject}
                >
                    <X />
                    {t('approvals.reject')}
                </MyButton>
                <MyButton
                    type="button"
                    buttonType="primary"
                    scale="small"
                    disable={busy}
                    aria-label={`${t('approvals.approve')}: ${label}`}
                    onClick={onApprove}
                >
                    <Check />
                    {t('approvals.approve')}
                </MyButton>
            </div>
        );

    const requestedCell = (by: string | null | undefined, at: string | null | undefined) => (
        <div className="flex flex-col">
            <span>{person(by)}</span>
            <span className="text-caption text-neutral-500">{whenText(at)}</span>
        </div>
    );

    const reasonCell = (reason: string | null | undefined) =>
        reason ? (
            <span className="block truncate" title={reason}>
                {reason}
            </span>
        ) : (
            <span className="text-caption text-neutral-500">{t('none')}</span>
        );

    const concessionColumns = useMemo<ColumnDef<PendingConcession>[]>(() => {
        const list: ColumnDef<PendingConcession>[] = [
            {
                id: 'learner',
                header: t('columns.learner'),
                size: 200,
                cell: ({ row }) => (
                    <span className="block truncate font-semibold text-neutral-800">
                        {row.original.learner_name || t('columns.unknownLearner')}
                    </span>
                ),
            },
        ];
        if (hasCentres) {
            list.push({
                id: 'centre',
                header: centreTerm,
                size: 160,
                cell: ({ row }) => (
                    <span className="block truncate">{centreOf(row.original.sub_org_id)}</span>
                ),
            });
        }
        list.push(
            {
                id: 'amount',
                header: () => <div className="text-end">{t('approvals.columns.concession')}</div>,
                size: 170,
                cell: ({ row }) => (
                    <div className="flex flex-col text-end tabular-nums">
                        <span className="font-semibold text-neutral-800">
                            {money(row.original.amount)}
                        </span>
                        {typeof row.original.amount_expected === 'number' && (
                            <span className="text-caption text-neutral-500">
                                {t('approvals.ofBill', {
                                    amount: money(row.original.amount_expected),
                                })}
                            </span>
                        )}
                    </div>
                ),
            },
            {
                id: 'reason',
                header: t('columns.reason'),
                size: 240,
                cell: ({ row }) => reasonCell(row.original.reason),
            },
            {
                id: 'requested',
                header: t('columns.requestedBy'),
                size: 200,
                cell: ({ row }) =>
                    requestedCell(row.original.requested_by, row.original.requested_at),
            },
            {
                id: 'actions',
                header: () => <span className="sr-only">{t('columns.actions')}</span>,
                size: 230,
                cell: ({ row }) =>
                    actions(
                        !row.original.can_decide,
                        () => setConcessionDecision({ row: row.original, approve: true }),
                        () => setConcessionDecision({ row: row.original, approve: false }),
                        () => setConcessionWithdrawal(row.original),
                        row.original.learner_name || ''
                    ),
            }
        );
        return list;
        // The cell helpers are rebuilt each render from the values listed here.
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [t, hasCentres, centreTerm, centreName, names, busy]);

    const refundColumns = useMemo<ColumnDef<FeeRefund>[]>(() => {
        const list: ColumnDef<FeeRefund>[] = [
            {
                id: 'learner',
                header: t('columns.learner'),
                size: 200,
                cell: ({ row }) => (
                    <span className="block truncate font-semibold text-neutral-800">
                        {(row.original.user_id && names.get(row.original.user_id)) ||
                            t('columns.unknownLearner')}
                    </span>
                ),
            },
        ];
        if (hasCentres) {
            list.push({
                id: 'centre',
                header: centreTerm,
                size: 160,
                cell: ({ row }) => (
                    <span className="block truncate">{centreOf(row.original.sub_org_id)}</span>
                ),
            });
        }
        list.push(
            {
                id: 'amount',
                header: () => <div className="text-end">{t('approvals.columns.refund')}</div>,
                size: 150,
                cell: ({ row }) => (
                    <div className="text-end font-semibold tabular-nums text-neutral-800">
                        {money(row.original.amount, row.original.currency)}
                    </div>
                ),
            },
            {
                id: 'reason',
                header: t('columns.reason'),
                size: 240,
                cell: ({ row }) => reasonCell(row.original.reason),
            },
            {
                id: 'requested',
                header: t('columns.requestedBy'),
                size: 200,
                cell: ({ row }) =>
                    requestedCell(row.original.requested_by, row.original.created_at),
            },
            {
                id: 'actions',
                header: () => <span className="sr-only">{t('columns.actions')}</span>,
                size: 230,
                cell: ({ row }) =>
                    actions(
                        !!me && row.original.requested_by === me,
                        () => setRefundDecision({ row: row.original, approve: true }),
                        () => setRefundDecision({ row: row.original, approve: false }),
                        () => setRefundWithdrawal(row.original),
                        money(row.original.amount, row.original.currency)
                    ),
            }
        );
        return list;
        // The cell helpers are rebuilt each render from the values listed here.
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [t, hasCentres, centreTerm, centreName, names, busy, me]);

    const concessionPage = useClientPage(concessions);
    const refundPage = useClientPage(refunds);

    // Shown only to someone who decides (the page asks the server first); kept as a guard.
    if (!enabled) {
        return (
            <NothingHere
                title={t('approvals.notApprover.title')}
                body={t('approvals.notApprover.body')}
            />
        );
    }

    if (query.isPending) {
        return (
            <MyTable<PendingConcession>
                data={undefined}
                columns={concessionColumns}
                isLoading
                error={null}
                currentPage={0}
                enableColumnPinning={false}
            />
        );
    }

    if (query.isError && !query.data) {
        return (
            <LoadFailed
                message={refusalText(query.error, t('approvals.loadFailed'))}
                retryLabel={t('retry')}
                onRetry={() => void query.refetch()}
            />
        );
    }

    if (concessions.length === 0 && refunds.length === 0) {
        return <NothingHere title={t('approvals.empty.title')} body={t('approvals.empty.body')} />;
    }

    return (
        <div className="flex flex-col gap-6">
            {concessions.length > 0 && (
                <Card>
                    <CardHeader>
                        <CardTitle>
                            {t('approvals.concessions.title', { count: concessions.length })}
                        </CardTitle>
                        <CardDescription>{t('approvals.concessions.description')}</CardDescription>
                    </CardHeader>
                    <CardContent className="flex flex-col gap-4">
                        <div className="overflow-x-auto">
                            <MyTable<PendingConcession>
                                data={concessionPage.tableData}
                                columns={concessionColumns}
                                isLoading={false}
                                error={null}
                                currentPage={concessionPage.page}
                                enableColumnPinning={false}
                                fillContainer
                            />
                        </div>
                        {concessionPage.totalPages > 1 && (
                            <MyPagination
                                currentPage={concessionPage.page}
                                totalPages={concessionPage.totalPages}
                                onPageChange={concessionPage.setPage}
                                totalElements={concessions.length}
                                pageSize={concessionPage.pageSize}
                            />
                        )}
                    </CardContent>
                </Card>
            )}

            {refunds.length > 0 && (
                <Card>
                    <CardHeader>
                        <CardTitle>
                            {t('approvals.refunds.title', { count: refunds.length })}
                        </CardTitle>
                        <CardDescription>{t('approvals.refunds.description')}</CardDescription>
                    </CardHeader>
                    <CardContent className="flex flex-col gap-4">
                        <div className="overflow-x-auto">
                            <MyTable<FeeRefund>
                                data={refundPage.tableData}
                                columns={refundColumns}
                                isLoading={false}
                                error={null}
                                currentPage={refundPage.page}
                                enableColumnPinning={false}
                                fillContainer
                            />
                        </div>
                        {refundPage.totalPages > 1 && (
                            <MyPagination
                                currentPage={refundPage.page}
                                totalPages={refundPage.totalPages}
                                onPageChange={refundPage.setPage}
                                totalElements={refunds.length}
                                pageSize={refundPage.pageSize}
                            />
                        )}
                    </CardContent>
                </Card>
            )}

            <AlertDialog
                open={concessionDecision !== null}
                onOpenChange={(open) => !open && setConcessionDecision(null)}
            >
                <AlertDialogContent>
                    <AlertDialogHeader>
                        <AlertDialogTitle>
                            {concessionDecision?.approve
                                ? t('approvals.confirm.approveConcession', {
                                      amount: money(concessionDecision?.row.amount),
                                  })
                                : t('approvals.confirm.rejectConcession', {
                                      amount: money(concessionDecision?.row.amount),
                                  })}
                        </AlertDialogTitle>
                        <AlertDialogDescription>
                            {concessionDecision?.approve
                                ? t('approvals.confirm.approveConcessionBody')
                                : t('approvals.confirm.rejectConcessionBody')}
                        </AlertDialogDescription>
                    </AlertDialogHeader>
                    <AlertDialogFooter>
                        <AlertDialogCancel>{t('cancel')}</AlertDialogCancel>
                        <AlertDialogAction
                            onClick={() => {
                                const decision = concessionDecision;
                                setConcessionDecision(null);
                                if (decision) void decideConcession(decision);
                            }}
                        >
                            {concessionDecision?.approve
                                ? t('approvals.approve')
                                : t('approvals.reject')}
                        </AlertDialogAction>
                    </AlertDialogFooter>
                </AlertDialogContent>
            </AlertDialog>

            <AlertDialog
                open={concessionWithdrawal !== null}
                onOpenChange={(open) => !open && setConcessionWithdrawal(null)}
            >
                <AlertDialogContent>
                    <AlertDialogHeader>
                        <AlertDialogTitle>
                            {t('withdraw.confirm.concession', {
                                amount: money(concessionWithdrawal?.amount),
                            })}
                        </AlertDialogTitle>
                        <AlertDialogDescription>
                            {t('withdraw.confirm.concessionBody')}
                        </AlertDialogDescription>
                    </AlertDialogHeader>
                    <AlertDialogFooter>
                        <AlertDialogCancel>{t('cancel')}</AlertDialogCancel>
                        <AlertDialogAction
                            onClick={() => {
                                const row = concessionWithdrawal;
                                setConcessionWithdrawal(null);
                                if (row) void withdrawConcession(row);
                            }}
                        >
                            {t('withdraw.action')}
                        </AlertDialogAction>
                    </AlertDialogFooter>
                </AlertDialogContent>
            </AlertDialog>

            <NoteDialog
                open={refundWithdrawal !== null}
                heading={t('withdraw.confirm.refund', {
                    amount: money(refundWithdrawal?.amount, refundWithdrawal?.currency),
                })}
                body={t('withdraw.confirm.refundBody')}
                noteLabel={t('withdraw.reasonOptional')}
                confirmLabel={t('withdraw.action')}
                onClose={() => setRefundWithdrawal(null)}
                onConfirm={(reason) =>
                    refundWithdrawal
                        ? withdrawRefundRequest(refundWithdrawal, reason)
                        : Promise.resolve()
                }
            />

            <NoteDialog
                open={refundDecision !== null}
                heading={
                    refundDecision?.approve
                        ? t('approvals.confirm.approveRefund', {
                              amount: money(
                                  refundDecision?.row.amount,
                                  refundDecision?.row.currency
                              ),
                          })
                        : t('approvals.confirm.rejectRefund', {
                              amount: money(
                                  refundDecision?.row.amount,
                                  refundDecision?.row.currency
                              ),
                          })
                }
                body={
                    refundDecision?.approve
                        ? t('approvals.confirm.approveRefundBody')
                        : t('approvals.confirm.rejectRefundBody')
                }
                noteLabel={t('dialogs.noteOptional')}
                confirmLabel={
                    refundDecision?.approve ? t('approvals.approve') : t('approvals.reject')
                }
                onClose={() => setRefundDecision(null)}
                onConfirm={(note) =>
                    refundDecision ? decideRefundRequest(refundDecision, note) : Promise.resolve()
                }
            />
        </div>
    );
}
