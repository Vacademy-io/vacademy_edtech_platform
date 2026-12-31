import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { useListCampaign } from '../../-hooks/useListCampaign';
import CampaignLink from '../create-campaign-dialog/CampaignLink';
import { ShareQrDialog } from '../share-qr-dialog/ShareQrDialog';

/**
 * Lead list page: the public form link, so sharing does not mean going back to the Lead Lists
 * page. Embed code and API are in the "Share & form" tab and in the list's menu. The list comes
 * from the Lead Lists cache when the page was opened from there; otherwise it is fetched once.
 */
export function ListShareBar({ campaignId }: { campaignId: string }) {
    const { t } = useTranslation('crmPages');
    const [showQr, setShowQr] = useState(false);
    const { data: campaign } = useListCampaign(campaignId);
    if (!campaign) return null;

    if ((campaign.status || '').toUpperCase() !== 'ACTIVE') {
        return <p className="text-body text-neutral-600">{t('listShare.inactive')}</p>;
    }
    return (
        <div className="flex max-w-3xl items-center gap-1">
            <CampaignLink campaignId={campaignId} enableShortLink className="flex-1" />
            <MyButton buttonType="text" scale="small" onClick={() => setShowQr(true)}>
                {t('listShare.qr')}
            </MyButton>
            <ShareQrDialog isOpen={showQr} onClose={() => setShowQr(false)} campaign={campaign} />
        </div>
    );
}
