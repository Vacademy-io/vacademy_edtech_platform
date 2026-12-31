import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import {
    Dialog,
    DialogContent,
    DialogHeader,
    DialogTitle,
    DialogDescription,
} from '@/components/ui/dialog';
import { Input } from '@/components/ui/input';
import { DownloadSimple, EnvelopeSimple, SpinnerGap } from '@phosphor-icons/react';
import { Label } from '@/components/ui/label';
import { MyButton } from '@/components/design-system/button';

interface InvoiceActionDialogProps {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    studentName: string;
    studentEmail: string | null;
    isGenerating: boolean;
    isSendingEmail: boolean;
    onDownload: () => void;
    onSendEmail: (email: string) => void;
}

export function InvoiceActionDialog({
    open,
    onOpenChange,
    studentName,
    studentEmail,
    isGenerating,
    isSendingEmail,
    onDownload,
    onSendEmail,
}: InvoiceActionDialogProps) {
    const { t } = useTranslation('financialManagementInvoiceActionDialog');
    const [email, setEmail] = useState(studentEmail || '');
    const [showEmailInput, setShowEmailInput] = useState(false);

    const isBusy = isGenerating || isSendingEmail;

    const handleSendEmail = () => {
        if (!email.trim()) return;
        onSendEmail(email.trim());
    };

    return (
        <Dialog
            open={open}
            onOpenChange={(v) => {
                if (!isBusy) {
                    onOpenChange(v);
                    if (!v) setShowEmailInput(false);
                }
            }}
        >
            <DialogContent className="max-w-md gap-5">
                <DialogHeader>
                    <DialogTitle>{t('title')}</DialogTitle>
                    <DialogDescription>
                        {t('invoiceFor')}{' '}
                        <span className="font-medium text-neutral-900">{studentName}</span>
                    </DialogDescription>
                </DialogHeader>

                {showEmailInput && (
                    <div className="space-y-1.5">
                        <Label htmlFor="invoice-email">{t('recipientEmail')}</Label>
                        <Input
                            id="invoice-email"
                            type="email"
                            value={email}
                            onChange={(e) => setEmail(e.target.value)}
                            placeholder="student@example.com"
                            disabled={isBusy}
                        />
                    </div>
                )}

                <div className="flex flex-wrap justify-end gap-2">
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="medium"
                        onClick={onDownload}
                        disable={isBusy}
                    >
                        {isGenerating ? (
                            <SpinnerGap size={16} className="animate-spin" />
                        ) : (
                            <DownloadSimple size={16} />
                        )}
                        {isGenerating ? t('generating') : t('downloadInvoice')}
                    </MyButton>
                    {showEmailInput ? (
                        <MyButton
                            type="button"
                            buttonType="primary"
                            scale="medium"
                            onClick={handleSendEmail}
                            disable={!email.trim() || isBusy}
                        >
                            {isSendingEmail && <SpinnerGap size={16} className="animate-spin" />}
                            {isSendingEmail ? t('sending') : t('sendEmail')}
                        </MyButton>
                    ) : (
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="medium"
                            onClick={() => setShowEmailInput(true)}
                            disable={isBusy}
                        >
                            <EnvelopeSimple size={16} />
                            {t('sendInvoiceViaEmail')}
                        </MyButton>
                    )}
                </div>
            </DialogContent>
        </Dialog>
    );
}
