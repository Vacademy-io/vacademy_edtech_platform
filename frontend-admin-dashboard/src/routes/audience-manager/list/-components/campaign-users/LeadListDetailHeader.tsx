import { useTranslation } from 'react-i18next';
import { useNavigate } from '@tanstack/react-router';
import { PencilSimple, UserPlus } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { PageHeader } from '@/components/design-system/page-header';
import { StatusPill, type StatusTone } from '@/components/design-system/status-chips';
import { useCanEditCampaigns } from '@/hooks/use-can-edit-campaigns';
import { ListIntakePill } from '@/components/shared/intakes/list-intake-pill';
import { codeToWords } from '@/lib/formatters';
import type { CampaignItem } from '../../-services/get-campaigns-list';
import { buildDefaultCampaignTypeOptions, campaignTypeLabel } from '../../-utils/campaign-types';
import { listDatesText } from '../audience-invite/LeadListCard';
import { AudienceCampaignCardMenuOptions } from '../audience-invite/audience-campaign-card-menu-options';

const STATUS_TONE: Record<string, StatusTone> = {
    ACTIVE: 'success',
    DRAFT: 'warning',
    INACTIVE: 'neutral',
};

interface LeadListDetailHeaderProps {
    campaign: CampaignItem | undefined;
    fallbackName: string;
    respondentsLabel: string;
    isOptOut: boolean;
    pool: { name: string; members?: unknown[] | null } | null | undefined;
    onAddResponse: () => void;
    onEdit: () => void;
}

/**
 * Lead list page heading: name, status, one line of facts (respondents, type, dates, the pool
 * it feeds) and the list's actions. "More" is the same menu the list card has on Lead Lists.
 */
export function LeadListDetailHeader({
    campaign,
    fallbackName,
    respondentsLabel,
    isOptOut,
    pool,
    onAddResponse,
    onEdit,
}: LeadListDetailHeaderProps) {
    const { t } = useTranslation('audienceManagerCampaignUsersTable');
    const { t: tType } = useTranslation('audienceManagerCampaignTypeDropdown');
    const navigate = useNavigate();
    const canEdit = useCanEditCampaigns();
    const status = (campaign?.status ?? '').toUpperCase();
    const memberCount = pool?.members?.length ?? 0;
    const facts = [
        respondentsLabel,
        campaignTypeLabel(campaign?.campaign_type, buildDefaultCampaignTypeOptions(tType)),
        campaign && listDatesText(campaign),
        pool &&
            (memberCount
                ? `${pool.name} (${t('detail.pool.members', { count: memberCount })})`
                : pool.name),
    ].filter(Boolean);

    return (
        <PageHeader
            title={campaign?.campaign_name || fallbackName}
            meta={
                <>
                    {status && (
                        <StatusPill tone={STATUS_TONE[status] ?? 'neutral'}>
                            {t(`detail.status.${status}`, { defaultValue: codeToWords(status) })}
                        </StatusPill>
                    )}
                    {campaign && !isOptOut && (
                        <ListIntakePill
                            audienceId={
                                campaign.campaign_id || campaign.id || campaign.audience_id || ''
                            }
                        />
                    )}
                </>
            }
            description={
                <span title={pool ? t('detail.pool.title', { name: pool.name }) : undefined}>
                    {facts.join(' · ')}
                </span>
            }
            actions={
                <>
                    {campaign && (
                        <AudienceCampaignCardMenuOptions
                            campaign={campaign}
                            onEdit={onEdit}
                            onDeleted={() => navigate({ to: '/audience-manager/list' })}
                        />
                    )}
                    {campaign && canEdit && (
                        <MyButton buttonType="secondary" scale="medium" onClick={onEdit}>
                            <PencilSimple size={16} />
                            {t('detail.editList')}
                        </MyButton>
                    )}
                    {!isOptOut && (
                        <MyButton buttonType="primary" scale="medium" onClick={onAddResponse}>
                            <UserPlus size={16} />
                            {t('heading.addResponse')}
                        </MyButton>
                    )}
                </>
            }
        />
    );
}
