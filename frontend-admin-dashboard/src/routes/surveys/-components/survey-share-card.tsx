import { useTranslation } from 'react-i18next';
import QRCode from 'react-qr-code';
import { toast } from 'sonner';
import { Copy, DownloadSimple } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { downloadQr } from '@/components/common/utm/utm-builder-dialog';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { publicSurveyUrl } from '../-utils/survey-link';
import { SettingsCard, SurveyInput } from './survey-bits';

const QR_ID = 'survey-public-link-qr';

interface ShareProps {
    slug: string | null | undefined;
    published: boolean;
}

/**
 * The public link and its QR: Vacademy's own generator (react-qr-code, the full
 * link encoded, nothing to expire), the same one the UTM builder uses.
 */
export function SurveyShareCard({ slug, published }: ShareProps) {
    const { t } = useTranslation('survey');

    if (!slug) return null;

    return (
        <SettingsCard title={t('share.title')} description={t('share.description')}>
            <SurveyShareLink slug={slug} published={published} />
        </SettingsCard>
    );
}

/** Link, copy, QR and QR download, without a surrounding card. */
export function SurveyShareLink({ slug, published }: ShareProps) {
    const { t } = useTranslation('survey');
    const { instituteDetails } = useInstituteDetailsStore();
    const url = publicSurveyUrl(slug, instituteDetails?.learner_portal_base_url);

    if (!url) return null;

    const copy = async () => {
        try {
            await navigator.clipboard.writeText(url);
            toast.success(t('list.linkCopied'));
        } catch {
            toast.error(t('list.linkCopyFailed'));
        }
    };

    return (
        <div className="flex flex-col gap-3">
            {!published ? (
                <p className="rounded-md bg-warning-50 px-3 py-2 text-caption text-warning-600">
                    {t('share.notPublished')}
                </p>
            ) : null}
            <div className="flex flex-col gap-4 md:flex-row md:items-start">
                <div className="flex min-w-0 flex-1 flex-col gap-2">
                    <SurveyInput
                        label={t('share.link')}
                        input={url}
                        onChangeFunction={() => undefined}
                        readOnly
                        className="sm:w-full"
                    />
                    <div>
                        <MyButton buttonType="secondary" scale="medium" onClick={() => void copy()}>
                            <Copy className="me-1 size-4" />
                            {t('share.copy')}
                        </MyButton>
                    </div>
                </div>
                <div className="flex flex-col items-center gap-2 rounded-md border border-neutral-200 bg-white p-3">
                    <QRCode id={QR_ID} value={url} size={128} className="size-32" />
                    <MyButton
                        buttonType="secondary"
                        scale="small"
                        onClick={() =>
                            downloadQr('survey-qr', () => toast.error(t('share.qrFailed')), QR_ID)
                        }
                    >
                        <DownloadSimple className="me-1 size-3" />
                        {t('share.downloadQr')}
                    </MyButton>
                </div>
            </div>
        </div>
    );
}
