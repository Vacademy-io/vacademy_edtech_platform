import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { Label } from '@/components/ui/label';
import { formatCurrency } from '@/lib/formatters';
import { localToday } from '@/components/shared/intakes/intakes';
import { serverMessage } from '@/routes/audience-manager/onboarding/-services/step-types';
import { fallbackCurrency } from '@/utils/institute-currency';
import {
    billedFrom,
    useChangeOptionalFee,
    useOptionalFees,
    type OptionalFee,
} from './optional-fees';

interface OptionalFeesBlockProps {
    userPlanId: string;
    userId: string;
    currency?: string | null;
}

/**
 * The optional parts of a student's fee plan, with a way to start one part-way through the year
 * and to stop one. Shows nothing when the plan has no optional part.
 */
export function OptionalFeesBlock({ userPlanId, userId, currency }: OptionalFeesBlockProps) {
    const { t } = useTranslation('manageStudentsOptionalFees');
    const { data } = useOptionalFees(userPlanId);
    const change = useChangeOptionalFee(userPlanId, userId);
    const [open, setOpen] = useState<{ id: string; action: 'add' | 'stop' } | null>(null);
    const [fromDate, setFromDate] = useState(localToday());
    const [reason, setReason] = useState('');
    const money = (amount: number) => formatCurrency(amount ?? 0, currency || fallbackCurrency());

    if (!data || data.length === 0) return null;

    const start = (fee: OptionalFee, action: 'add' | 'stop') => {
        setOpen({ id: fee.id, action });
        setFromDate(localToday());
        setReason('');
    };
    const confirm = (fee: OptionalFee) => {
        if (!open) return;
        change.mutate(
            { feeId: fee.id, action: open.action, fromDate, reason: reason.trim() || undefined },
            {
                onSuccess: () => {
                    toast.success(
                        t(open.action === 'add' ? 'added' : 'stopped', { name: fee.name })
                    );
                    setOpen(null);
                },
                onError: (error) => toast.error(serverMessage(error, t('failed'))),
            }
        );
    };

    return (
        <div className="rounded-lg border border-neutral-200">
            <p className="border-b border-neutral-100 px-3 py-2 text-caption font-medium text-neutral-700">
                {t('title')}
            </p>
            <ul className="divide-y divide-neutral-100">
                {data.map((fee) => {
                    const editing = open?.id === fee.id ? open.action : null;
                    const bill = billedFrom(fee, fromDate);
                    return (
                        <li key={fee.id} className="flex flex-col gap-2 px-3 py-2.5">
                            <div className="flex flex-wrap items-center justify-between gap-2">
                                <div className="min-w-0">
                                    <p className="text-body font-medium text-neutral-900">
                                        {fee.name}
                                    </p>
                                    <p className="text-caption text-neutral-500">
                                        {fee.taken
                                            ? t('taking', { owed: money(fee.owed) })
                                            : t('notTaking', { total: money(fee.total) })}
                                    </p>
                                </div>
                                {!editing && (
                                    <MyButton
                                        type="button"
                                        buttonType="secondary"
                                        scale="small"
                                        disable={fee.taken && fee.owed <= 0}
                                        onClick={() => start(fee, fee.taken ? 'stop' : 'add')}
                                    >
                                        {t(fee.taken ? 'stop' : 'add')}
                                    </MyButton>
                                )}
                            </div>
                            {editing && (
                                <div className="flex flex-col gap-2 rounded-lg bg-neutral-50 p-3">
                                    <div className="flex flex-col gap-1">
                                        <Label htmlFor={`optional-from-${fee.id}`}>
                                            {t(editing === 'add' ? 'fromAdd' : 'fromStop')}
                                        </Label>
                                        <input
                                            id={`optional-from-${fee.id}`}
                                            type="date"
                                            value={fromDate}
                                            onChange={(event) =>
                                                setFromDate(event.target.value || localToday())
                                            }
                                            className="h-9 w-44 rounded-md border border-neutral-300 bg-white px-2 text-body"
                                        />
                                    </div>
                                    {editing === 'add' ? (
                                        <p className="text-caption text-neutral-700">
                                            {bill.count === 0
                                                ? t('nothingLeft')
                                                : t('willBill', {
                                                      amount: money(bill.amount),
                                                      count: bill.count,
                                                  })}
                                        </p>
                                    ) : (
                                        <>
                                            <div className="flex flex-col gap-1">
                                                <Label htmlFor={`optional-reason-${fee.id}`}>
                                                    {t('reason')}
                                                </Label>
                                                <input
                                                    id={`optional-reason-${fee.id}`}
                                                    type="text"
                                                    value={reason}
                                                    onChange={(event) =>
                                                        setReason(event.target.value)
                                                    }
                                                    className="h-9 rounded-md border border-neutral-300 bg-white px-2 text-body"
                                                />
                                            </div>
                                            <p className="text-caption text-neutral-700">
                                                {t('stopHint')}
                                            </p>
                                        </>
                                    )}
                                    <div className="flex justify-end gap-2">
                                        <MyButton
                                            type="button"
                                            buttonType="secondary"
                                            scale="small"
                                            disable={change.isPending}
                                            onClick={() => setOpen(null)}
                                        >
                                            {t('cancel')}
                                        </MyButton>
                                        <MyButton
                                            type="button"
                                            buttonType="primary"
                                            scale="small"
                                            disable={
                                                change.isPending ||
                                                (editing === 'add' && bill.count === 0)
                                            }
                                            onClick={() => confirm(fee)}
                                        >
                                            {t(editing === 'add' ? 'confirmAdd' : 'confirmStop')}
                                        </MyButton>
                                    </div>
                                </div>
                            )}
                        </li>
                    );
                })}
            </ul>
        </div>
    );
}
