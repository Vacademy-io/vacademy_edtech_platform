/**
 * Refunds and returned payments: what was collected, what went back, what is left and what
 * was returned unpaid for a date range, all from the one summary the server works out on the
 * same footing as day close, and the list of refunds with the steps each still needs: a
 * decision from an approver, then the payout that reopens the bills.
 */
import { useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import type { ColumnDef } from '@tanstack/react-table';
import { ArrowUUpLeft, Check, CurrencyCircleDollar, X } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { MyPagination } from '@/components/design-system/pagination';
import { MyTable } from '@/components/design-system/table';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Label } from '@/components/ui/label';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { Skeleton } from '@/components/ui/skeleton';
import { QUERY_KEYS_TOUCHED_BY_PAYMENT_CHANGE } from '@/components/fee-controls/MarkReturnedDialog';
import {
    FEE_CONTROLS_NS,
    Figure,
    LoadFailed,
    NothingHere,
    dayText,
    instantDayText,
    modeText,
    money,
    refusalText,
    useFeeRefusalToast,
    whenText,
} from '@/components/fee-controls/parts';
import { RefundStatusChip } from '@/components/fee-controls/RefundStatusChip';
import {
    currentUserId,
    useFeeControlMe,
    useFeeControls,
} from '@/components/fee-controls/useFeeControls';
import { useUserNames } from '@/routes/announcement/history/-hooks/useRecipientNames';
import { useClientPage } from '@/routes/settings/-components/ClassroomPanels/TableParts';
import {
    NO_CENTRE,
    PAYMENT_STANDING_QUERY_KEY,
    PENDING_APPROVALS_QUERY_KEY,
    REFUNDS_QUERY_KEY,
    canWithdrawRefund,
    completeRefund,
    decideRefund,
    fetchRefundSummary,
    fetchRefunds,
    shiftIsoDate,
    todayIso,
    withdrawReason,
    withdrawRefund,
    type FeeRefund,
} from '@/services/fee-controls';
import { useCentreNames } from '../-hooks/useCentreNames';
import { CompleteRefundDialog, NoteDialog, type RefundPayout } from './DecisionDialogs';

const ALL = 'ALL';
const STATUSES = ['REQUESTED', 'APPROVED', 'REJECTED', 'COMPLETED'] as const;

