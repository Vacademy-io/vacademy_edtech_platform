import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { SectionCard } from '@/components/design-system/section-card';
import { codeToWords } from '@/lib/formatters';
import type { CampaignItem } from '../../-services/get-campaigns-list';
import type { CustomFieldConfig } from '../../-utils/lead-bulk-import-utils';
import CampaignLink from '../create-campaign-dialog/CampaignLink';
import { ShareQrDialog } from '../share-qr-dialog/ShareQrDialog';
import { EmbedCodeDialog } from '../embed-code-dialog/EmbedCodeDialog';
import { ApiIntegrationDialog } from '../api-integration-dialog/ApiIntegrationDialog';

/** Form sections the edit buttons here scroll to (see CreateCampaignForm). */
const STEP_FIELDS = 1;
const STEP_AFTER_SUBMIT = 2;

/**
 * "Share & form" tab of one lead list: the form link, QR / embed / API (the same
 * dialogs as the card menu), and what the form asks. Nothing here is fetched —
 * the list record and its fields are already on the page.
 */
export function ListShareTab({
    campaignId,
    campaign,
    formFields,
    onEdit,
}: {
    campaignId: string;
    campaign: CampaignItem | undefined;
    formFields: CustomFieldConfig[];
    onEdit: (step: number) => void;
}) {
    const { t } = useTranslation('audienceManagerCampaignUsersTable');
    const [dialog, setDialog] = useState<'qr' | 'embed' | 'api' | null>(null);

    if (!campaign) {
        return <p className="py-10 text-body text-neutral-600">{t('detail.loadingList')}</p>;
    }

    const active = (campaign.status || '').toUpperCase() === 'ACTIVE';

    const ways = [
        {
            key: 'qr' as const,
            title: t('detail.share.qrTitle'),
            text: t('detail.share.qrText'),
            action: t('detail.share.qrOpen'),
        },
        {
            key: 'embed' as const,
            title: t('detail.share.embedTitle'),
            text: t('detail.share.embedText'),
            action: t('detail.share.embedOpen'),
        },
        {
            key: 'api' as const,
            title: t('detail.share.apiTitle'),
            text: t('detail.share.apiText'),
            action: t('detail.share.apiOpen'),
        },
    ];

    return (
        <div className="flex flex-col gap-4">
            <SectionCard
                title={t('detail.share.linkTitle')}
                description={t('detail.share.linkSub')}
            >
                {active ? (
                    <CampaignLink campaignId={campaignId} enableShortLink className="max-w-3xl" />
                ) : (
                    <div className="flex flex-wrap items-center gap-3">
                        <p className="flex-1 text-body text-neutral-700">
                            {t('detail.share.inactive')}
                        </p>
                        <MyButton buttonType="secondary" scale="small" onClick={() => onEdit(0)}>
                            {t('detail.share.changeStatus')}
                        </MyButton>
                    </div>
                )}
                <ul className="mt-4 divide-y divide-neutral-100 border-t border-neutral-100">
                    {ways.map((way) => (
                        <li
                            key={way.key}
                            className="flex flex-wrap items-center justify-between gap-x-6 gap-y-2 py-3 last:pb-0"
                        >
                            <div className="min-w-0">
                                <h3 className="text-body font-medium text-neutral-900">
                                    {way.title}
                                </h3>
                                <p className="text-body text-neutral-600">{way.text}</p>
                            </div>
                            <MyButton
                                buttonType="secondary"
                                scale="small"
                                onClick={() => setDialog(way.key)}
                            >
                                {way.action}
                            </MyButton>
                        </li>
                    ))}
                </ul>
            </SectionCard>

            <div className="grid grid-cols-1 items-start gap-4 lg:grid-cols-2">
                <SectionCard
                    title={t('detail.share.fieldsTitle')}
                    description={t('detail.share.fieldsSub', { count: formFields.length })}
                    actions={
                        <MyButton
                            buttonType="secondary"
                            scale="small"
                            onClick={() => onEdit(STEP_FIELDS)}
                        >
                            {t('detail.share.editForm')}
                        </MyButton>
                    }
                >
                    {formFields.length === 0 ? (
                        <p className="text-body text-neutral-600">
                            {t('detail.share.fieldsEmpty')}
                        </p>
                    ) : (
                        <ol className="divide-y divide-neutral-100">
                            {formFields.map((f, i) => (
                                <li
                                    key={f.id}
                                    className="flex items-baseline gap-3 py-2.5 text-body first:pt-0 last:pb-0"
                                >
                                    <span className="w-5 shrink-0 tabular-nums text-neutral-500">
                                        {i + 1}
                                    </span>
                                    <span
                                        className="min-w-0 flex-1 truncate font-medium text-neutral-900"
                                        title={f.fieldName}
                                    >
                                        {f.fieldName}
                                    </span>
                                    <span className="text-neutral-600">
                                        {codeToWords(f.fieldType)}
                                    </span>
                                    <span className="w-20 shrink-0 text-end text-neutral-600">
                                        {f.isMandatory
                                            ? t('detail.share.required')
                                            : t('detail.share.optional')}
                                    </span>
                                </li>
                            ))}
                        </ol>
                    )}
                </SectionCard>

                <SectionCard
                    title={t('detail.share.afterTitle')}
                    description={t('detail.share.afterText')}
                    actions={
                        <MyButton
                            buttonType="secondary"
                            scale="small"
                            onClick={() => onEdit(STEP_AFTER_SUBMIT)}
                        >
                            {t('detail.share.afterEdit')}
                        </MyButton>
                    }
                >
                    <dl className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                        {[
                            {
                                k: 'objective',
                                label: t('detail.share.objective'),
                                v: campaign.campaign_objective,
                            },
                            {
                                k: 'description',
                                label: t('detail.share.description'),
                                v: campaign.description,
                            },
                        ].map((row) => (
                            <div key={row.k} className="min-w-0">
                                <dt className="text-caption text-neutral-600">{row.label}</dt>
                                <dd className="line-clamp-3 text-body text-neutral-900">
                                    {row.v || t('detail.none')}
                                </dd>
                            </div>
                        ))}
                    </dl>
                </SectionCard>
            </div>

            <ShareQrDialog
                isOpen={dialog === 'qr'}
                onClose={() => setDialog(null)}
                campaign={campaign}
            />
            <EmbedCodeDialog
                isOpen={dialog === 'embed'}
                onClose={() => setDialog(null)}
                campaign={campaign}
            />
            <ApiIntegrationDialog
                isOpen={dialog === 'api'}
                onClose={() => setDialog(null)}
                campaign={campaign}
            />
        </div>
    );
}
