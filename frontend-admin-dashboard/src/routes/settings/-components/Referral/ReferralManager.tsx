import { useState, type FC } from 'react';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { Copy, PencilSimple, Plus, Trash } from '@phosphor-icons/react';
import {
    AlertDialog,
    AlertDialogAction,
    AlertDialogCancel,
    AlertDialogContent,
    AlertDialogDescription,
    AlertDialogFooter,
    AlertDialogHeader,
    AlertDialogTitle,
} from '@/components/ui/alert-dialog';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { EmptyState } from '@/components/design-system/empty-state';
import { SectionCard } from '@/components/design-system/section-card';
import { StatusPill } from '@/components/design-system/status-chips';
import type {
    ReferrerTier,
    UnifiedReferralSettings as UnifiedReferralSettingsType,
} from './UnifiedReferralSettings';

/** Symbol written before a fixed reward amount. Rewards saved without a currency are rupees. */
const currencySymbol = (currency?: string) =>
    !currency || currency === 'INR' ? '₹' : currency === 'USD' ? '$' : `${currency} `;

type Reward = NonNullable<UnifiedReferralSettingsType['refereeReward']> & {
    pointsPerReferral?: number;
};

/** A reward in a few words: "10% off", "₹500 off", "7 free days". */
const rewardText = (reward: Reward, t: TFunction): string => {
    switch (reward.type) {
        case 'discount_percentage':
            return t('programCard.refereeBenefit.percentOff', { value: reward.value ?? 0 });
        case 'discount_fixed':
            return t('programCard.refereeBenefit.moneyOff', {
                amount: `${currencySymbol(reward.currency)}${reward.value ?? 0}`,
            });
        case 'free_days':
            return t('programCard.refereeBenefit.freeDays', { value: reward.value ?? 0 });
        case 'points_system':
            return t('programCard.refereeBenefit.points', {
                value: reward.pointsPerReferral ?? reward.value ?? 0,
            });
        case 'bonus_content':
            return (
                reward.content?.content?.title ||
                t('programCard.refereeBenefit.bonusContentFallback')
            );
        default:
            return reward.type;
    }
};

const byCount = (tiers: ReferrerTier[] | undefined) =>
    [...(tiers ?? [])].sort((a, b) => a.referralCount - b.referralCount);

/** One line of a programme: what it is about on the left, the answer on the right. */
const Line = ({ label, children }: { label: string; children: React.ReactNode }) => (
    <div className="grid gap-x-4 gap-y-0.5 py-2.5 sm:grid-cols-3">
        <dt className="text-body text-neutral-600">{label}</dt>
        <dd className="min-w-0 text-body text-neutral-900 sm:col-span-2">{children}</dd>
    </div>
);

interface ReferralManagerProps {
    programs: UnifiedReferralSettingsType[];
    onCreateProgram: () => void;
    onEditProgram: (program: UnifiedReferralSettingsType) => void;
    onDeleteProgram: (programId: string) => void;
    onDuplicateProgram: (program: UnifiedReferralSettingsType) => void;
}

