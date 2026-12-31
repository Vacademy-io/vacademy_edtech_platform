import { CheckCircle, DownloadSimple } from '@phosphor-icons/react';
import dayjs from 'dayjs';
import { useTranslation } from 'react-i18next';
import { AllocatePaymentResponse, ReceiptLineItem } from '@/services/manage-finances';
import { MyButton } from '@/components/design-system/button';
import { SectionCard } from '@/components/design-system/section-card';
import {
    Table,
    TableBody,
    TableCell,
    TableFooter,
    TableHead,
    TableHeader,
    TableRow,
} from '@/components/ui/table';
import { AdjustmentAmount, Fact, Facts, FeeStatusPill, rupees } from './parts';

interface PaymentSuccessStepProps {
    studentName: string;
    receipt?: AllocatePaymentResponse;
    onPayAnother: () => void;
}

export function PaymentSuccessStep({
    studentName,
    receipt,
    onPayAnother,
}: PaymentSuccessStepProps) {
    const { t } = useTranslation('financialManagementPaymentSuccessStep');
    const hasReceipt = receipt && receipt.invoice_id;
    const totalConcession = receipt?.total_concession ?? 0;
    const totalPenalty = receipt?.total_penalty ?? 0;
    const hasAnyAdjustment =
        (receipt?.line_items ?? []).some((item) => item.adjustment_status === 'APPROVED') ||
        totalConcession > 0 ||
        totalPenalty > 0;

    // Label and figure of each line under the table; the figure sits under "Paid".
    const totals = [
        { label: t('totals.totalExpected'), value: rupees(receipt?.total_expected ?? 0) },
        ...(totalConcession > 0
            ? [{ label: t('totals.totalConcession'), value: `\u2212${rupees(totalConcession)}` }]
            : []),
        ...(totalPenalty > 0
            ? [{ label: t('totals.totalPenalty'), value: `+${rupees(totalPenalty)}` }]
            : []),
        { label: t('totals.totalPaid'), value: rupees(receipt?.total_paid ?? 0) },
        { label: t('table.outstanding'), value: rupees(receipt?.balance_due ?? 0) },
    ];

    return (
        <div className="space-y-4">
            <div className="flex flex-wrap items-center gap-4">
                <CheckCircle size={32} className="shrink-0 text-success-600" />
                <div className="min-w-0 flex-1">
                    <h2 className="text-h3 text-neutral-900">
                        {t('paymentSubmitted')}
                        {receipt?.amount_paid_now != null && (
                            <span className="tabular-nums">
                                {' · '}
                                {rupees(receipt.amount_paid_now)}
                            </span>
                        )}
                    </h2>
                    <p className="text-body text-neutral-600">
                        {t('paymentRecordedFor')}{' '}
                        <span className="font-medium text-neutral-900">{studentName}</span>.
                        {!hasReceipt && ` ${t('receiptWillBeGenerated')}`}
                    </p>
                </div>
                <div className="flex flex-wrap items-center gap-2">
                    {receipt?.download_url && (
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="medium"
                            onClick={() => window.open(receipt.download_url, '_blank', 'noopener')}
                        >
                            <DownloadSimple size={16} />
                            {t('downloadReceipt')}
                        </MyButton>
                    )}
                    <MyButton
                        type="button"
                        buttonType="primary"
                        scale="medium"
                        onClick={onPayAnother}
                    >
                        {t('payForAnotherStudent')}
                    </MyButton>
                </div>
            </div>

            {hasReceipt && (
                <SectionCard
                    flush
                    title={`${t('receipt.receiptNo')} ${receipt.receipt_number ?? ''}`}
                    description={
                        receipt.receipt_date
                            ? dayjs(receipt.receipt_date).format('D MMM YYYY')
                            : undefined
                    }
                >
                    {(receipt.payment_mode || receipt.transaction_id) && (
                        <div className="border-b border-neutral-200 px-5">
                            <Facts>
                                {receipt.payment_mode && (
                                    <Fact label={t('receipt.modeLabel')}>
                                        {receipt.payment_mode}
                                    </Fact>
                                )}
                                {receipt.transaction_id && (
                                    <Fact label={t('receipt.txnIdLabel')}>
                                        {receipt.transaction_id}
                                    </Fact>
                                )}
                            </Facts>
                        </div>
                    )}
                    {receipt.line_items && receipt.line_items.length > 0 && (
                        <Table>
                            <TableHeader>
                                <TableRow>
                                    <TableHead>{t('table.feeType')}</TableHead>
                                    <TableHead>{t('table.dueDate')}</TableHead>
                                    <TableHead className="text-end">
                                        {t('table.expected')}
                                    </TableHead>
                                    {hasAnyAdjustment && (
                                        <TableHead className="text-end">
                                            {t('table.adjustment')}
                                        </TableHead>
                                    )}
                                    <TableHead className="text-end">{t('table.paid')}</TableHead>
                                    <TableHead className="text-end">
                                        {t('table.outstanding')}
                                    </TableHead>
                                    <TableHead>{t('table.status')}</TableHead>
                                </TableRow>
                            </TableHeader>
                            <TableBody>
                                {receipt.line_items.map((item: ReceiptLineItem, idx: number) => (
                                    <TableRow key={idx}>
                                        <TableCell>
                                            <span className="font-medium text-neutral-900">
                                                {item.fee_type_name || '\u2014'}
                                            </span>
                                            {item.cpo_name && (
                                                <span className="block text-caption text-neutral-600">
                                                    {item.cpo_name}
                                                </span>
                                            )}
                                        </TableCell>
                                        <TableCell className="whitespace-nowrap">
                                            {item.due_date
                                                ? dayjs(item.due_date).format('D MMM YYYY')
                                                : '\u2014'}
                                        </TableCell>
                                        <TableCell className="text-end tabular-nums">
                                            {rupees(item.amount_expected)}
                                        </TableCell>
                                        {hasAnyAdjustment && (
                                            <TableCell className="text-end">
                                                {item.adjustment_status === 'APPROVED' ? (
                                                    <AdjustmentAmount
                                                        type={item.adjustment_type}
                                                        amount={item.adjustment_amount || 0}
                                                    />
                                                ) : (
                                                    <span className="text-neutral-500">
                                                        {'\u2014'}
                                                    </span>
                                                )}
                                            </TableCell>
                                        )}
                                        <TableCell className="text-end tabular-nums">
                                            {rupees(item.amount_paid)}
                                        </TableCell>
                                        <TableCell className="text-end font-medium tabular-nums text-neutral-900">
                                            {item.balance > 0 ? rupees(item.balance) : '\u2014'}
                                        </TableCell>
                                        <TableCell>
                                            <FeeStatusPill status={item.status} />
                                        </TableCell>
                                    </TableRow>
                                ))}
                            </TableBody>
                            <TableFooter>
                                {totals.map((line, index) => (
                                    <TableRow
                                        key={line.label}
                                        className={
                                            index === totals.length - 1 ? undefined : 'font-normal'
                                        }
                                    >
                                        <TableCell colSpan={hasAnyAdjustment ? 5 : 4}>
                                            {line.label}
                                        </TableCell>
                                        <TableCell className="text-end tabular-nums text-neutral-900">
                                            {line.value}
                                        </TableCell>
                                        <TableCell />
                                    </TableRow>
                                ))}
                            </TableFooter>
                        </Table>
                    )}
                </SectionCard>
            )}
        </div>
    );
}
