import { Steps, stepStates } from '@/components/design-system/steps';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { StudentFeePaymentRowDTO, StudentFeeDueDTO } from '@/types/manage-finances';
import { AllocatePaymentResponse } from '@/services/manage-finances';
import { StudentSearchStep } from './StudentSearchStep';
import { InstallmentSelectionStep } from './InstallmentSelectionStep';
import { PaymentDetailsStep } from './PaymentDetailsStep';
import { PaymentSuccessStep } from './PaymentSuccessStep';

type WizardStep = 'search' | 'select' | 'payment' | 'success';

function buildSteps(t: TFunction): { key: WizardStep; label: string }[] {
    return [
        { key: 'search', label: t('steps.searchStudent') },
        { key: 'select', label: t('steps.selectInstallments') },
        { key: 'payment', label: t('steps.paymentDetails') },
        { key: 'success', label: t('steps.done') },
    ];
}

export function PayInstallmentsMain() {
    const { t } = useTranslation('financialManagementPayInstallmentsMain');
    const STEPS = buildSteps(t);
    const [step, setStep] = useState<WizardStep>('search');
    const [selectedStudent, setSelectedStudent] = useState<StudentFeePaymentRowDTO | null>(null);
    const [selectedDues, setSelectedDues] = useState<StudentFeeDueDTO[]>([]);
    const [paidAmount, setPaidAmount] = useState<number>(0);
    const [receipt, setReceipt] = useState<AllocatePaymentResponse | undefined>();

    const handleSelectStudent = (student: StudentFeePaymentRowDTO) => {
        setSelectedStudent(student);
        setStep('select');
    };

    const handleProceedToPayment = (dues: StudentFeeDueDTO[]) => {
        setSelectedDues(dues);
        setStep('payment');
    };

    const handlePaymentSuccess = (amount: number, receiptData?: AllocatePaymentResponse) => {
        setPaidAmount(amount);
        setReceipt(receiptData);
        setStep('success');
    };

    const handleBackToSelect = () => {
        setStep('select');
    };

    const handleReset = () => {
        setSelectedStudent(null);
        setSelectedDues([]);
        setPaidAmount(0);
        setReceipt(undefined);
        setStep('search');
    };

    const stepIndex = STEPS.findIndex((s) => s.key === step);

    return (
        <div className="flex flex-col gap-6 flex-1 min-h-0">
            <Steps
                steps={STEPS.map((item, i) => ({
                    ...item,
                    // On the last screen the payment is made: nothing is still to do.
                    state: step === 'success' ? 'done' : stepStates(STEPS.length, stepIndex)[i]!,
                }))}
            />

            {/* Step Content */}
            {step === 'search' && <StudentSearchStep onSelectStudent={handleSelectStudent} />}
            {step === 'select' && selectedStudent && (
                <InstallmentSelectionStep
                    student={selectedStudent}
                    onBack={handleReset}
                    onProceedToPayment={handleProceedToPayment}
                />
            )}
            {step === 'payment' && selectedStudent && selectedDues.length > 0 && (
                <PaymentDetailsStep
                    student={selectedStudent}
                    selectedDues={selectedDues}
                    onBack={handleBackToSelect}
                    onSuccess={handlePaymentSuccess}
                />
            )}
            {step === 'success' && selectedStudent && (
                <PaymentSuccessStep
                    studentName={selectedStudent.student_name}
                    receipt={receipt}
                    onPayAnother={handleReset}
                />
            )}
        </div>
    );
}
