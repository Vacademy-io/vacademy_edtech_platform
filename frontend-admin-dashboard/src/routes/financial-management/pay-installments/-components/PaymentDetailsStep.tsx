import { useState, useMemo } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { MyButton } from '@/components/design-system/button';
import dayjs from 'dayjs';
import { toast } from 'sonner';
import { useTranslation } from 'react-i18next';
import { useFeeRefusalToast } from '@/components/fee-controls/parts';
import { SectionCard } from '@/components/design-system/section-card';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import {
    Table,
    TableBody,
    TableCell,
    TableFooter,
    TableHead,
    TableHeader,
    TableRow,
} from '@/components/ui/table';
import { StudentFeePaymentRowDTO, StudentFeeDueDTO } from '@/types/manage-finances';
import { allocateSelectedPayment, AllocatePaymentResponse, getStudentDuesQueryKey } from '@/services/manage-finances';
import { getInstituteId } from '@/constants/helper';
import { ConfirmPaymentDialog } from './ConfirmPaymentDialog';
import { AdjustmentAmount, FeeStatusPill, StudentLine, rupees } from './parts';
import { OfflinePaymentFields } from '@/components/common/payments/OfflinePaymentFields';
import {
    findActiveMode,
    toOfflinePaymentDetailsPayload,
    useOfflinePaymentModes,
    type OfflinePaymentDetails,
} from '@/services/offline-payment-modes';

// ─── Component ──────────────────────────────────────────────────────────────

interface PaymentDetailsStepProps {
    student: StudentFeePaymentRowDTO;
    selectedDues: StudentFeeDueDTO[];
    onBack: () => void;
    onSuccess: (amount: number, receipt?: AllocatePaymentResponse) => void;
}

