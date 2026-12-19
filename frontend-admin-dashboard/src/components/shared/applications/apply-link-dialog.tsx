/** The link a family applies with themselves, to copy or send from the counsellor's own WhatsApp. */
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { Copy, WhatsappLogo } from '@phosphor-icons/react';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { getApplyLinks } from './applications';

export function ApplyLinkDialog({
    instituteId,
    userId,
    onClose,
}: {
    instituteId: string;
    userId: string;
    onClose: () => void;
}) {
    const { t } = useTranslation('applications');
    const {
        data: links,
        isLoading,
        isError,
        refetch,
    } = useQuery({
        queryKey: ['apply-links', instituteId, userId],
        queryFn: () => getApplyLinks(instituteId, userId),
        staleTime: 0,
        retry: 1,
    });

    const copy = async (url: string) => {
        try {
            await navigator.clipboard.writeText(url);
            toast.success(t('link.copied'));
        } catch {
            toast.error(t('link.copyFailed'));
        }
    };

    return (
        <MyDialog
            open
            onOpenChange={(open) => !open && onClose()}
            heading={t('link.title')}
            dialogWidth="w-full max-w-lg"
        >
            <div className="flex flex-col gap-4 p-6">
                <p className="text-body text-neutral-600">{t('link.hint')}</p>
                {isLoading ? (
                    <p className="text-body text-neutral-500">{t('link.loading')}</p>
                ) : isError ? (
                    <div className="flex items-center justify-between gap-2">
                        <p className="text-body text-danger-600">{t('link.failed')}</p>
                        <MyButton buttonType="secondary" scale="small" onClick={() => refetch()}>
                            {t('link.retry')}
                        </MyButton>
                    </div>
                ) : !links?.length ? (
                    <p className="text-body text-neutral-500">{t('link.none')}</p>
                ) : (
                    links.map((link) => (
                        <div
                            key={link.intake_id}
                            className="flex flex-col gap-2 rounded-lg border border-neutral-200 p-3"
                        >
                            <p className="text-body font-medium text-neutral-900">
                                {link.intake_name}
                            </p>
                            <p className="break-all text-caption text-neutral-500">{link.url}</p>
                            <div className="flex flex-wrap gap-2">
                                <MyButton
                                    buttonType="primary"
                                    scale="small"
                                    onClick={() => copy(link.url)}
                                >
                                    <Copy size={14} /> {t('link.copy')}
                                </MyButton>
                                <MyButton
                                    buttonType="secondary"
                                    scale="small"
                                    onClick={() =>
                                        window.open(
                                            `https://wa.me/?text=${encodeURIComponent(
                                                t('link.message', {
                                                    intake: link.intake_name,
                                                    url: link.url,
                                                })
                                            )}`,
                                            '_blank',
                                            'noopener'
                                        )
                                    }
                                >
                                    <WhatsappLogo size={14} /> {t('link.whatsapp')}
                                </MyButton>
                            </div>
                        </div>
                    ))
                )}
            </div>
        </MyDialog>
    );
}
