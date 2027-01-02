import { useTranslation } from 'react-i18next';
import { useNavigate } from '@tanstack/react-router';
import { MyButton } from '@/components/design-system/button';
import { StatusPill, type StatusTone } from '@/components/design-system/status-chips';
import type { ListScope } from '@/components/shared/intakes/list-scope';
import { codeToWords, formatDate } from '@/lib/formatters';
import type { CampaignItem } from '../../-services/get-campaigns-list';
import { orderedTagEntries } from '../../-utils/campaign-tags';
import CampaignLink from '../create-campaign-dialog/CampaignLink';
import { AudienceCampaignCardMenuOptions } from './audience-campaign-card-menu-options';
import { idOf } from './LeadListsTable';
import { ListCardStats } from './ListCardStats';
import { ListCourses, sessionText } from './ListScope';

/** "15 Oct 2026 – 1 Aug 2027", or the one day that is set. */
export const listDatesText = (list: CampaignItem): string =>
    [list.start_date_local, list.end_date_local]
        .map((day) => (day ? formatDate(day) || day : ''))
        .filter(Boolean)
        .join(' – ');

interface Props {
    list: CampaignItem;
    status: { text: string; tone: StatusTone };
    scope: ListScope | undefined;
    pickedCourses: string[];
    /** Where its leads come from, in words. */
    typeLabel: string;
    subOrgName?: string;
    /** What the institute calls one lead list, for the hint on a list that is not active. */
    term: string;
    onOpen: (list: CampaignItem) => void;
    onEdit: (list: CampaignItem) => void;
    onShowQr: (list: CampaignItem) => void;
}

/**
 * One lead list: its name, where its leads come from, the numbers a counsellor acts on, and the
 * link to share. The name is the button and it covers the card, so a click anywhere opens it.
 */
export function LeadListCard({
    list,
    status,
    scope,
    pickedCourses,
    typeLabel,
    subOrgName,
    term,
    onOpen,
    onEdit,
    onShowQr,
}: Props) {
    const { t } = useTranslation('audienceManagerAudienceInvite');
    const navigate = useNavigate();
    const id = idOf(list);
    const active = list.status?.trim().toUpperCase() === 'ACTIVE';
    const facts = [typeLabel, listDatesText(list), subOrgName].filter(Boolean);
    const tags = orderedTagEntries(list.tags);
    const session = sessionText(scope);
    const hasCourses = !!scope && (scope.courses.length > 0 || scope.asks);

    return (
        <article className="group relative flex min-w-0 flex-col rounded-xl border border-neutral-200 bg-card transition-colors hover:border-neutral-300">
            <div className="flex flex-1 flex-col gap-4 p-5">
                <header className="flex items-start justify-between gap-3">
                    <div className="min-w-0">
                        <h2 className="min-w-0">
                            <button
                                type="button"
                                onClick={() => onOpen(list)}
                                aria-label={t('card.openAriaLabel', {
                                    campaignName: list.campaign_name,
                                })}
                                title={list.campaign_name}
                                className="line-clamp-2 text-start text-title text-neutral-900 outline-none after:absolute after:inset-0 after:rounded-xl focus-visible:after:ring-2 focus-visible:after:ring-ring"
                            >
                                {list.campaign_name}
                            </button>
                        </h2>
                        <div className="mt-1.5 flex flex-wrap items-center gap-x-2 gap-y-1 text-body text-neutral-600">
                            <StatusPill tone={status.tone}>{status.text}</StatusPill>
                            {facts.join(' · ')}
                        </div>
                    </div>
                    <div className="relative -me-2 -mt-1 shrink-0">
                        <AudienceCampaignCardMenuOptions campaign={list} onEdit={onEdit} />
                    </div>
                </header>

                {list.description && (
                    <p className="line-clamp-2 break-words text-body text-neutral-600">
                        {list.description}
                    </p>
                )}

                <ListCardStats audienceId={id} />

                {(session || hasCourses) && (
                    <p className="line-clamp-2 text-body text-neutral-600">
                        {session && <span className="font-medium text-neutral-900">{session}</span>}
                        {session && hasCourses && ' · '}
                        <ListCourses scope={scope} max={3} picked={pickedCourses} />
                    </p>
                )}
                {tags.length > 0 && (
                    <ul
                        className="flex flex-wrap gap-x-4 gap-y-1 text-body text-neutral-600"
                        aria-label={t('card.tagsAriaLabel')}
                    >
                        {tags.map(([key, value]) => (
                            <li key={key} className="max-w-full break-words">
                                {codeToWords(key)}:{' '}
                                <span className="font-medium text-neutral-900">{value}</span>
                            </li>
                        ))}
                    </ul>
                )}
            </div>

            <footer className="relative flex flex-wrap items-center gap-x-3 gap-y-2 border-t border-neutral-100 px-5 py-3">
                <div className="min-w-40 flex-1">
                    {active ? (
                        <CampaignLink campaignId={id} enableShortLink />
                    ) : (
                        <p className="text-caption text-neutral-600">
                            {t('card.activateHint', { term })}
                        </p>
                    )}
                </div>
                <div className="flex shrink-0 items-center gap-1.5">
                    <MyButton
                        buttonType="secondary"
                        scale="small"
                        title={t('actions.qrTooltip')}
                        onClick={() => onShowQr(list)}
                    >
                        {t('actions.qr')}
                    </MyButton>
                    <MyButton
                        buttonType="secondary"
                        scale="small"
                        title={t('actions.addResponseTooltip')}
                        onClick={() =>
                            navigate({
                                to: '/audience-manager/list/campaign-users/add',
                                search: {
                                    campaignId: id,
                                    campaignName: list.campaign_name,
                                    customFields: list.institute_custom_fields
                                        ? JSON.stringify(list.institute_custom_fields)
                                        : undefined,
                                },
                                // Router's typed search doesn't model these dynamic params.
                                // eslint-disable-next-line @typescript-eslint/no-explicit-any
                            } as any)
                        }
                    >
                        {t('actions.addResponse')}
                    </MyButton>
                </div>
            </footer>
        </article>
    );
}
