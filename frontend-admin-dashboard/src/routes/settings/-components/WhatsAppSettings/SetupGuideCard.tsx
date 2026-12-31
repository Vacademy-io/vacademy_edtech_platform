import { useState } from 'react';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { DownloadSimple, LinkSimple } from '@phosphor-icons/react';
import { toast } from 'sonner';
import { useTranslation } from 'react-i18next';
import { SectionCard } from '@/components/design-system/section-card';

// Hosted on the public media CDN. A new version goes to a new dated key; the
// "-download" copy is stored with Content-Disposition: attachment.
const GUIDE_URL =
    'https://d1om4dxj9e7kkd.cloudfront.net/guides/whatsapp-integration-requirements-2026-10-26.pdf';
const GUIDE_DOWNLOAD_URL =
    'https://d1om4dxj9e7kkd.cloudfront.net/guides/whatsapp-integration-requirements-2026-10-26-download.pdf';

export function SetupGuideCard() {
    const { t } = useTranslation('settingsWhatsApp');
    const [previewOpen, setPreviewOpen] = useState(false);

    const handleDownload = () => {
        const link = document.createElement('a');
        link.href = GUIDE_DOWNLOAD_URL;
        link.rel = 'noopener';
        document.body.appendChild(link);
        link.click();
        link.remove();
    };

    const handleCopyLink = async () => {
        try {
            await navigator.clipboard.writeText(GUIDE_URL);
            toast.success(t('setupGuide.linkCopied'));
        } catch {
            toast.error(t('setupGuide.copyFailed'));
        }
    };

    const shareActions = (
        <>
            <MyButton buttonType="secondary" scale="small" onClick={handleCopyLink}>
                <LinkSimple className="size-4" />
                {t('setupGuide.copyLink')}
            </MyButton>
            <MyButton buttonType="secondary" scale="small" onClick={handleDownload}>
                <DownloadSimple className="size-4" />
                {t('setupGuide.download')}
            </MyButton>
        </>
    );

    return (
        <>
            <SectionCard
                title={t('setupGuide.title')}
                description={t('setupGuide.description')}
                actions={
                    <>
                        <MyButton
                            buttonType="text"
                            scale="small"
                            onClick={() => setPreviewOpen(true)}
                        >
                            {t('setupGuide.preview')}
                        </MyButton>
                        {shareActions}
                    </>
                }
            />

            <MyDialog
                heading={t('setupGuide.title')}
                open={previewOpen}
                onOpenChange={setPreviewOpen}
                dialogWidth="max-w-3xl"
                footer={shareActions}
            >
                <iframe
                    src={`${GUIDE_URL}#view=FitH`}
                    title={t('setupGuide.title')}
                    className="aspect-[210/297] w-full rounded-md border"
                />
            </MyDialog>
        </>
    );
}