export function RefundsTab({ instituteId }: { instituteId: string }) {
    const { t } = useTranslation(FEE_CONTROLS_NS);
    const queryClient = useQueryClient();
    const showRefusal = useFeeRefusalToast();
    const { centres, hasCentres, centreTerm, centreName } = useCentreNames();
    const { isAdmin } = useFeeControls();
    const { me: rights } = useFeeControlMe();
    const mayDecide = rights.can_decide;
    const me = currentUserId();

    const today = todayIso();
    const [status, setStatus] = useState<string>(ALL);
    const [kind, setKind] = useState<string>(ALL);
    const [centre, setCentre] = useState<string>(ALL);
    const [from, setFrom] = useState(shiftIsoDate(today, 29));
    const [to, setTo] = useState(today);

    const [decision, setDecision] = useState<{ row: FeeRefund; approve: boolean } | null>(null);
    const [payout, setPayout] = useState<FeeRefund | null>(null);
    const [withdrawal, setWithdrawal] = useState<FeeRefund | null>(null);

    const rangeOk = !!from && !!to && from <= to;

    const listQuery = useQuery({
        queryKey: [REFUNDS_QUERY_KEY, 'list', instituteId, status, kind, centre],
        queryFn: () =>
            fetchRefunds(instituteId, {
                status: status === ALL ? undefined : status,
                kind: kind === ALL ? undefined : kind,
                subOrgIds: centre === ALL ? undefined : [centre],
            }),
        enabled: !!instituteId,
        retry: 1,
    });

    const summaryQuery = useQuery({
        queryKey: [REFUNDS_QUERY_KEY, 'summary', instituteId, centre, from, to],
        queryFn: () =>
            fetchRefundSummary(instituteId, {
                subOrgIds: centre === ALL ? undefined : [centre],
                from,
                to,
            }),
        enabled: !!instituteId && rangeOk,
        retry: false,
    });

    const rows = useMemo(() => listQuery.data ?? [], [listQuery.data]);
    const { names } = useUserNames(
        useMemo(() => rows.flatMap((row) => [row.user_id, row.requested_by]), [rows])
    );

    const refresh = () =>
        Promise.all([
            queryClient.invalidateQueries({ queryKey: [REFUNDS_QUERY_KEY] }),
            queryClient.invalidateQueries({ queryKey: [PENDING_APPROVALS_QUERY_KEY] }),
            queryClient.invalidateQueries({ queryKey: [PAYMENT_STANDING_QUERY_KEY] }),
        ]);

    const decide = async (target: { row: FeeRefund; approve: boolean }, note: string) => {
        try {
            await decideRefund(target.row.id, target.approve, note);
            toast.success(
                target.approve ? t('approvals.toasts.approved') : t('approvals.toasts.rejected')
            );
            await refresh();
        } catch (error) {
            showRefusal(error, t('approvals.toasts.failed'));
            throw error;
        }
    };

    const withdraw = async (refund: FeeRefund, reason: string) => {
        try {
            await withdrawRefund(refund.id, reason);
            toast.success(t('withdraw.done'));
            await refresh();
        } catch (error) {
            showRefusal(error, t('withdraw.failed'));
            throw error;
        }
    };

    const payOut = async (refund: FeeRefund, how: RefundPayout) => {
        try {
            await completeRefund(refund.id, how);
            toast.success(t('complete.done'));
            QUERY_KEYS_TOUCHED_BY_PAYMENT_CHANGE.forEach((queryKey) =>
                queryClient.invalidateQueries({ queryKey })
            );
            await refresh();
        } catch (error) {
            showRefusal(error, t('complete.failed'));
            throw error;
        }
    };

    const columns = useMemo<ColumnDef<FeeRefund>[]>(() => {
        const list: ColumnDef<FeeRefund>[] = [
            {
                id: 'date',
                header: t('refunds.columns.date'),
                size: 130,
                cell: ({ row }) => (
                    <div className="flex flex-col">
                        <span>
                            {row.original.refund_date
                                ? dayText(row.original.refund_date)
                                : instantDayText(row.original.created_at)}
                        </span>
                        <span className="text-caption text-neutral-500">
                            {row.original.refund_date ? t('refunds.paidOut') : t('refunds.asked')}
                        </span>
                    </div>
                ),
            },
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
                    <span className="block truncate">
                        {centreName(
                            row.original.sub_org_id,
                            t('centre.institute'),
                            t('centre.other', { centre: centreTerm })
                        )}
                    </span>
                ),
            });
        }
        list.push(
            {
                id: 'status',
                header: t('refunds.columns.status'),
                size: 130,
                cell: ({ row }) => <RefundStatusChip refund={row.original} />,
            },
            {
                id: 'amount',
                header: () => <div className="text-end">{t('refunds.columns.amount')}</div>,
                size: 140,
                cell: ({ row }) => (
                    <div className="text-end font-semibold tabular-nums text-neutral-800">
                        {money(row.original.amount, row.original.currency)}
                    </div>
                ),
            },
            {
                id: 'reason',
                header: t('columns.reason'),
                size: 220,
                cell: ({ row }) => {
                    // A withdrawn request keeps its marker out of sight: the chip says it.
                    const note = row.original.withdrawn
                        ? withdrawReason(row.original)
                        : row.original.decision_note;
                    const text = [row.original.reason, note].filter(Boolean).join(' · ');
                    return text ? (
                        <span className="block truncate" title={text}>
                            {text}
                        </span>
                    ) : (
                        <span className="text-caption text-neutral-500">{t('none')}</span>
                    );
                },
            },
            {
                id: 'mode',
                header: t('refunds.columns.paidBy'),
                size: 170,
                cell: ({ row }) =>
                    row.original.refund_mode ? (
                        <div className="flex flex-col">
                            <span>{modeText(row.original.refund_mode, t('mode.notSet'))}</span>
                            {row.original.refund_reference && (
                                <span className="truncate text-caption text-neutral-500">
                                    {row.original.refund_reference}
                                </span>
                            )}
                        </div>
                    ) : (
                        <span className="text-caption text-neutral-500">{t('none')}</span>
                    ),
            },
            {
                id: 'requested',
                header: t('columns.requestedBy'),
                size: 190,
                cell: ({ row }) => (
                    <div className="flex flex-col">
                        <span>
                            {(row.original.requested_by && names.get(row.original.requested_by)) ||
                                t('someone')}
                        </span>
                        <span className="text-caption text-neutral-500">
                            {whenText(row.original.created_at)}
                        </span>
                    </div>
                ),
            },
            {
                id: 'actions',
                header: () => <span className="sr-only">{t('columns.actions')}</span>,
                size: 240,
                cell: ({ row }) => {
                    const refund = row.original;
                    const isRefund = (refund.kind ?? '').toUpperCase() === 'REFUND';
                    const state = (refund.status ?? '').toUpperCase();
                    const label = money(refund.amount, refund.currency);
                    if (isRefund && state === 'REQUESTED') {
                        const own = !!me && refund.requested_by === me;
                        // Whoever raised it never decides it; they (or an admin who does not
                        // decide) can take it back instead.
                        if (own || !mayDecide) {
                            return (
                                <div className="flex flex-wrap items-center justify-end gap-2">
                                    <span className="text-caption text-neutral-500">
                                        {own
                                            ? t('approvals.ownRequest')
                                            : t('refunds.waitingForApprover')}
                                    </span>
                                    {canWithdrawRefund(refund, me, isAdmin) && (
                                        <MyButton
                                            type="button"
                                            buttonType="secondary"
                                            scale="small"
                                            aria-label={`${t('withdraw.action')}: ${label}`}
                                            onClick={() => setWithdrawal(refund)}
                                        >
                                            <ArrowUUpLeft />
                                            {t('withdraw.action')}
                                        </MyButton>
                                    )}
                                </div>
                            );
                        }
                        return (
                            <div className="flex items-center justify-end gap-2">
                                <MyButton
                                    type="button"
                                    buttonType="secondary"
                                    scale="small"
                                    aria-label={`${t('approvals.reject')}: ${label}`}
                                    onClick={() => setDecision({ row: refund, approve: false })}
                                >
                                    <X />
                                    {t('approvals.reject')}
                                </MyButton>
                                <MyButton
                                    type="button"
                                    buttonType="primary"
                                    scale="small"
                                    aria-label={`${t('approvals.approve')}: ${label}`}
                                    onClick={() => setDecision({ row: refund, approve: true })}
                                >
                                    <Check />
                                    {t('approvals.approve')}
                                </MyButton>
                            </div>
                        );
                    }
                    if (isRefund && state === 'APPROVED') {
                        return (
                            <div className="flex justify-end">
                                <MyButton
                                    type="button"
                                    buttonType="primary"
                                    scale="small"
                                    aria-label={`${t('refunds.markPaidOut')}: ${label}`}
                                    onClick={() => setPayout(refund)}
                                >
                                    <CurrencyCircleDollar />
                                    {t('refunds.markPaidOut')}
                                </MyButton>
                            </div>
                        );
                    }
                    return null;
                },
            }
        );
        return list;
    }, [t, hasCentres, centreTerm, centreName, names, mayDecide, me, isAdmin]);

    const { page, setPage, totalPages, pageSize, tableData } = useClientPage(rows);

    // Every figure comes from the one summary: the same payments, dates and centres as day
    // close, so they agree with each other whichever centre is picked.
    const summary = summaryQuery.data;
    // An admin may also pick "the institute itself"; a centre's staff see only their centres.
    const centreChoices = [
        { value: ALL, label: t('filters.allCentres', { centre: centreTerm }) },
        ...(isAdmin ? [{ value: NO_CENTRE, label: t('centre.institute') }] : []),
        ...centres.map((c) => ({ value: c.id, label: c.name })),
    ];

    const filter = (
        id: string,
        label: string,
        value: string,
        onChange: (next: string) => void,
        options: Array<{ value: string; label: string }>
    ) => (
        <div className="flex min-w-0 flex-col gap-1">
            <Label htmlFor={id}>{label}</Label>
            <Select value={value} onValueChange={onChange}>
                <SelectTrigger id={id} className="w-full sm:w-44">
                    <SelectValue />
                </SelectTrigger>
                <SelectContent>
                    {options.map((option) => (
                        <SelectItem key={option.value} value={option.value}>
                            {option.label}
                        </SelectItem>
                    ))}
                </SelectContent>
            </Select>
        </div>
    );

    return (
        <div className="flex flex-col gap-6">
            <Card>
                <CardHeader>
                    <CardTitle>{t('refunds.summary.title')}</CardTitle>
                    <CardDescription>{t('refunds.summary.description')}</CardDescription>
                </CardHeader>
                <CardContent className="flex flex-col gap-4">
                    <div className="flex flex-col gap-3 sm:flex-row sm:flex-wrap sm:items-end">
                        <MyInput
                            inputType="date"
                            label={t('filters.from')}
                            input={from}
                            max={to || today}
                            onChangeFunction={(e) => setFrom(e.target.value)}
                        />
                        <MyInput
                            inputType="date"
                            label={t('filters.to')}
                            input={to}
                            min={from}
                            max={today}
                            onChangeFunction={(e) => setTo(e.target.value)}
                        />
                        {hasCentres &&
                            filter('refund-centre', centreTerm, centre, setCentre, centreChoices)}
                    </div>

                    {!rangeOk && (
                        <p role="alert" className="text-body text-danger-600">
                            {t('filters.rangeError')}
                        </p>
                    )}

                    {rangeOk && summaryQuery.isPending && (
                        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-4">
                            <Skeleton className="h-24 w-full" />
                            <Skeleton className="h-24 w-full" />
                            <Skeleton className="h-24 w-full" />
                            <Skeleton className="h-24 w-full" />
                        </div>
                    )}

                    {rangeOk && summaryQuery.isError && (
                        <LoadFailed
                            message={refusalText(
                                summaryQuery.error,
                                t('refunds.summary.loadFailed')
                            )}
                            retryLabel={t('retry')}
                            onRetry={() => void summaryQuery.refetch()}
                        />
                    )}

                    {rangeOk && summary && (
                        <>
                            <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-4">
                                <Figure
                                    label={t('refunds.summary.collected')}
                                    value={money(summary.collected)}
                                    hint={t('refunds.summary.collectedHint', {
                                        count: summary.collected_count,
                                    })}
                                />
                                <Figure
                                    label={t('refunds.summary.refunded')}
                                    value={money(summary.refunded)}
                                    hint={t('refunds.summary.refundedHint', {
                                        count: summary.refunded_count,
                                    })}
                                    tone={summary.refunded > 0 ? 'danger' : 'neutral'}
                                />
                                <Figure
                                    label={t('refunds.summary.net')}
                                    value={money(summary.net)}
                                    hint={t('refunds.summary.netHint')}
                                    tone="success"
                                />
                                <Figure
                                    label={t('refunds.summary.returned')}
                                    value={money(summary.returned)}
                                    hint={t('refunds.summary.returnedHint', {
                                        count: summary.returned_count,
                                    })}
                                    tone={summary.returned > 0 ? 'warning' : 'neutral'}
                                />
                            </div>
                            {summary.refunded_outside_collected > 0 && (
                                <p className="text-caption text-neutral-600">
                                    {t('refunds.summary.outsideNote', {
                                        amount: money(summary.refunded_outside_collected),
                                    })}
                                </p>
                            )}
                            {summary.rows.length > 0 && (
                                <ul className="flex flex-col divide-y divide-neutral-200 rounded-lg border border-neutral-200">
                                    {summary.rows.map((row, index) => (
                                        <li
                                            key={`${row.refund_date}-${row.sub_org_id}-${row.refund_mode}-${index}`}
                                            className="flex flex-wrap items-center justify-between gap-2 px-3 py-2 text-body"
                                        >
                                            <span className="text-neutral-800">
                                                {dayText(row.refund_date)}
                                                {hasCentres &&
                                                    ` · ${centreName(
                                                        row.sub_org_id,
                                                        t('centre.institute'),
                                                        t('centre.other', { centre: centreTerm })
                                                    )}`}
                                                {` · ${modeText(row.refund_mode, t('mode.notSet'))}`}
                                            </span>
                                            <span className="tabular-nums text-neutral-800">
                                                {money(row.refunded)}
                                                <span className="ms-2 text-caption text-neutral-500">
                                                    {t('refunds.summary.rowCount', {
                                                        count: row.count,
                                                    })}
                                                </span>
                                            </span>
                                        </li>
                                    ))}
                                </ul>
                            )}
                        </>
                    )}
                </CardContent>
            </Card>

            <Card>
                <CardHeader>
                    <CardTitle>{t('refunds.list.title')}</CardTitle>
                    <CardDescription>{t('refunds.list.description')}</CardDescription>
                </CardHeader>
                <CardContent className="flex flex-col gap-4">
                    <div className="flex flex-col gap-3 sm:flex-row sm:flex-wrap sm:items-end">
                        {filter('refund-status', t('refunds.columns.status'), status, setStatus, [
                            { value: ALL, label: t('filters.allStatuses') },
                            ...STATUSES.map((s) => ({
                                value: s,
                                label: t(`refunds.status.${s}`),
                            })),
                        ])}
                        {filter('refund-kind', t('filters.kind'), kind, setKind, [
                            { value: ALL, label: t('filters.allKinds') },
                            { value: 'REFUND', label: t('refunds.kind.REFUND') },
                            { value: 'BOUNCE', label: t('refunds.kind.BOUNCE') },
                        ])}
                    </div>

                    {listQuery.isPending && (
                        <MyTable<FeeRefund>
                            data={undefined}
                            columns={columns}
                            isLoading
                            error={null}
                            currentPage={0}
                            enableColumnPinning={false}
                        />
                    )}

                    {listQuery.isError && !listQuery.data && (
                        <LoadFailed
                            message={refusalText(listQuery.error, t('refunds.list.loadFailed'))}
                            retryLabel={t('retry')}
                            onRetry={() => void listQuery.refetch()}
                        />
                    )}

                    {listQuery.data && rows.length === 0 && (
                        <NothingHere
                            title={t('refunds.list.empty.title')}
                            body={t('refunds.list.empty.body')}
                        />
                    )}

                    {rows.length > 0 && (
                        <>
                            <div className="overflow-x-auto">
                                <MyTable<FeeRefund>
                                    data={tableData}
                                    columns={columns}
                                    isLoading={false}
                                    error={null}
                                    currentPage={page}
                                    enableColumnPinning={false}
                                    fillContainer
                                />
                            </div>
                            {totalPages > 1 && (
                                <MyPagination
                                    currentPage={page}
                                    totalPages={totalPages}
                                    onPageChange={setPage}
                                    totalElements={rows.length}
                                    pageSize={pageSize}
                                />
                            )}
                            {rows.length >= 500 && (
                                <p className="text-caption text-neutral-500">
                                    {t('refunds.list.capped')}
                                </p>
                            )}
                        </>
                    )}
                </CardContent>
            </Card>

            <NoteDialog
                open={decision !== null}
                heading={
                    decision?.approve
                        ? t('approvals.confirm.approveRefund', {
                              amount: money(decision?.row.amount, decision?.row.currency),
                          })
                        : t('approvals.confirm.rejectRefund', {
                              amount: money(decision?.row.amount, decision?.row.currency),
                          })
                }
                body={
                    decision?.approve
                        ? t('approvals.confirm.approveRefundBody')
                        : t('approvals.confirm.rejectRefundBody')
                }
                noteLabel={t('dialogs.noteOptional')}
                confirmLabel={decision?.approve ? t('approvals.approve') : t('approvals.reject')}
                onClose={() => setDecision(null)}
                onConfirm={(note) => (decision ? decide(decision, note) : Promise.resolve())}
            />

            <NoteDialog
                open={withdrawal !== null}
                heading={t('withdraw.confirm.refund', {
                    amount: money(withdrawal?.amount, withdrawal?.currency),
                })}
                body={t('withdraw.confirm.refundBody')}
                noteLabel={t('withdraw.reasonOptional')}
                confirmLabel={t('withdraw.action')}
                onClose={() => setWithdrawal(null)}
                onConfirm={(reason) =>
                    withdrawal ? withdraw(withdrawal, reason) : Promise.resolve()
                }
            />

            <CompleteRefundDialog
                open={payout !== null}
                instituteId={instituteId}
                amountLabel={money(payout?.amount, payout?.currency)}
                onClose={() => setPayout(null)}
                onConfirm={(how) => (payout ? payOut(payout, how) : Promise.resolve())}
            />
        </div>
    );
}