export function PaymentDetailsStep({
    student,
    selectedDues,
    onBack,
    onSuccess,
}: PaymentDetailsStepProps) {
    const queryClient = useQueryClient();
    const { t } = useTranslation('financialManagementPaymentDetailsStep');
    const showRefusal = useFeeRefusalToast();
    // How it was paid: the institute's offline payment modes (Settings → Payment Settings).
    const { data: offlineModes } = useOfflinePaymentModes();
    const [details, setDetails] = useState<OfflinePaymentDetails>({});
    const [detailsError, setDetailsError] = useState<string | null>(null);
    const mode = findActiveMode(offlineModes, details.mode);
    const modeLabel = mode
        ? [mode.label, mode.sub_modes?.find((s) => s.code === details.sub_mode)?.label].filter(Boolean).join(' · ')
        : '';
    const transactionId = details.reference ?? '';
    const [amount, setAmount] = useState('');
    const [remarks, setRemarks] = useState('');
    const [showConfirm, setShowConfirm] = useState(false);

    const totalDue = useMemo(
        () => selectedDues.reduce((sum, d) => sum + d.amount_due, 0),
        [selectedDues]
    );

    const { totalConcession, totalPenalty, showAdjustmentColumn } = useMemo(() => {
        let concession = 0;
        let penalty = 0;
        let hasAdjustment = false;
        for (const d of selectedDues) {
            if (d.adjustment_status === 'APPROVED') {
                hasAdjustment = true;
                if (d.adjustment_type === 'CONCESSION') concession += d.adjustment_amount || 0;
                else if (d.adjustment_type === 'PENALTY') penalty += d.adjustment_amount || 0;
            }
        }
        return { totalConcession: concession, totalPenalty: penalty, showAdjustmentColumn: hasAdjustment };
    }, [selectedDues]);

    const handleAmountChange = (value: string) => {
        if (value === '' || /^\d*\.?\d*$/.test(value)) {
            setAmount(value);
        }
    };

    const parsedAmount = parseFloat(amount) || 0;

    const mutation = useMutation<AllocatePaymentResponse, unknown>({
        mutationFn: () => {
            const instituteId = getInstituteId();
            if (!instituteId) throw new Error(t('errors.instituteIdNotFound'));

            // The remarks text stays as before for the allocation ledger and older receipts;
            // the structured details travel in payment_details.
            const remarkParts: string[] = [];
            if (modeLabel) remarkParts.push(`${t('remarks.modePrefix')}: ${modeLabel}`);
            if (transactionId.trim()) remarkParts.push(`${t('remarks.txnIdPrefix')}: ${transactionId.trim()}`);
            if (remarks.trim()) remarkParts.push(remarks.trim());

            return allocateSelectedPayment(student.student_id, {
                institute_id: instituteId,
                student_fee_payment_ids: selectedDues.map((d) => d.id),
                amount: parsedAmount,
                remarks: remarkParts.join(' | '),
                payment_details: toOfflinePaymentDetailsPayload(details),
            });
        },
        onSuccess: (data) => {
            toast.success(t('toast.paymentSubmitted'));
            queryClient.invalidateQueries({
                queryKey: getStudentDuesQueryKey(student.student_id),
            });
            onSuccess(parsedAmount, data);
        },
        onError: (err: unknown) => {
            showRefusal(err, t('toast.paymentFailed'));
        },
    });

    const handleSubmit = () => {
        if (parsedAmount <= 0) return;
        setShowConfirm(true);
    };

    const handleConfirm = () => {
        setShowConfirm(false);
        mutation.mutate();
    };

    return (
        <div className="space-y-4">
            <StudentLine
                name={student.student_name}
                phone={student.phone}
                backLabel={t('backToInstallments')}
                onBack={onBack}
            />

            <div className="grid grid-cols-1 items-start gap-4 lg:grid-cols-3">
                <SectionCard
                    flush
                    className="lg:col-span-2"
                    title={t('selectedInstallments', { count: selectedDues.length })}
                >
                    <Table>
                        <TableHeader>
                            <TableRow>
                                <TableHead>{t('table.feeType')}</TableHead>
                                <TableHead className="text-end">{t('table.expected')}</TableHead>
                                {showAdjustmentColumn && (
                                    <TableHead className="text-end">
                                        {t('table.adjustment')}
                                    </TableHead>
                                )}
                                <TableHead className="text-end">{t('table.paid')}</TableHead>
                                <TableHead className="text-end">{t('table.outstanding')}</TableHead>
                                <TableHead>{t('table.dueDate')}</TableHead>
                                <TableHead>{t('table.status')}</TableHead>
                            </TableRow>
                        </TableHeader>
                        <TableBody>
                            {selectedDues.map((inst) => (
                                <TableRow key={inst.id}>
                                    <TableCell>
                                        <span className="font-medium text-neutral-900">
                                            {inst.fee_type_name}
                                        </span>
                                        {inst.cpo_name && (
                                            <span className="block text-caption text-neutral-600">
                                                {inst.cpo_name}
                                            </span>
                                        )}
                                    </TableCell>
                                    <TableCell className="text-end tabular-nums">
                                        {rupees(inst.amount_expected)}
                                    </TableCell>
                                    {showAdjustmentColumn && (
                                        <TableCell className="text-end">
                                            {inst.adjustment_status === 'APPROVED' ? (
                                                <AdjustmentAmount
                                                    type={inst.adjustment_type}
                                                    amount={inst.adjustment_amount || 0}
                                                />
                                            ) : (
                                                <span className="text-neutral-500">{'\u2014'}</span>
                                            )}
                                        </TableCell>
                                    )}
                                    <TableCell className="text-end tabular-nums">
                                        {rupees(inst.amount_paid)}
                                    </TableCell>
                                    <TableCell className="text-end font-medium tabular-nums text-neutral-900">
                                        {rupees(inst.amount_due)}
                                    </TableCell>
                                    <TableCell className="whitespace-nowrap">
                                        {inst.due_date
                                            ? dayjs(inst.due_date).format('D MMM YYYY')
                                            : '\u2014'}
                                    </TableCell>
                                    <TableCell>
                                        <FeeStatusPill
                                            status={inst.is_overdue ? 'OVERDUE' : inst.status}
                                        />
                                    </TableCell>
                                </TableRow>
                            ))}
                        </TableBody>
                        <TableFooter>
                            {showAdjustmentColumn && totalConcession > 0 && (
                                <TableRow className="font-normal">
                                    <TableCell colSpan={2}>{t('totals.totalConcession')}</TableCell>
                                    <TableCell className="text-end tabular-nums">
                                        {'\u2212'}
                                        {rupees(totalConcession)}
                                    </TableCell>
                                    <TableCell colSpan={4} />
                                </TableRow>
                            )}
                            {showAdjustmentColumn && totalPenalty > 0 && (
                                <TableRow className="font-normal">
                                    <TableCell colSpan={2}>{t('totals.totalPenalty')}</TableCell>
                                    <TableCell className="text-end tabular-nums">
                                        +{rupees(totalPenalty)}
                                    </TableCell>
                                    <TableCell colSpan={4} />
                                </TableRow>
                            )}
                            <TableRow>
                                <TableCell colSpan={showAdjustmentColumn ? 4 : 3}>
                                    {t('totals.totalOutstanding')}
                                </TableCell>
                                <TableCell className="text-end tabular-nums text-neutral-900">
                                    {rupees(totalDue)}
                                </TableCell>
                                <TableCell colSpan={2} />
                            </TableRow>
                        </TableFooter>
                    </Table>
                </SectionCard>

                <SectionCard title={t('paymentDetails')} bodyClassName="space-y-4">
                    {/* How it was paid: mode, option (e.g. PhonePe), reference, proof. */}
                    <OfflinePaymentFields
                        value={details}
                        onChange={setDetails}
                        onErrorChange={setDetailsError}
                        showDate
                        numbering={{
                            userPlanId: selectedDues[0]?.user_plan_id ?? null,
                            userId: student.student_id,
                        }}
                    />

                    <div className="space-y-1.5">
                        <Label htmlFor="payment-amount">{t('amount')}</Label>
                        <div className="relative">
                            <span className="absolute start-3 top-1/2 -translate-y-1/2 text-body text-neutral-600">
                                {'\u20B9'}
                            </span>
                            <Input
                                id="payment-amount"
                                inputMode="decimal"
                                value={amount}
                                onChange={(e) => handleAmountChange(e.target.value)}
                                placeholder={totalDue.toString()}
                                className="ps-7 tabular-nums"
                            />
                        </div>
                        {parsedAmount > totalDue && (
                            <p className="text-caption text-warning-700">{t('amountExceedsDue')}</p>
                        )}
                    </div>

                    <div className="space-y-1.5">
                        <Label htmlFor="payment-remarks">
                            {t('remarksLabel')}{' '}
                            <span className="font-normal text-neutral-600">({t('optional')})</span>
                        </Label>
                        <Input
                            id="payment-remarks"
                            value={remarks}
                            onChange={(e) => setRemarks(e.target.value)}
                            placeholder={t('placeholders.remarks')}
                        />
                    </div>

                    <MyButton
                        type="button"
                        buttonType="primary"
                        scale="large"
                        className="w-full"
                        onClick={handleSubmit}
                        disable={parsedAmount <= 0 || mutation.isPending || !!detailsError}
                    >
                        {mutation.isPending
                            ? t('processing')
                            : parsedAmount > 0
                              ? `${t('submitPayment')} · ${rupees(parsedAmount)}`
                              : t('submitPayment')}
                    </MyButton>
                </SectionCard>
            </div>

            <ConfirmPaymentDialog
                open={showConfirm}
                onOpenChange={setShowConfirm}
                studentName={student.student_name}
                amount={parsedAmount}
                installmentCount={selectedDues.length}
                paymentMode={modeLabel}
                transactionId={transactionId.trim() || undefined}
                isSubmitting={mutation.isPending}
                onConfirm={handleConfirm}
            />
        </div>
    );
}