export const ReferralManager: FC<ReferralManagerProps> = ({
    programs,
    onCreateProgram,
    onEditProgram,
    onDeleteProgram,
    onDuplicateProgram,
}) => {
    const { t } = useTranslation('settingsReferralManager');
    const [opened, setOpened] = useState<UnifiedReferralSettingsType | null>(null);
    const [deleting, setDeleting] = useState<UnifiedReferralSettingsType | null>(null);

    const createButton = (
        <MyButton type="button" buttonType="primary" onClick={onCreateProgram}>
            <Plus className="size-4" />
            {t('header.createNewProgram')}
        </MyButton>
    );

    return (
        <div className="flex flex-col gap-6">
            {programs.length === 0 ? (
                <SectionCard>
                    <EmptyState
                        title={t('emptyState.title')}
                        description={t('emptyState.description')}
                        action={createButton}
                    />
                </SectionCard>
            ) : (
                programs.map((program) => (
                    <SectionCard
                        key={program.id}
                        title={
                            <span className="flex flex-wrap items-center gap-2">
                                {program.label}
                                {program.isDefault && (
                                    <StatusPill tone="success">
                                        {t('programCard.defaultBadge')}
                                    </StatusPill>
                                )}
                            </span>
                        }
                        actions={
                            <>
                                <MyButton
                                    type="button"
                                    buttonType="text"
                                    scale="small"
                                    onClick={() => setOpened(program)}
                                >
                                    {t('programCard.actions.view')}
                                </MyButton>
                                <MyButton
                                    type="button"
                                    buttonType="secondary"
                                    scale="small"
                                    onClick={() => onEditProgram(program)}
                                >
                                    <PencilSimple className="size-4" />
                                    {t('programCard.actions.edit')}
                                </MyButton>
                                <MyButton
                                    type="button"
                                    buttonType="secondary"
                                    layoutVariant="icon"
                                    scale="small"
                                    aria-label={t('programCard.actions.duplicate')}
                                    title={t('programCard.actions.duplicate')}
                                    onClick={() => onDuplicateProgram(program)}
                                >
                                    <Copy className="size-4" />
                                </MyButton>
                                <MyButton
                                    type="button"
                                    buttonType="secondary"
                                    layoutVariant="icon"
                                    scale="small"
                                    aria-label={t('programCard.actions.delete')}
                                    title={t('programCard.actions.delete')}
                                    onClick={() => setDeleting(program)}
                                >
                                    <Trash className="size-4" />
                                </MyButton>
                            </>
                        }
                    >
                        <dl className="-my-2.5 divide-y divide-neutral-100">
                            <Line label={t('programCard.refereeBenefit.title')}>
                                {program.refereeReward ? (
                                    rewardText(program.refereeReward, t)
                                ) : (
                                    <span className="text-neutral-500">
                                        {t('programCard.refereeBenefit.empty')}
                                    </span>
                                )}
                            </Line>
                            <Line label={t('programCard.referrerTiers.title')}>
                                {program.referrerRewards?.length ? (
                                    <ul className="flex flex-col gap-0.5">
                                        {byCount(program.referrerRewards)
                                            .slice(0, 3)
                                            .map((tier) => (
                                                <li key={tier.id}>
                                                    {t('programCard.referrerTiers.referralCount', {
                                                        count: tier.referralCount,
                                                    })}
                                                    {': '}
                                                    <span className="font-medium">
                                                        {rewardText(tier.reward, t)}
                                                    </span>
                                                </li>
                                            ))}
                                        {program.referrerRewards.length > 3 && (
                                            <li className="text-neutral-500">
                                                {t('programCard.referrerTiers.moreTiers', {
                                                    count: program.referrerRewards.length - 3,
                                                })}
                                            </li>
                                        )}
                                    </ul>
                                ) : (
                                    <span className="text-neutral-500">
                                        {t('programCard.referrerTiers.empty')}
                                    </span>
                                )}
                            </Line>
                            <Line label={t('programCard.settings.vestingPeriod')}>
                                {t('programCard.settings.days', {
                                    count: program.payoutVestingDays,
                                })}
                            </Line>
                            <Line label={t('programCard.settings.combineOffers')}>
                                {program.allowCombineOffers === true
                                    ? t('programCard.settings.yes')
                                    : t('programCard.settings.no')}
                            </Line>
                        </dl>
                    </SectionCard>
                ))
            )}

            {opened && (
                <ProgramDetailsDialog
                    program={opened}
                    onClose={() => setOpened(null)}
                    onEdit={() => {
                        onEditProgram(opened);
                        setOpened(null);
                    }}
                />
            )}

            <AlertDialog
                open={deleting !== null}
                onOpenChange={(open) => {
                    if (!open) setDeleting(null);
                }}
            >
                <AlertDialogContent>
                    <AlertDialogHeader>
                        <AlertDialogTitle>
                            {t('deleteDialog.title', { name: deleting?.label })}
                        </AlertDialogTitle>
                        <AlertDialogDescription>
                            {t('deleteDialog.description')}
                        </AlertDialogDescription>
                    </AlertDialogHeader>
                    <AlertDialogFooter>
                        <AlertDialogCancel>{t('deleteDialog.cancel')}</AlertDialogCancel>
                        <AlertDialogAction
                            className="bg-danger-600 text-white hover:bg-danger-700"
                            onClick={() => {
                                if (deleting) onDeleteProgram(deleting.id);
                                setDeleting(null);
                            }}
                        >
                            {t('deleteDialog.confirm')}
                        </AlertDialogAction>
                    </AlertDialogFooter>
                </AlertDialogContent>
            </AlertDialog>
        </div>
    );
};

const Heading = ({ children }: { children: React.ReactNode }) => (
    <h3 className="text-subtitle font-semibold text-neutral-900">{children}</h3>
);

