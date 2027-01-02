import { useTranslation } from 'react-i18next';
import {
    Dialog,
    DialogContent,
    DialogHeader,
    DialogTitle,
    DialogDescription,
} from '@/components/ui/dialog';
import { MyButton } from '@/components/design-system/button';
import { Fact, Facts, rupees } from './parts';


interface ConfirmPaymentDialogProps {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    studentName: string;
    amount: number;
    installmentCount: number;
    paymentMode?: string;
    transactionId?: string;
    isSubmitting: boolean;
    onConfirm: () => void;
}

export function ConfirmPaymentDialog({
    open,
    onOpenChange,
    studentName,
    amount,
    installmentCount,
    paymentMode,
    transactionId,
    isSubmitting,
    onConfirm,
}: ConfirmPaymentDialogProps) {
    const { t } = useTranslation('financialManagementConfirmPaymentDialog');
    return (
        <Dialog open={open} onOpenChange={onOpenChange}>
            <DialogContent className="max-w-md gap-5">
                <DialogHeader>
                    <DialogTitle>{t('title')}</DialogTitle>
                    <DialogDescription>{t('description')}</DialogDescription>
                </DialogHeader>

                <div className="space-y-3">
                    <Facts>
                        <Fact label={t('student')}>{studentName}</Fact>
                        <Fact label={t('installments')}>{installmentCount}</Fact>
                        {paymentMode && <Fact label={t('paymentMode')}>{paymentMode}</Fact>}
                        {transactionId && <Fact label={t('transactionId')}>{transactionId}</Fact>}
                        <Fact label={t('amount')}>
                            <span className="text-title">{rupees(amount)}</span>
                        </Fact>
                    </Facts>
                    <p className="text-caption text-neutral-600">{t('distributionNote')}</p>
                </div>

                <div className="flex justify-end gap-2">
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="medium"
                        onClick={() => onOpenChange(false)}
                        disable={isSubmitting}
                    >
                        {t('cancel')}
                    </MyButton>
                    <MyButton
                        type="button"
                        buttonType="primary"
                        scale="medium"
                        onClick={onConfirm}
                        disable={isSubmitting}
                    >
                        {isSubmitting ? t('processing') : t('confirmPayment')}
                    </MyButton>
                </div>
            </DialogContent>
        </Dialog>
    );
}
