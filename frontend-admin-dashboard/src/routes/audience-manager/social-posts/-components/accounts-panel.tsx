/**
 * Left column: the institute's connected social profiles with their health, a menu to
 * disconnect, and muted rows for the networks that are not connected yet.
 */
import { useMemo, useState } from 'react';
import { useNavigate } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { DotsThreeVertical, Gear, LinkBreak } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { ErrorState } from '@/components/design-system/empty-state';
import { SectionCard } from '@/components/design-system/section-card';
import { Skeleton } from '@/components/ui/skeleton';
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
import {
    DropdownMenu,
    DropdownMenuContent,
    DropdownMenuItem,
    DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import { StatusPill } from '@/components/shared/crm-enhance/screen-header';
import { ConnectProviderMenu } from '../../-marketing/connect-buttons';
import { marketingErrorMessage } from '../../-marketing/marketing-api';
import {
    PlatformIcon,
    platformLabel,
    SOCIAL_PLATFORMS,
    socialProviderFor,
} from '../../-marketing/platform-meta';
import {
    useDisconnectSocialAccount,
    useSocialAccounts,
    useStartMarketingOAuth,
} from '../../-marketing/use-marketing';
import type { SocialAccount, SocialPlatform } from '../../-marketing/types';
import { isAccountUsable } from './social-utils';

export function AccountsPanel({ isAdmin }: { isAdmin: boolean }) {
    const { t, i18n } = useTranslation('marketingSocial');
    const accountsQuery = useSocialAccounts();
    const disconnect = useDisconnectSocialAccount();
    const startOAuth = useStartMarketingOAuth();
    const navigate = useNavigate();
    const [confirm, setConfirm] = useState<SocialAccount | null>(null);

    const accounts = useMemo(
        () => (accountsQuery.data ?? []).filter((a) => a.status !== 'DISCONNECTED'),
        [accountsQuery.data]
    );
    const usable = accounts.filter(isAccountUsable).length;
    const attention = accounts.length - usable;
    const missing = SOCIAL_PLATFORMS.filter((p) => !accounts.some((a) => a.platform === p));
    const numberFormat = useMemo(() => new Intl.NumberFormat(i18n.language), [i18n.language]);

    const connectPlatform = (platform: SocialPlatform) => {
        const provider = socialProviderFor(platform);
        if (provider) startOAuth.mutate(provider);
        else navigate({ to: '/settings', search: { selectedTab: 'youtube' } });
    };

    const subtitle = (account: SocialAccount): string => {
        const name = account.name ?? '';
        const followers =
            account.followers_count != null
                ? t('accounts.followers', {
                      count: account.followers_count,
                      formatted: numberFormat.format(account.followers_count),
                  })
                : null;
        switch (account.platform) {
            case 'FACEBOOK':
                return t('accounts.subtitle.facebook', { name });
            case 'INSTAGRAM': {
                const handle = account.handle
                    ? account.handle.startsWith('@')
                        ? account.handle
                        : `@${account.handle}`
                    : name;
                return followers ? `${handle} · ${followers}` : handle;
            }
            case 'GOOGLE_BUSINESS':
                return t('accounts.subtitle.googleBusiness', { name });
            case 'YOUTUBE':
                return t('accounts.subtitle.youtube', { name });
            default:
                return name;
        }
    };

    return (
        <SectionCard
            title={t('accounts.title')}
            description={
                !accountsQuery.isSuccess ? undefined : accounts.length === 0 ? (
                    t('accounts.emptyHint')
                ) : (
                    <>
                        {t('accounts.connectedCount', {
                            count: accounts.length,
                            connected: usable,
                            total: accounts.length,
                        })}
                        {attention > 0 && (
                            <>
                                {' · '}
                                <span className="text-warning-700">
                                    {t('accounts.needAttention', { count: attention })}
                                </span>
                            </>
                        )}
                    </>
                )
            }
            actions={
                isAdmin && accounts.length > 0 ? (
                    <ConnectProviderMenu
                        kind="social"
                        label={t('accounts.connectMore')}
                        scale="small"
                        align="end"
                    />
                ) : undefined
            }
            footer={isAdmin ? undefined : t('accounts.adminOnly')}
            flush
        >
            {accountsQuery.isLoading && (
                <div className="divide-y divide-neutral-100" aria-busy="true">
                    {[0, 1, 2].map((i) => (
                        <div key={i} className="flex items-center gap-3 px-4 py-3 md:px-5">
                            <Skeleton className="size-8 rounded-md" />
                            <div className="flex flex-1 flex-col gap-1.5">
                                <Skeleton className="h-4 w-28" />
                                <Skeleton className="h-3 w-40" />
                            </div>
                        </div>
                    ))}
                </div>
            )}

            {accountsQuery.isError && (
                <ErrorState
                    message={marketingErrorMessage(accountsQuery.error, t('accounts.loadFailed'))}
                    onRetry={() => accountsQuery.refetch()}
                    className="m-4 md:mx-5"
                />
            )}

            {accountsQuery.isSuccess && (
                <ul className="divide-y divide-neutral-100">
                    {accounts.map((account) => {
                        const ok = isAccountUsable(account);
                        const network = platformLabel(account.platform, t, 'social');
                        return (
                            <li
                                key={account.id}
                                className="flex flex-wrap items-center gap-3 px-4 py-3 md:px-5"
                            >
                                <PlatformIcon platform={account.platform} />
                                <div className="flex min-w-0 flex-1 flex-col">
                                    <span className="truncate text-body font-medium text-neutral-900">
                                        {network}
                                    </span>
                                    <span className="truncate text-caption text-neutral-600">
                                        {subtitle(account)}
                                    </span>
                                    {!ok && account.status_detail && (
                                        <span className="text-caption text-warning-700">
                                            {account.status_detail}
                                        </span>
                                    )}
                                </div>
                                {!ok &&
                                    (isAdmin ? (
                                        <MyButton
                                            type="button"
                                            buttonType="secondary"
                                            scale="small"
                                            onClick={() => connectPlatform(account.platform)}
                                            disable={startOAuth.isPending}
                                            aria-label={t('accounts.reconnectAria', {
                                                name: network,
                                            })}
                                        >
                                            {t('accounts.reconnect')}
                                        </MyButton>
                                    ) : (
                                        <StatusPill tone="warning">
                                            {t('accounts.reconnect')}
                                        </StatusPill>
                                    ))}
                                {isAdmin && (
                                    <DropdownMenu>
                                        <DropdownMenuTrigger asChild>
                                            <MyButton
                                                type="button"
                                                buttonType="text"
                                                scale="small"
                                                layoutVariant="icon"
                                                aria-label={t('accounts.menuAria', {
                                                    name: network,
                                                })}
                                            >
                                                <DotsThreeVertical size={18} />
                                            </MyButton>
                                        </DropdownMenuTrigger>
                                        <DropdownMenuContent align="end" className="w-56">
                                            {account.platform === 'YOUTUBE' ? (
                                                <DropdownMenuItem
                                                    className="cursor-pointer"
                                                    onSelect={() =>
                                                        navigate({
                                                            to: '/settings',
                                                            search: { selectedTab: 'youtube' },
                                                        })
                                                    }
                                                >
                                                    <Gear size={16} aria-hidden />
                                                    {t('accounts.manageYoutube')}
                                                </DropdownMenuItem>
                                            ) : (
                                                <DropdownMenuItem
                                                    className="cursor-pointer text-danger-600 focus:text-danger-700"
                                                    onSelect={() => setConfirm(account)}
                                                >
                                                    <LinkBreak size={16} aria-hidden />
                                                    {t('accounts.disconnect')}
                                                </DropdownMenuItem>
                                            )}
                                        </DropdownMenuContent>
                                    </DropdownMenu>
                                )}
                            </li>
                        );
                    })}

                    {missing.map((platform) => (
                        <li
                            key={`missing-${platform}`}
                            className="flex items-center gap-3 px-4 py-3 md:px-5"
                        >
                            <PlatformIcon platform={platform} className="opacity-60" />
                            <div className="flex min-w-0 flex-1 flex-col">
                                <span className="text-pretty text-body text-neutral-700">
                                    {platformLabel(platform, t, 'social')}
                                </span>
                                <span className="text-pretty text-caption text-neutral-600">
                                    {t(`accounts.notConnectedHint.${platform}`)}
                                </span>
                            </div>
                            {isAdmin && (
                                <MyButton
                                    type="button"
                                    buttonType="secondary"
                                    scale="small"
                                    onClick={() => connectPlatform(platform)}
                                    disable={startOAuth.isPending}
                                    aria-label={t('accounts.connectAria', {
                                        name: platformLabel(platform, t, 'social'),
                                    })}
                                >
                                    {t('accounts.connect')}
                                </MyButton>
                            )}
                        </li>
                    ))}
                </ul>
            )}

            <AlertDialog open={!!confirm} onOpenChange={(open) => !open && setConfirm(null)}>
                <AlertDialogContent>
                    <AlertDialogHeader>
                        <AlertDialogTitle>
                            {t('accounts.disconnectTitle', {
                                name:
                                    confirm?.name ??
                                    (confirm ? platformLabel(confirm.platform, t, 'social') : ''),
                            })}
                        </AlertDialogTitle>
                        <AlertDialogDescription>
                            {t('accounts.disconnectBody')}
                        </AlertDialogDescription>
                    </AlertDialogHeader>
                    <AlertDialogFooter>
                        <AlertDialogCancel>{t('actions.keep')}</AlertDialogCancel>
                        <AlertDialogAction
                            className="bg-danger-600 text-white hover:bg-danger-700"
                            onClick={() => {
                                if (confirm) disconnect.mutate(confirm.id);
                                setConfirm(null);
                            }}
                        >
                            {t('accounts.disconnect')}
                        </AlertDialogAction>
                    </AlertDialogFooter>
                </AlertDialogContent>
            </AlertDialog>
        </SectionCard>
    );
}
