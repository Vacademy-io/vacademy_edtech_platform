/**
 * The period lock: payments dated on or before the lock date can no longer be recorded,
 * voided or deleted until an admin releases the lock. A lock in force only moves forward.
 */
import { useMemo, useState } from 'react';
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
import { Skeleton } from '@/components/ui/skeleton';
import {
    FEE_CONTROLS_NS,
    LoadFailed,
    dayText,
    useFeeRefusalToast,
    whenText,
} from '@/components/fee-controls/parts';
import { useUserNames } from '@/routes/announcement/history/-hooks/useRecipientNames';
import {
    PERIOD_LOCK_QUERY_KEY,
    fetchPeriodLock,
    releasePeriodLock,
    setPeriodLock,
    shiftIsoDate,
    todayIso,
    type PeriodLock,
} from '@/services/fee-controls';
import { useClientPage } from '../ClassroomPanels/TableParts';

interface LockFormValues {
    lockedThrough: string;
    note: string;
}

export function PeriodLockCard({ instituteId }: { instituteId: string }) {
    const { t } = useTranslation(FEE_CONTROLS_NS);
    const queryClient = useQueryClient();
    const showRefusal = useFeeRefusalToast();
    const [confirmLock, setConfirmLock] = useState<LockFormValues | null>(null);
    const [confirmRelease, setConfirmRelease] = useState(false);
    const [busy, setBusy] = useState(false);

    const yesterday = shiftIsoDate(todayIso(), 1);

    const query = useQuery({
        queryKey: [PERIOD_LOCK_QUERY_KEY, instituteId],
        queryFn: () => fetchPeriodLock(instituteId),
        enabled: !!instituteId,
        retry: 1,
    });
    const state = query.data;
    const lockedThrough = state?.locked_through ?? null;
    const history = useMemo(() => state?.history ?? [], [state]);

    const { names } = useUserNames(
        useMemo(
            () => history.flatMap((row) => [row.locked_by_user_id, row.released_by_user_id]),
            [history]
        )
    );
    const person = (id: string | null | undefined) => (id && names.get(id)) || t('lock.someone');

    const schema = useMemo(
        () =>
            z.object({
                lockedThrough: z
                    .string()
                    .min(1, t('lock.errors.dateRequired'))
                    .refine((value) => !value || value <= yesterday, t('lock.errors.beforeToday'))
                    .refine(
                        (value) => !value || !lockedThrough || value > lockedThrough,
                        t('lock.errors.forwardOnly')
                    ),
                note: z.string().max(500, t('lock.errors.noteTooLong')),
            }),
        [t, yesterday, lockedThrough]
    );

    const form = useForm<LockFormValues>({
        resolver: zodResolver(schema),
        defaultValues: { lockedThrough: '', note: '' },
        mode: 'onBlur',
    });

    const apply = (next: Awaited<ReturnType<typeof fetchPeriodLock>>) =>
        queryClient.setQueryData([PERIOD_LOCK_QUERY_KEY, instituteId], next);

    const doLock = async (values: LockFormValues) => {
        setBusy(true);
        try {
            apply(await setPeriodLock(instituteId, values.lockedThrough, values.note));
            form.reset({ lockedThrough: '', note: '' });
            toast.success(t('lock.toasts.locked', { date: dayText(values.lockedThrough) }));
        } catch (error) {
            showRefusal(error, t('lock.toasts.lockFailed'));
        } finally {
            setBusy(false);
        }
    };

    const doRelease = async () => {
        setBusy(true);
        try {
            apply(await releasePeriodLock(instituteId));
            toast.success(t('lock.toasts.released'));
        } catch (error) {
            showRefusal(error, t('lock.toasts.releaseFailed'));
        } finally {
            setBusy(false);
        }
    };

    const columns = useMemo<ColumnDef<PeriodLock>[]>(
        () => [
            {
                id: 'locked_through',
                header: t('lock.columns.lockedThrough'),
                size: 180,
                cell: ({ row }) => (
                    <div className="flex flex-wrap items-center gap-2">
                        <span className="text-body font-semibold text-neutral-800">
                            {dayText(row.original.locked_through)}
                        </span>
                        {row.original.in_force && (
                            <StatusChip
                                text={t('lock.inForce')}
                                textSize="text-caption"
                                status="WARNING"
                                showIcon={false}
                            />
                        )}
                    </div>
                ),
            },
            {
                id: 'locked_by',
                header: t('lock.columns.lockedBy'),
                size: 220,
                cell: ({ row }) => (
                    <div className="flex flex-col">
                        <span>{person(row.original.locked_by_user_id)}</span>
                        <span className="text-caption text-neutral-500">
                            {whenText(row.original.created_at)}
                        </span>
                    </div>
                ),
            },
            {
                id: 'released',
                header: t('lock.columns.released'),
                size: 220,
                cell: ({ row }) =>
                    row.original.released_at ? (
                        <div className="flex flex-col">
                            <span>{person(row.original.released_by_user_id)}</span>
                            <span className="text-caption text-neutral-500">
                                {whenText(row.original.released_at)}
                            </span>
                        </div>
                    ) : (
                        <span className="text-caption text-neutral-500">{t('none')}</span>
                    ),
            },
            {
                id: 'note',
                header: t('lock.columns.note'),
                size: 260,
                cell: ({ row }) =>
                    row.original.note ? (
                        <span className="block truncate" title={row.original.note}>
                            {row.original.note}
                        </span>
                    ) : (
                        <span className="text-caption text-neutral-500">{t('none')}</span>
                    ),
            },
        ],
        // `person` is rebuilt each render from the names listed here.
        // eslint-disable-next-line react-hooks/exhaustive-deps
        [t, names]
    );

    const { page, setPage, totalPages, pageSize, tableData } = useClientPage(history);
    const current = state?.current ?? null;

    return (
        <Card>
            <CardHeader>
                <CardTitle>{t('lock.title')}</CardTitle>
                <CardDescription>{t('lock.description')}</CardDescription>
            </CardHeader>
            <CardContent className="flex flex-col gap-5">
                {query.isPending && (
                    <div className="flex flex-col gap-4">
                        <Skeleton className="h-16 w-full" />
                        <Skeleton className="h-10 w-full" />
                    </div>
                )}

                {query.isError && !state && (
                    <LoadFailed
                        message={t('lock.loadFailed')}
                        retryLabel={t('retry')}
                        onRetry={() => void query.refetch()}
                    />
                )}

                {state && (
                    <>
                        <div className="flex flex-col gap-3 rounded-lg border border-neutral-200 bg-neutral-50 p-4 sm:flex-row sm:items-center sm:justify-between">
                            <div className="flex min-w-0 items-start gap-3">
                                {lockedThrough ? (
                                    <LockSimple className="mt-0.5 size-5 shrink-0 text-warning-600" />
                                ) : (
                                    <LockSimpleOpen className="mt-0.5 size-5 shrink-0 text-neutral-500" />
                                )}
                                <div className="flex min-w-0 flex-col gap-1">
                                    <span className="text-subtitle font-semibold text-neutral-800">
                                        {lockedThrough
                                            ? t('lock.closedUpTo', { date: dayText(lockedThrough) })
                                            : t('lock.notLocked')}
                                    </span>
                                    <span className="text-caption text-neutral-600">
                                        {lockedThrough && current
                                            ? t('lock.lockedByOn', {
                                                  name: person(current.locked_by_user_id),
                                                  when: whenText(current.created_at),
                                              })
                                            : t('lock.notLockedHelp')}
                                    </span>
                                    {lockedThrough && current?.note && (
                                        <span className="text-caption text-neutral-600">
                                            {current.note}
                                        </span>
                                    )}
                                </div>
                            </div>
                            {lockedThrough && (
                                <MyButton
                                    type="button"
                                    buttonType="secondary"
                                    scale="medium"
                                    className="shrink-0"
                                    disable={busy}
                                    onClick={() => setConfirmRelease(true)}
                                >
                                    <LockSimpleOpen />
                                    {t('lock.release')}
                                </MyButton>
                            )}
                        </div>

                        <Form {...form}>
                            <form
                                onSubmit={form.handleSubmit((values) => setConfirmLock(values))}
                                className="flex flex-col gap-4"
                                noValidate
                            >
                                <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
                                    <FormField
                                        control={form.control}
                                        name="lockedThrough"
                                        render={({ field: { value, onChange, ...field } }) => (
                                            <FormItem>
                                                <FormLabel>
                                                    {lockedThrough
                                                        ? t('lock.form.moveTo')
                                                        : t('lock.form.lockThrough')}
                                                </FormLabel>
                                                <FormControl>
                                                    <MyInput
                                                        {...field}
                                                        inputType="date"
                                                        max={yesterday}
                                                        min={
                                                            lockedThrough
                                                                ? shiftIsoDate(lockedThrough, -1)
                                                                : undefined
                                                        }
                                                        input={value}
                                                        onChangeFunction={onChange}
                                                        required
                                                    />
                                                </FormControl>
                                                <FormDescription>
                                                    {lockedThrough
                                                        ? t('lock.form.moveHelp')
                                                        : t('lock.form.dateHelp')}
                                                </FormDescription>
                                                <FormMessage />
                                            </FormItem>
                                        )}
                                    />
                                    <FormField
                                        control={form.control}
                                        name="note"
                                        render={({ field: { value, onChange, ...field } }) => (
                                            <FormItem>
                                                <FormLabel>{t('lock.form.note')}</FormLabel>
                                                <FormControl>
                                                    <MyInput
                                                        {...field}
                                                        inputType="text"
                                                        inputPlaceholder={t(
                                                            'lock.form.notePlaceholder'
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
                                    <MyButton type="submit" buttonType="primary" disable={busy}>
                                        <LockSimple />
                                        {lockedThrough
                                            ? t('lock.form.submitMove')
                                            : t('lock.form.submit')}
                                    </MyButton>
                                </div>
                            </form>
                        </Form>

                        {history.length > 0 && (
                            <div className="flex flex-col gap-3">
                                <h3 className="text-subtitle font-semibold text-neutral-800">
                                    {t('lock.history')}
                                </h3>
                                <div className="overflow-x-auto">
                                    <MyTable<PeriodLock>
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
                                        totalElements={history.length}
                                        pageSize={pageSize}
                                    />
                                )}
                            </div>
                        )}
                    </>
                )}
            </CardContent>

            <AlertDialog
                open={confirmLock !== null}
                onOpenChange={(open) => !open && setConfirmLock(null)}
            >
                <AlertDialogContent>
                    <AlertDialogHeader>
                        <AlertDialogTitle>
                            {t('lock.confirmLock.title', {
                                date: dayText(confirmLock?.lockedThrough),
                            })}
                        </AlertDialogTitle>
                        <AlertDialogDescription>
                            {t('lock.confirmLock.body')}
                        </AlertDialogDescription>
                    </AlertDialogHeader>
                    <AlertDialogFooter>
                        <AlertDialogCancel>{t('cancel')}</AlertDialogCancel>
                        <AlertDialogAction
                            onClick={() => {
                                const values = confirmLock;
                                setConfirmLock(null);
                                if (values) void doLock(values);
                            }}
                        >
                            {t('lock.confirmLock.confirm')}
                        </AlertDialogAction>
                    </AlertDialogFooter>
                </AlertDialogContent>
            </AlertDialog>

            <AlertDialog open={confirmRelease} onOpenChange={setConfirmRelease}>
                <AlertDialogContent>
                    <AlertDialogHeader>
                        <AlertDialogTitle>{t('lock.confirmRelease.title')}</AlertDialogTitle>
                        <AlertDialogDescription>
                            {t('lock.confirmRelease.body', { date: dayText(lockedThrough) })}
                        </AlertDialogDescription>
                    </AlertDialogHeader>
                    <AlertDialogFooter>
                        <AlertDialogCancel>{t('cancel')}</AlertDialogCancel>
                        <AlertDialogAction
                            className="bg-danger-600 hover:bg-danger-700"
                            onClick={() => {
                                setConfirmRelease(false);
                                void doRelease();
                            }}
                        >
                            {t('lock.confirmRelease.confirm')}
                        </AlertDialogAction>
                    </AlertDialogFooter>
                </AlertDialogContent>
            </AlertDialog>
        </Card>
    );
}