/** Everything saved about one reward: what it is, how it is sent, the file or points behind it. */
const RewardLines = ({ reward }: { reward: ReferrerTier['reward'] }) => {
    const { t } = useTranslation('settingsReferralManager');
    const content = reward.content;
    const sentBy = [
        reward.delivery?.email && t('modal.channels.email'),
        reward.delivery?.whatsapp && t('modal.channels.whatsapp'),
    ].filter(Boolean);
    const isPoints = reward.type === 'points_system' && reward.pointsPerReferral !== undefined;
    return (
        <dl className="divide-y divide-neutral-100">
            <Line label={t('modal.reward')}>
                <span className="font-medium">{rewardText(reward, t)}</span>
                {reward.description && (
                    <span className="block text-neutral-600">{reward.description}</span>
                )}
            </Line>
            {sentBy.length > 0 && (
                <Line label={t('modal.refereeBenefits.deliveryLabel')}>{sentBy.join(', ')}</Line>
            )}
            {isPoints && (
                <>
                    <Line label={t('modal.referrerRewards.pointsSystemDetails.rewardAt')}>
                        {t('modal.referrerRewards.pointsSystemDetails.pointsValue', {
                            value: reward.pointsToReward || 0,
                        })}
                    </Line>
                    <Line label={t('modal.referrerRewards.pointsSystemDetails.referralsNeeded')}>
                        {Math.ceil((reward.pointsToReward || 0) / (reward.pointsPerReferral || 1))}
                    </Line>
                    <Line label={t('modal.referrerRewards.pointsSystemDetails.reward')}>
                        {reward.pointsRewardType === 'discount_percentage'
                            ? t('modal.referrerRewards.pointsSystemDetails.percentOff', {
                                  value: reward.pointsRewardValue || 0,
                              })
                            : reward.pointsRewardType === 'membership_days'
                              ? t('modal.referrerRewards.pointsSystemDetails.daysOff', {
                                    value: reward.pointsRewardValue || 0,
                                })
                              : t('programCard.refereeBenefit.moneyOff', {
                                    amount: `₹${reward.pointsRewardValue || 0}`,
                                })}
                    </Line>
                </>
            )}
            {reward.type === 'bonus_content' && content && (
                <>
                    <Line label={t('modal.refereeBenefits.contentDetails.contentType')}>
                        <span className="capitalize">{content.contentType}</span>
                    </Line>
                    {content.content?.template && (
                        <Line label={t('modal.refereeBenefits.contentDetails.template')}>
                            {t('modal.refereeBenefits.contentDetails.templateValue', {
                                number: content.content.template.replace('template_', ''),
                            })}
                        </Line>
                    )}
                    {content.content?.fileId && (
                        <Line label={t('modal.refereeBenefits.contentDetails.file')}>
                            {t('modal.refereeBenefits.contentDetails.uploadedBadge')}
                        </Line>
                    )}
                </>
            )}
        </dl>
    );
};

const ProgramDetailsDialog = ({
    program,
    onClose,
    onEdit,
}: {
    program: UnifiedReferralSettingsType;
    onClose: () => void;
    onEdit: () => void;
}) => {
    const { t } = useTranslation('settingsReferralManager');
    return (
        <MyDialog
            open
            onOpenChange={(open) => {
                if (!open) onClose();
            }}
            heading={program.label}
            dialogWidth="max-w-2xl"
            footer={
                <>
                    <MyButton type="button" buttonType="secondary" onClick={onClose}>
                        {t('modal.close')}
                    </MyButton>
                    <MyButton type="button" buttonType="primary" onClick={onEdit}>
                        {t('modal.editProgram')}
                    </MyButton>
                </>
            }
        >
            <div className="flex flex-col gap-6">
                <section>
                    <Heading>{t('modal.refereeBenefits.title')}</Heading>
                    {program.refereeReward ? (
                        <RewardLines reward={program.refereeReward} />
                    ) : (
                        <p className="py-2 text-body text-neutral-500">
                            {t('modal.refereeBenefits.empty')}
                        </p>
                    )}
                </section>
                {byCount(program.referrerRewards).map((tier) => (
                    <section key={tier.id}>
                        <Heading>
                            {t('modal.referrerRewards.referralCount', {
                                count: tier.referralCount,
                            })}
                            {tier.tierName && (
                                <span className="ms-2 font-normal text-neutral-500">
                                    {tier.tierName}
                                </span>
                            )}
                        </Heading>
                        <RewardLines reward={tier.reward} />
                    </section>
                ))}
                <section>
                    <Heading>{t('modal.settings.title')}</Heading>
                    <dl className="divide-y divide-neutral-100">
                        <Line label={t('modal.settings.vestingPeriod')}>
                            {t('modal.settings.days', { count: program.payoutVestingDays })}
                        </Line>
                        <Line label={t('modal.settings.combineWithOtherOffers')}>
                            {program.allowCombineOffers === true
                                ? t('modal.settings.yes')
                                : t('modal.settings.no')}
                        </Line>
                        <Line label={t('modal.settings.programStatus')}>
                            {program.isDefault
                                ? t('modal.settings.default')
                                : t('modal.settings.available')}
                        </Line>
                    </dl>
                </section>
            </div>
        </MyDialog>
    );
};
