/**
 * Day close: for one centre (or the institute itself) and one day, what was recorded by hand
 * per payment mode against the cash actually counted; closing the day stops further payments,
 * voids and deletes for it until an admin reopens it. Below: past closes, and days that took
 * payments but were never closed.
 */
import { useEffect, useMemo, useState } from 'react';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { useTranslation } from 'react-i18next';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import type { ColumnDef } from '@tanstack/react-table';
import { LockSimple, LockSimpleOpen } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { MyPagination } from '@/components/design-system/pagination';
import { StatusChip } from '@/components/design-system/status-chips';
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
    Form,
    FormControl,
    FormDescription,
    FormField,
    FormItem,
    FormLabel,
    FormMessage,
} from '@/components/ui/form';
import { Label } from '@/components/ui/label';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { Skeleton } from '@/components/ui/skeleton';
import {
    FEE_CONTROLS_NS,
    Figure,
    LoadFailed,
    NothingHere,
    dayText,
    modeText,
    money,
    refusalText,
    useFeeRefusalToast,
    whenText,
} from '@/components/fee-controls/parts';
import { useUserNames } from '@/routes/announcement/history/-hooks/useRecipientNames';
import { useClientPage } from '@/routes/settings/-components/ClassroomPanels/TableParts';
import {
    DAY_CLOSE_QUERY_KEY,
    NO_CENTRE,
    cashVariance,
    closeDay,
    fetchDayCloses,
    fetchDayPreview,
    reopenDay,
    shiftIsoDate,
    todayIso,
    type DayClose,
    type FeeControlMe,
    type DayNotClosed,
    type DayPayment,
    type DayPreview,
} from '@/services/fee-controls';
import { useCentreNames } from '../-hooks/useCentreNames';
import { NoteDialog } from './DecisionDialogs';

interface CloseFormValues {
    countedCash: string;
    depositAmount: string;
    depositReference: string;
    note: string;
}

const EMPTY_CLOSE: CloseFormValues = {
    countedCash: '',
    depositAmount: '',
    depositReference: '',
    note: '',
};

const optionalAmount = (value: string): number | null =>
    value.trim() === '' ? null : Number(value.trim());

