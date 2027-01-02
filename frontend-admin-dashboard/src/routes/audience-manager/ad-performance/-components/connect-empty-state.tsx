/**
 * First-run state (no ad accounts yet) and the inline "needs reconnecting" alert.
 */
import { useTranslation } from 'react-i18next';
import { WarningCircle } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { EmptyState } from '@/components/design-system/empty-state';
import { PlatformIcon, adProviderFor, platformLabel } from '../../-marketing/platform-meta';
import { useStartMarketingOAuth } from '../../-marketing/use-marketing';
import type { AdAccount, AdAccountPlatform } from '../../-marketing/types';
import { accountExternalLabel } from './account-chips';

const CONNECT_CARDS: { platform: AdAccountPlatform; points: string[] }[] = [
    { platform: 'META', points: ['ads.empty.meta.point1', 'ads.empty.meta.point2'] },
    { platform: 'GOOGLE', points: ['ads.empty.google.point1', 'ads.empty.google.point2'] },
];

export function ConnectEmptyState() {
    const { t } = useTranslation('marketingAds');
    const start = useStartMarketingOAuth();
    // After a successful initiate the tab is leaving for the provider; keep buttons busy.
    const leaving = start.isPending || (start.isSuccess && !!start.data?.oauth_url);

    return (
        <EmptyState
            title={t('ads.empty.title')}
            description={t('ads.empty.body')}
            className="py-10"
        >
            <ul className="mt-2 grid w-full max-w-3xl grid-cols-1 gap-4 text-start md:grid-cols-2">
                {CONNECT_CARDS.map(({ platform, points }) => {
                    const provider = adProviderFor(platform);
                    const pending = start.isPending && start.variables === provider;
                    return (
                        <li
                            key={platform}
                            className="flex flex-col gap-4 rounded-xl border border-neutral-200 bg-card p-5"
                        >
                            <div className="flex items-center gap-3">
                                <PlatformIcon platform={platform} size="lg" />
                                <div className="flex min-w-0 flex-col">
                                    <span className="text-title text-neutral-900">
                                        {platformLabel(platform, t, 'ads')}
                                    </span>
                                    <span className="text-caption text-neutral-600">
                                        {t(
                                            `ads.empty.${platform === 'META' ? 'meta' : 'google'}.hint`
                                        )}
                                    </span>
                                </div>
                            </div>
                            <ul className="flex list-disc flex-col gap-1 ps-4 text-body text-neutral-700 marker:text-neutral-400">
                                {points.map((key) => (
                                    <li key={key}>{t(key)}</li>
                                ))}
                            </ul>
                            <MyButton
                                type="button"
                                buttonType="secondary"
                                scale="medium"
                                className="mt-auto w-full"
                                disable={leaving}
                                onClick={() => start.mutate(provider)}
                            >
                                {pending
                                    ? t('ads.empty.opening')
                                    : t('ads.empty.connect', {
                                          platform: platformLabel(platform, t, 'ads'),
                                      })}
                            </MyButton>
                        </li>
                    );
                })}
            </ul>
            <p className="text-caption text-neutral-600">{t('ads.empty.youtubeNote')}</p>
        </EmptyState>
    );
}

/** Accounts that need a fresh sign-in, grouped by provider with one Reconnect each. */
export function ReconnectAlert({ accounts }: { accounts: AdAccount[] }) {
    const { t } = useTranslation('marketingAds');
    const start = useStartMarketingOAuth();
    const leaving = start.isPending || (start.isSuccess && !!start.data?.oauth_url);
    const platforms = (['META', 'GOOGLE'] as const).filter((p) =>
        accounts.some((a) => a.platform === p)
    );
    if (platforms.length === 0) return null;

    return (
        <div
            role="alert"
            className="flex flex-col gap-3 rounded-xl border border-warning-200 bg-warning-50 px-4 py-3"
        >
            {platforms.map((platform) => {
                const list = accounts.filter((a) => a.platform === platform);
                const detail = list.find((a) => a.status_detail)?.status_detail;
                return (
                    <div
                        key={platform}
                        className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between"
                    >
                        <div className="flex min-w-0 items-start gap-3">
                            <WarningCircle
                                size={20}
                                className="mt-px shrink-0 text-warning-700"
                                aria-hidden
                            />
                            <div className="flex min-w-0 flex-col gap-0.5">
                                <p className="text-body font-semibold text-neutral-900">
                                    {t('ads.reconnect.title', {
                                        count: list.length,
                                        platform: platformLabel(platform, t, 'ads'),
                                    })}
                                </p>
                                <p className="text-body text-neutral-700">
                                    {list.map((a) => a.name || accountExternalLabel(a)).join(', ')}
                                    {detail ? ` — ${detail}` : ''}
                                </p>
                                <p className="text-caption text-neutral-600">
                                    {t('ads.reconnect.hint')}
                                </p>
                            </div>
                        </div>
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="small"
                            className="shrink-0"
                            disable={leaving}
                            onClick={() => start.mutate(adProviderFor(platform))}
                        >
                            {t('ads.reconnect.button')}
                        </MyButton>
                    </div>
                );
            })}
        </div>
    );
}
