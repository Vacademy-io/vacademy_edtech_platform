import { useRef, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { CircleNotch, ImageSquare, Trash, UploadSimple } from '@phosphor-icons/react';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { getPublicUrl } from '@/services/upload_file';
import { UploadFileInS3Public } from '@/routes/signup/-services/signup-services';
import { fetchInvoiceLogoFileId, setInvoiceLogoFileId } from './invoice-settings-service';

const LOGO_QUERY_KEY = ['invoice-logo-file-id'];

/**
 * INVOICE_SETTING.invoiceLogoFileId: the logo an invoice template prints when it asks for the
 * invoice logo, for an institute that bills under another brand. Saved on its own, like the
 * default template, so it never waits on (or is reverted by) the form above.
 */
export function InvoiceLogoSection() {
    const { t } = useTranslation('settingsInvoice');
    const queryClient = useQueryClient();
    const fileInputRef = useRef<HTMLInputElement>(null);
    const [isUploading, setIsUploading] = useState(false);

    const logoQuery = useQuery({ queryKey: LOGO_QUERY_KEY, queryFn: fetchInvoiceLogoFileId });
    const fileId = logoQuery.data ?? null;
    const urlQuery = useQuery({
        queryKey: ['invoice-logo-url', fileId],
        queryFn: () => getPublicUrl(fileId),
        enabled: !!fileId,
    });

    const saveMutation = useMutation({
        mutationFn: (next: string | null) => setInvoiceLogoFileId(next),
        onSuccess: (_, next) => {
            queryClient.invalidateQueries({ queryKey: LOGO_QUERY_KEY });
            toast.success(next ? t('invoiceLogo.saved') : t('invoiceLogo.removed'));
        },
        onError: () => toast.error(t('invoiceLogo.saveFailed')),
    });

    const handleFile = async (e: React.ChangeEvent<HTMLInputElement>) => {
        const file = e.target.files?.[0];
        if (!file) return;
        try {
            const uploaded = await UploadFileInS3Public(
                file,
                setIsUploading,
                getCurrentInstituteId() || 'admin',
                'INSTITUTE_BRANDING'
            );
            if (uploaded) {
                saveMutation.mutate(uploaded);
            } else {
                toast.error(t('invoiceLogo.uploadFailed'));
            }
        } catch {
            toast.error(t('invoiceLogo.uploadFailed'));
        } finally {
            setIsUploading(false);
            if (fileInputRef.current) fileInputRef.current.value = '';
        }
    };

    const busy = isUploading || saveMutation.isPending;

    return (
        <Card>
            <CardHeader>
                <CardTitle className="flex items-center gap-2 text-base">
                    <ImageSquare className="size-5" />
                    {t('invoiceLogo.title')}
                </CardTitle>
                <CardDescription>{t('invoiceLogo.description')}</CardDescription>
            </CardHeader>
            <CardContent>
                <input
                    ref={fileInputRef}
                    type="file"
                    accept="image/png,image/jpeg"
                    className="hidden"
                    onChange={handleFile}
                />
                {logoQuery.isLoading ? (
                    <div className="flex items-center gap-2 text-sm text-neutral-500">
                        <CircleNotch className="size-4 animate-spin" />
                        {t('invoiceLogo.loading')}
                    </div>
                ) : logoQuery.isError ? (
                    <p className="text-sm text-danger-600">{t('invoiceLogo.loadFailed')}</p>
                ) : (
                    <div className="flex flex-col gap-4 sm:flex-row sm:items-center">
                        <div className="flex h-20 w-full items-center justify-center rounded-md border border-neutral-200 bg-neutral-50 p-2 sm:w-64">
                            {fileId && urlQuery.data ? (
                                <img
                                    src={urlQuery.data}
                                    alt={t('invoiceLogo.previewAlt')}
                                    className="max-h-full max-w-full object-contain"
                                />
                            ) : fileId && urlQuery.isLoading ? (
                                <CircleNotch className="size-4 animate-spin text-neutral-500" />
                            ) : (
                                <span className="px-2 text-center text-xs text-neutral-500">
                                    {t('invoiceLogo.empty')}
                                </span>
                            )}
                        </div>
                        <div className="flex items-center gap-2">
                            <MyButton
                                type="button"
                                buttonType="secondary"
                                scale="medium"
                                disable={busy}
                                onClick={() => fileInputRef.current?.click()}
                            >
                                {busy ? (
                                    <CircleNotch className="me-2 size-4 animate-spin" />
                                ) : (
                                    <UploadSimple className="me-2 size-4" />
                                )}
                                {fileId ? t('invoiceLogo.change') : t('invoiceLogo.upload')}
                            </MyButton>
                            {fileId && (
                                <MyButton
                                    type="button"
                                    buttonType="text"
                                    scale="medium"
                                    disable={busy}
                                    onClick={() => saveMutation.mutate(null)}
                                >
                                    <Trash className="me-2 size-4" />
                                    {t('invoiceLogo.remove')}
                                </MyButton>
                            )}
                        </div>
                    </div>
                )}
            </CardContent>
        </Card>
    );
}