export function DayCloseTab({ instituteId, me }: { instituteId: string; me: FeeControlMe }) {
    const { t } = useTranslation(FEE_CONTROLS_NS);
    const queryClient = useQueryClient();
    const showRefusal = useFeeRefusalToast();
    const { hasCentres, centreTerm, centreName } = useCentreNames();
    const today = todayIso();

    // Exactly what the server says this user may close: the institute itself for an admin,
    // and for a centre's staff only the centres they collect for.
    const mayReopen = me.can_reopen_day;
    const centreOptions = useMemo(
        () => [
            ...(me.can_close_institute_level
                ? [{ value: NO_CENTRE, label: t('centre.institute') }]
                : []),
            ...me.close_centres.map((centre) => ({ value: centre.id, label: centre.name })),
        ],
        [me.can_close_institute_level, me.close_centres, t]
    );

    const [centre, setCentre] = useState<string>('');
    const [date, setDate] = useState(today);
    const [confirmClose, setConfirmClose] = useState<CloseFormValues | null>(null);
    const [reopenTarget, setReopenTarget] = useState<DayClose | null>(null);
    const [busy, setBusy] = useState(false);

    // Pick the first centre on offer once the list is known, and again if the pick disappears.
    useEffect(() => {
        if (centreOptions.length === 0) return;
        if (!centreOptions.some((option) => option.value === centre)) {
            setCentre(centreOptions[0]?.value ?? '');
        }
    }, [centreOptions, centre]);

    const centreOf = (subOrgId: string | null | undefined) =>
        centreName(subOrgId, t('centre.institute'), t('centre.other', { centre: centreTerm }));

    const previewQuery = useQuery({
        queryKey: [DAY_CLOSE_QUERY_KEY, 'preview', instituteId, centre, date],
        queryFn: () => fetchDayPreview(instituteId, centre, date),
        enabled: !!instituteId && !!centre && !!date,
        retry: false,
    });
    const preview: DayPreview | undefined = previewQuery.data;

    const from = shiftIsoDate(today, 29);
    const listQuery = useQuery({
        queryKey: [DAY_CLOSE_QUERY_KEY, 'list', instituteId, from, today],
        queryFn: () => fetchDayCloses(instituteId, { from, to: today }),
        enabled: !!instituteId,
        retry: false,
    });
    const closes = useMemo(() => listQuery.data?.closes ?? [], [listQuery.data]);
    const notClosed = useMemo(() => listQuery.data?.not_closed ?? [], [listQuery.data]);

    const { names } = useUserNames(
        useMemo(
            () => [
                ...closes.flatMap((row) => [row.closed_by_user_id, row.reopened_by_user_id]),
                preview?.close?.closed_by_user_id,
                ...(preview?.payments ?? []).map((row) => row.recorded_by_user_id),
            ],
            [closes, preview]
        )
    );
    const person = (id: string | null | undefined) => (id && names.get(id)) || t('someone');

    const schema = useMemo(() => {
        const amount = z.string().refine((value) => {
            if (value.trim() === '') return true;
            const n = Number(value.trim());
            return Number.isFinite(n) && n >= 0;
        }, t('dayClose.errors.amount'));
        return z.object({
            countedCash: amount,
            depositAmount: amount,
            depositReference: z.string().max(200, t('dayClose.errors.tooLong')),
            note: z.string().max(1000, t('dayClose.errors.tooLong')),
        });
    }, [t]);

    const form = useForm<CloseFormValues>({
        resolver: zodResolver(schema),
        defaultValues: EMPTY_CLOSE,
        mode: 'onBlur',
    });

    // A different day or centre starts with an empty count.
    useEffect(() => {
        form.reset(EMPTY_CLOSE);
    }, [centre, date, form]);

    const counted = form.watch('countedCash');
    const expectedCash = preview?.expected.expected_cash ?? 0;
    const variance = cashVariance(counted, expectedCash);
    const currency = preview?.expected.currencies?.[0] || undefined;
    const mixedCurrencies = (preview?.expected.currencies?.length ?? 0) > 1;

    const refresh = () => queryClient.invalidateQueries({ queryKey: [DAY_CLOSE_QUERY_KEY] });

    const doClose = async (values: CloseFormValues) => {
        setBusy(true);
        try {
            await closeDay({
                instituteId,
                subOrgId: centre,
                businessDate: date,
                countedCash: optionalAmount(values.countedCash),
                depositAmount: optionalAmount(values.depositAmount),
                depositReference: values.depositReference,
                note: values.note,
            });
            toast.success(t('dayClose.toasts.closed', { date: dayText(date) }));
            form.reset(EMPTY_CLOSE);
        } catch (error) {
            showRefusal(error, t('dayClose.toasts.closeFailed'));
        } finally {
            setBusy(false);
            await refresh();
        }
    };

    const doReopen = async (target: DayClose, reason: string) => {
        try {
            await reopenDay(target.id, reason);
            toast.success(t('dayClose.toasts.reopened', { date: dayText(target.business_date) }));
            await refresh();
        } catch (error) {
            showRefusal(error, t('dayClose.toasts.reopenFailed'));
            throw error;
        }
    };

    const varianceText = (value: number | null | undefined, cur?: string) => {
        if (value === null || value === undefined) return t('dayClose.notCounted');
        if (value === 0) return t('dayClose.variance.none');
        return value > 0
            ? t('dayClose.variance.over', { amount: money(value, cur) })
            : t('dayClose.variance.short', { amount: money(Math.abs(value), cur) });
    };
    const varianceTone = (value: number | null | undefined) =>
        value === null || value === undefined || value === 0
            ? ('neutral' as const)
            : value > 0
              ? ('warning' as const)
              : ('danger' as const);

    const paymentColumns = useMemo<ColumnDef<DayPayment>[]>(
        () => [
            {
                id: 'time',
                header: t('dayClose.columns.recorded'),
                size: 180,
                cell: ({ row }) => (
                    <div className="flex flex-col">
                        <span>{whenText(row.original.recorded_at)}</span>
                        <span className="text-caption text-neutral-500">
                            {person(row.original.recorded_by_user_id)}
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
                        {row.original.learner_name || t('columns.unknownLearner')}
                    </span>
                ),
            },
            {
                id: 'mode',
                header: t('dayClose.columns.mode'),
                size: 170,
                cell: ({ row }) => (
                    <div className="flex flex-col">
                        <span>
                            {modeText(row.original.mode, t('mode.notSet'))}
                            {row.original.sub_mode ? ` · ${row.original.sub_mode}` : ''}
                        </span>
                        {row.original.reference && (
                            <span className="truncate text-caption text-neutral-500">
                                {row.original.reference}
                            </span>
                        )}
                    </div>
                ),
            },
            {
                id: 'amount',
                header: () => <div className="text-end">{t('dayClose.columns.amount')}</div>,
                size: 140,
                cell: ({ row }) => (
                    <div className="text-end font-semibold tabular-nums text-neutral-800">
                        {money(row.original.amount, row.original.currency)}
                    </div>
                ),
            },
        ],
        // `person` is rebuilt each render from the names listed here.
        // eslint-disable-next-line react-hooks/exhaustive-deps
        [t, names]
    );

    const closeColumns = useMemo<ColumnDef<DayClose>[]>(() => {
        const list: ColumnDef<DayClose>[] = [
            {
                id: 'date',
                header: t('dayClose.columns.day'),
                size: 140,
                cell: ({ row }) => (
                    <span className="font-semibold text-neutral-800">
                        {dayText(row.original.business_date)}
                    </span>
                ),
            },
        ];
        if (hasCentres) {
            list.push({
                id: 'centre',
                header: centreTerm,
                size: 170,
                cell: ({ row }) => (
                    <span className="block truncate">{centreOf(row.original.sub_org_id)}</span>
                ),
            });
        }
        list.push(
            {
                id: 'status',
                header: t('dayClose.columns.status'),
                size: 120,
                cell: ({ row }) => {
                    const closed = (row.original.status ?? '').toUpperCase() === 'CLOSED';
                    return (
                        <StatusChip
                            text={
                                closed ? t('dayClose.status.CLOSED') : t('dayClose.status.REOPENED')
                            }
                            textSize="text-caption"
                            status={closed ? 'SUCCESS' : 'WARNING'}
                            showIcon={false}
                        />
                    );
                },
            },
            {
                id: 'expected',
                header: () => <div className="text-end">{t('dayClose.columns.expectedCash')}</div>,
                size: 140,
                cell: ({ row }) => (
                    <div className="text-end tabular-nums">{money(row.original.expected_cash)}</div>
                ),
            },
            {
                id: 'counted',
                header: () => <div className="text-end">{t('dayClose.columns.countedCash')}</div>,
                size: 140,
                cell: ({ row }) => (
                    <div className="text-end tabular-nums">
                        {typeof row.original.counted_cash === 'number'
                            ? money(row.original.counted_cash)
                            : t('dayClose.notCounted')}
                    </div>
                ),
            },
            {
                id: 'variance',
                header: t('dayClose.columns.variance'),
                size: 150,
                cell: ({ row }) => {
                    const tone = varianceTone(row.original.variance);
                    return (
                        <span
                            className={
                                tone === 'danger'
                                    ? 'text-danger-600'
                                    : tone === 'warning'
                                      ? 'text-warning-600'
                                      : 'text-neutral-600'
                            }
                        >
                            {varianceText(row.original.variance)}
                        </span>
                    );
                },
            },
            {
                id: 'closed_by',
                header: t('dayClose.columns.closedBy'),
                size: 210,
                cell: ({ row }) => (
                    <div className="flex flex-col">
                        <span>{person(row.original.closed_by_user_id)}</span>
                        <span className="text-caption text-neutral-500">
                            {whenText(row.original.closed_at)}
                        </span>
                        {row.original.reopened_at && (
                            <span
                                className="truncate text-caption text-neutral-500"
                                title={row.original.reopen_reason ?? undefined}
                            >
                                {t('dayClose.reopenedBy', {
                                    name: person(row.original.reopened_by_user_id),
                                    when: whenText(row.original.reopened_at),
                                })}
                            </span>
                        )}
                    </div>
                ),
            },
            {
                id: 'actions',
                header: () => <span className="sr-only">{t('columns.actions')}</span>,
                size: 190,
                cell: ({ row }) => (
                    <div className="flex items-center justify-end gap-2">
                        <MyButton
                            type="button"
                            buttonType="text"
                            scale="small"
                            onClick={() => {
                                setCentre(row.original.sub_org_id || NO_CENTRE);
                                setDate(row.original.business_date);
                            }}
                        >
                            {t('dayClose.view')}
                        </MyButton>
                        {mayReopen && (row.original.status ?? '').toUpperCase() === 'CLOSED' && (
                            <MyButton
                                type="button"
                                buttonType="secondary"
                                scale="small"
                                onClick={() => setReopenTarget(row.original)}
                            >
                                <LockSimpleOpen />
                                {t('dayClose.reopen')}
                            </MyButton>
                        )}
                    </div>
                ),
            }
        );
        return list;
        // The cell helpers are rebuilt each render from the values listed here.
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [t, hasCentres, centreTerm, centreName, names, mayReopen]);

    const paymentsPage = useClientPage(preview?.payments ?? []);
    const closesPage = useClientPage(closes);

    if (centreOptions.length === 0) {
        return (
            <NothingHere title={t('dayClose.noCentre.title')} body={t('dayClose.noCentre.body')} />
        );
    }

    const storedClose = preview?.closed ? preview.close : null;

    return (
        <div className="flex flex-col gap-6">
            <Card>
                <CardHeader>
                    <CardTitle>{t('dayClose.title')}</CardTitle>
                    <CardDescription>{t('dayClose.description')}</CardDescription>
                </CardHeader>
                <CardContent className="flex flex-col gap-5">
                    <div className="flex flex-col gap-3 sm:flex-row sm:flex-wrap sm:items-end">
                        {centreOptions.length > 1 && (
                            <div className="flex min-w-0 flex-col gap-1">
                                <Label htmlFor="day-close-centre">{centreTerm}</Label>
                                <Select value={centre} onValueChange={setCentre}>
                                    <SelectTrigger id="day-close-centre" className="w-full sm:w-60">
                                        <SelectValue />
                                    </SelectTrigger>
                                    <SelectContent>
                                        {centreOptions.map((option) => (
                                            <SelectItem key={option.value} value={option.value}>
                                                {option.label}
                                            </SelectItem>
                                        ))}
                                    </SelectContent>
                                </Select>
                            </div>
                        )}
                        <MyInput
                            inputType="date"
                            label={t('dayClose.day')}
                            input={date}
                            max={today}
                            onChangeFunction={(e) => setDate(e.target.value)}
                        />
                    </div>

                    {previewQuery.isPending && !!centre && !!date && (
                        <div className="flex flex-col gap-4">
                            <Skeleton className="h-24 w-full" />
                            <Skeleton className="h-40 w-full" />
                        </div>
                    )}

                    {previewQuery.isError && (
                        <LoadFailed
                            message={refusalText(previewQuery.error, t('dayClose.loadFailed'))}
                            retryLabel={t('retry')}
                            onRetry={() => void previewQuery.refetch()}
                        />
                    )}

                    {preview && (
                        <>
                            <div className="flex flex-wrap items-center gap-2">
                                <StatusChip
                                    text={
                                        preview.closed
                                            ? t('dayClose.status.CLOSED')
                                            : t('dayClose.status.OPEN')
                                    }
                                    textSize="text-caption"
                                    status={preview.closed ? 'SUCCESS' : 'INFO'}
                                    showIcon={false}
                                />
                                {storedClose && (
                                    <span className="text-caption text-neutral-600">
                                        {t('dayClose.closedBy', {
                                            name: person(storedClose.closed_by_user_id),
                                            when: whenText(storedClose.closed_at),
                                        })}
                                    </span>
                                )}
                                {preview.time_zone && (
                                    <span className="text-caption text-neutral-500">
                                        {t('dayClose.timeZone', { zone: preview.time_zone })}
                                    </span>
                                )}
                            </div>

                            <div className="grid grid-cols-1 gap-4 sm:grid-cols-3">
                                <Figure
                                    label={t('dayClose.figures.total')}
                                    value={money(preview.expected.total_amount, currency)}
                                    hint={t('dayClose.figures.payments', {
                                        count: preview.expected.payment_count,
                                    })}
                                />
                                <Figure
                                    label={t('dayClose.figures.expectedCash')}
                                    value={money(expectedCash, currency)}
                                    hint={
                                        typeof preview.expected.cash_refunded === 'number'
                                            ? t('dayClose.figures.cashSplit', {
                                                  collected: money(
                                                      preview.expected.cash_collected ?? 0,
                                                      currency
                                                  ),
                                                  refunded: money(
                                                      preview.expected.cash_refunded,
                                                      currency
                                                  ),
                                              })
                                            : t('dayClose.figures.expectedCashHint')
                                    }
                                />
                                {storedClose ? (
                                    <Figure
                                        label={t('dayClose.figures.counted')}
                                        value={
                                            typeof storedClose.counted_cash === 'number'
                                                ? money(storedClose.counted_cash, currency)
                                                : t('dayClose.notCounted')
                                        }
                                        hint={varianceText(storedClose.variance, currency)}
                                        tone={varianceTone(storedClose.variance)}
                                    />
                                ) : (
                                    <Figure
                                        label={t('dayClose.figures.difference')}
                                        value={varianceText(variance, currency)}
                                        hint={t('dayClose.figures.differenceHint')}
                                        tone={varianceTone(variance)}
                                    />
                                )}
                            </div>

                            {mixedCurrencies && (
                                <p role="status" className="text-caption text-warning-600">
                                    {t('dayClose.mixedCurrencies')}
                                </p>
                            )}

                            {preview.expected.totals.length > 0 && (
                                <ul className="flex flex-col divide-y divide-neutral-200 rounded-lg border border-neutral-200">
                                    {preview.expected.totals.map((total) => (
                                        <li
                                            key={total.mode}
                                            className="flex items-center justify-between gap-3 px-3 py-2 text-body"
                                        >
                                            <span className="text-neutral-800">
                                                {modeText(total.mode, t('mode.notSet'))}
                                                <span className="ms-2 text-caption text-neutral-500">
                                                    {t('dayClose.figures.payments', {
                                                        count: total.count,
                                                    })}
                                                </span>
                                            </span>
                                            <span className="font-semibold tabular-nums text-neutral-800">
                                                {money(total.amount, currency)}
                                            </span>
                                        </li>
                                    ))}
                                </ul>
                            )}

                            {preview.payments.length === 0 ? (
                                <NothingHere
                                    title={t('dayClose.empty.title')}
                                    body={t('dayClose.empty.body')}
                                />
                            ) : (
                                <>
                                    <div className="overflow-x-auto">
                                        <MyTable<DayPayment>
                                            data={paymentsPage.tableData}
                                            columns={paymentColumns}
                                            isLoading={false}
                                            error={null}
                                            currentPage={paymentsPage.page}
                                            enableColumnPinning={false}
                                            fillContainer
                                        />
                                    </div>
                                    {paymentsPage.totalPages > 1 && (
                                        <MyPagination
                                            currentPage={paymentsPage.page}
                                            totalPages={paymentsPage.totalPages}
                                            onPageChange={paymentsPage.setPage}
                                            totalElements={preview.payments.length}
                                            pageSize={paymentsPage.pageSize}
                                        />
                                    )}
                                </>
                            )}

                            {preview.voided.length > 0 && (
                                <div className="flex flex-col gap-2">
                                    <h3 className="text-body font-semibold text-neutral-800">
                                        {t('dayClose.voided.title', {
                                            count: preview.voided.length,
                                        })}
                                    </h3>
                                    <ul className="flex flex-col divide-y divide-neutral-200 rounded-lg border border-neutral-200">
                                        {preview.voided.map((row) => (
                                            <li
                                                key={row.payment_log_id}
                                                className="flex flex-wrap items-center justify-between gap-2 px-3 py-2 text-body"
                                            >
                                                <span className="min-w-0 truncate text-neutral-800">
                                                    {row.learner_name ||
                                                        t('columns.unknownLearner')}
                                                    {row.void_reason ? ` · ${row.void_reason}` : ''}
                                                </span>
                                                <span className="tabular-nums text-neutral-500 line-through">
                                                    {money(row.amount, row.currency)}
                                                </span>
                                            </li>
                                        ))}
                                    </ul>
                                    <p className="text-caption text-neutral-500">
                                        {t('dayClose.voided.note')}
                                    </p>
                                </div>
                            )}

                            {storedClose ? (
                                <div className="flex flex-col gap-3 rounded-lg border border-neutral-200 bg-neutral-50 p-4 sm:flex-row sm:items-center sm:justify-between">
                                    <div className="flex min-w-0 flex-col gap-1 text-body text-neutral-600">
                                        <span>{t('dayClose.closedNote')}</span>
                                        {typeof storedClose.deposit_amount === 'number' && (
                                            <span>
                                                {t('dayClose.deposited', {
                                                    amount: money(
                                                        storedClose.deposit_amount,
                                                        currency
                                                    ),
                                                })}
                                                {storedClose.deposit_reference
                                                    ? ` · ${storedClose.deposit_reference}`
                                                    : ''}
                                            </span>
                                        )}
                                        {storedClose.note && <span>{storedClose.note}</span>}
                                    </div>
                                    {mayReopen ? (
                                        <MyButton
                                            type="button"
                                            buttonType="secondary"
                                            scale="medium"
                                            className="shrink-0"
                                            onClick={() => setReopenTarget(storedClose)}
                                        >
                                            <LockSimpleOpen />
                                            {t('dayClose.reopen')}
                                        </MyButton>
                                    ) : (
                                        <span className="text-caption text-neutral-500">
                                            {t('dayClose.reopenAdminOnly')}
                                        </span>
                                    )}
                                </div>
                            ) : (
                                <Form {...form}>
                                    <form
                                        onSubmit={form.handleSubmit((values) =>
                                            setConfirmClose(values)
                                        )}
                                        className="flex flex-col gap-4 border-t border-neutral-200 pt-5"
                                        noValidate
                                    >
                                        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
                                            <FormField
                                                control={form.control}
                                                name="countedCash"
                                                render={({
                                                    field: { value, onChange, ...field },
                                                }) => (
                                                    <FormItem>
                                                        <FormLabel>
                                                            {t('dayClose.form.counted')}
                                                        </FormLabel>
                                                        <FormControl>
                                                            <MyInput
                                                                {...field}
                                                                inputType="number"
                                                                inputMode="decimal"
                                                                min={0}
                                                                step="any"
                                                                input={value}
                                                                onChangeFunction={onChange}
                                                            />
                                                        </FormControl>
                                                        <FormDescription>
                                                            {t('dayClose.form.countedHelp')}
                                                        </FormDescription>
                                                        <FormMessage />
                                                    </FormItem>
                                                )}
                                            />
                                            <FormField
                                                control={form.control}
                                                name="depositAmount"
                                                render={({
                                                    field: { value, onChange, ...field },
                                                }) => (
                                                    <FormItem>
                                                        <FormLabel>
                                                            {t('dayClose.form.deposit')}
                                                        </FormLabel>
                                                        <FormControl>
                                                            <MyInput
                                                                {...field}
                                                                inputType="number"
                                                                inputMode="decimal"
                                                                min={0}
                                                                step="any"
                                                                input={value}
                                                                onChangeFunction={onChange}
                                                            />
                                                        </FormControl>
                                                        <FormDescription>
                                                            {t('dayClose.form.depositHelp')}
                                                        </FormDescription>
                                                        <FormMessage />
                                                    </FormItem>
                                                )}
                                            />
                                            <FormField
                                                control={form.control}
                                                name="depositReference"
                                                render={({
                                                    field: { value, onChange, ...field },
                                                }) => (
                                                    <FormItem>
                                                        <FormLabel>
                                                            {t('dayClose.form.depositReference')}
                                                        </FormLabel>
                                                        <FormControl>
                                                            <MyInput
                                                                {...field}
                                                                inputType="text"
                                                                input={value}
                                                                onChangeFunction={onChange}
                                                            />
                                                        </FormControl>
                                                        <FormMessage />
                                                    </FormItem>
                                                )}
                                            />
                                            <FormField
                                                control={form.control}
                                                name="note"
                                                render={({
                                                    field: { value, onChange, ...field },
                                                }) => (
                                                    <FormItem>
                                                        <FormLabel>
                                                            {t('dayClose.form.note')}
                                                        </FormLabel>
                                                        <FormControl>
                                                            <MyInput
                                                                {...field}
                                                                inputType="text"
                                                                inputPlaceholder={t(
                                                                    'dayClose.form.notePlaceholder'
                                                                )}
                                                                input={value}
                                                                onChangeFunction={onChange}
                                                            />
                                                        </FormControl>
                                                        <FormMessage />
                                                    </FormItem>
                                                )}
                                            />
                                        </div>
                                        <div className="flex justify-end">
                                            <MyButton
                                                type="submit"
                                                buttonType="primary"
                                                disable={busy}
                                            >
                                                <LockSimple />
                                                {t('dayClose.form.submit')}
                                            </MyButton>
                                        </div>
                                    </form>
                                </Form>
                            )}
                        </>
                    )}
                </CardContent>
            </Card>

            <Card>
                <CardHeader>
                    <CardTitle>{t('dayClose.past.title')}</CardTitle>
                    <CardDescription>{t('dayClose.past.description')}</CardDescription>
                </CardHeader>
                <CardContent className="flex flex-col gap-4">
                    {listQuery.isPending && (
                        <MyTable<DayClose>
                            data={undefined}
                            columns={closeColumns}
                            isLoading
                            error={null}
                            currentPage={0}
                            enableColumnPinning={false}
                        />
                    )}

                    {listQuery.isError && (
                        <LoadFailed
                            message={refusalText(listQuery.error, t('dayClose.past.loadFailed'))}
                            retryLabel={t('retry')}
                            onRetry={() => void listQuery.refetch()}
                        />
                    )}

                    {listQuery.data && notClosed.length > 0 && (
                        <NotClosedList
                            rows={notClosed}
                            showCentre={hasCentres}
                            centreOf={centreOf}
                            onOpen={(row) => {
                                setCentre(row.sub_org_id || NO_CENTRE);
                                setDate(row.business_date);
                            }}
                            canOpen={(row) =>
                                centreOptions.some(
                                    (option) => option.value === (row.sub_org_id || NO_CENTRE)
                                )
                            }
                        />
                    )}

                    {listQuery.data && closes.length === 0 && (
                        <NothingHere
                            title={t('dayClose.past.empty.title')}
                            body={t('dayClose.past.empty.body')}
                        />
                    )}

                    {closes.length > 0 && (
                        <>
                            <div className="overflow-x-auto">
                                <MyTable<DayClose>
                                    data={closesPage.tableData}
                                    columns={closeColumns}
                                    isLoading={false}
                                    error={null}
                                    currentPage={closesPage.page}
                                    enableColumnPinning={false}
                                    fillContainer
                                />
                            </div>
                            {closesPage.totalPages > 1 && (
                                <MyPagination
                                    currentPage={closesPage.page}
                                    totalPages={closesPage.totalPages}
                                    onPageChange={closesPage.setPage}
                                    totalElements={closes.length}
                                    pageSize={closesPage.pageSize}
                                />
                            )}
                        </>
                    )}
                </CardContent>
            </Card>

            <AlertDialog
                open={confirmClose !== null}
                onOpenChange={(open) => !open && setConfirmClose(null)}
            >
                <AlertDialogContent>
                    <AlertDialogHeader>
                        <AlertDialogTitle>
                            {t('dayClose.confirm.title', { date: dayText(date) })}
                        </AlertDialogTitle>
                        <AlertDialogDescription>
                            {confirmClose && confirmClose.countedCash.trim() === ''
                                ? t('dayClose.confirm.bodyNoCount')
                                : t('dayClose.confirm.body', {
                                      difference: varianceText(variance, currency),
                                  })}
                        </AlertDialogDescription>
                    </AlertDialogHeader>
                    <AlertDialogFooter>
                        <AlertDialogCancel>{t('cancel')}</AlertDialogCancel>
                        <AlertDialogAction
                            onClick={() => {
                                const values = confirmClose;
                                setConfirmClose(null);
                                if (values) void doClose(values);
                            }}
                        >
                            {t('dayClose.form.submit')}
                        </AlertDialogAction>
                    </AlertDialogFooter>
                </AlertDialogContent>
            </AlertDialog>

            <NoteDialog
                open={reopenTarget !== null}
                heading={t('dayClose.reopenDialog.title', {
                    date: dayText(reopenTarget?.business_date),
                })}
                body={t('dayClose.reopenDialog.body')}
                noteLabel={t('dayClose.reopenDialog.reason')}
                noteRequired
                confirmLabel={t('dayClose.reopen')}
                onClose={() => setReopenTarget(null)}
                onConfirm={(reason) =>
                    reopenTarget ? doReopen(reopenTarget, reason) : Promise.resolve()
                }
            />
        </div>
    );
}

/** Days in the range that took payments but have no close. */
function NotClosedList({
    rows,
    showCentre,
    centreOf,
    onOpen,
    canOpen,
}: {
    rows: DayNotClosed[];
    showCentre: boolean;
    centreOf: (subOrgId: string | null | undefined) => string;
    onOpen: (row: DayNotClosed) => void;
    canOpen: (row: DayNotClosed) => boolean;
}) {
    const { t } = useTranslation(FEE_CONTROLS_NS);
    const [showAll, setShowAll] = useState(false);
    const shown = showAll ? rows : rows.slice(0, 5);
    return (
        <div className="flex flex-col gap-2 rounded-lg border border-warning-200 bg-warning-50 p-4">
            <h3 className="text-body font-semibold text-neutral-800">
                {t('dayClose.notClosed.title', { count: rows.length })}
            </h3>
            <ul className="flex flex-col divide-y divide-warning-200">
                {shown.map((row) => (
                    <li
                        key={`${row.sub_org_id ?? ''}-${row.business_date}`}
                        className="flex flex-wrap items-center justify-between gap-2 py-2 text-body"
                    >
                        <span className="text-neutral-800">
                            {dayText(row.business_date)}
                            {showCentre && ` · ${centreOf(row.sub_org_id)}`}
                        </span>
                        <span className="flex items-center gap-3">
                            <span className="tabular-nums text-neutral-600">
                                {t('dayClose.notClosed.row', {
                                    count: row.payment_count,
                                    amount: money(row.total_amount),
                                })}
                            </span>
                            {canOpen(row) && (
                                <MyButton
                                    type="button"
                                    buttonType="text"
                                    scale="small"
                                    onClick={() => onOpen(row)}
                                >
                                    {t('dayClose.view')}
                                </MyButton>
                            )}
                        </span>
                    </li>
                ))}
            </ul>
            {rows.length > 5 && (
                <div>
                    <MyButton
                        type="button"
                        buttonType="text"
                        scale="small"
                        onClick={() => setShowAll((value) => !value)}
                    >
                        {showAll
                            ? t('dayClose.notClosed.showLess')
                            : t('dayClose.notClosed.showAll', { count: rows.length })}
                    </MyButton>
                </div>
            )}
        </div>
    );
}
