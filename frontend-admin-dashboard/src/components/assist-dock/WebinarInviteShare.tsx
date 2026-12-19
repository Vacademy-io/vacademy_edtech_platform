import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useQueryClient } from '@tanstack/react-query';
import { Copy, UsersThree, WhatsappLogo } from '@phosphor-icons/react';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { copyTextToClipboard } from '@/lib/clipboard';
import { isNative } from '@/native/platform';
import { SHORT_LINK_SOURCE, getOrCreateShortLink, toShortCodeHint } from '@/services/short-link';

const stripScheme = (url: string) => url.replace(/^https?:\/\//, '');

/**
 * "Invite your team" in the webinar dialog: hands an admin the webinar's public registration
 * link to pass on to their own staff, who then register and join with their own names.
 *
 * Like the Training share button, the link is shortened on click (get-or-create inserts a
 * `short_links` row) and falls back to the full link if the shortener is down. The short code is
 * keyed on the live class's schedule id, not the webinar: get-or-create never re-points an
 * existing code, so a webinar moved to another class must get a new one. A plain join link with
 * no class behind it (`shortenKey` null) is shared as it is.
 */
export function WebinarInviteShare({
    link,
    shortenKey,
    title,
    when,
}: {
    link: string;
    shortenKey: string | null;
    title: string;
    when: string;
}) {
    const { t } = useTranslation('webinarsPanel');
    const queryClient = useQueryClient();
    const [busy, setBusy] = useState(false);

    const resolveLink = async (): Promise<{ url: string; shortened: boolean }> => {
        if (!shortenKey) return { url: link, shortened: false };
        try {
            const short = await queryClient.fetchQuery({
                queryKey: ['short-link', SHORT_LINK_SOURCE.WEBINAR_INVITE, shortenKey],
                queryFn: () =>
                    getOrCreateShortLink({
                        source: SHORT_LINK_SOURCE.WEBINAR_INVITE,
                        sourceId: shortenKey,
                        destinationUrl: link,
                        shortCode: toShortCodeHint(shortenKey),
                    }),
                staleTime: Infinity,
            });
            return { url: short.absoluteUrl, shortened: true };
        } catch {
            return { url: link, shortened: false };
        }
    };

    const copy = async () => {
        setBusy(true);
        const { url, shortened } = await resolveLink();
        const copied = await copyTextToClipboard(url);
        setBusy(false);
        if (!copied) toast.error(t('inviteCopyFailed'));
        else if (shortened) toast.success(t('inviteCopied', { url: stripScheme(url) }));
        else toast.success(t('inviteFallbackCopied'));
    };

    const shareOnWhatsApp = async () => {
        // Opened inside the click, before the short-link request: a window.open after an await
        // is popup-blocked in Safari (joinLiveClass does the same). The native app has no
        // popup blocker, and a blank tab there could replace the app screen.
        const tab = isNative() ? null : window.open('', '_blank');
        setBusy(true);
        const { url } = await resolveLink();
        setBusy(false);
        const href = `https://wa.me/?text=${encodeURIComponent(
            t('inviteMessage', { title, when, link: url })
        )}`;
        if (tab) {
            tab.opener = null;
            tab.location.href = href;
        } else {
            window.open(href, '_blank', 'noopener,noreferrer');
        }
    };

    return (
        <div className="flex w-full flex-col gap-3 rounded-lg border border-primary-100 bg-primary-50 p-4">
            <div className="flex items-start gap-2">
                <UsersThree
                    size={20}
                    weight="duotone"
                    className="mt-0.5 shrink-0 text-primary-500"
                />
                <div className="min-w-0">
                    <p className="text-body font-semibold text-neutral-800">{t('inviteTitle')}</p>
                    <p className="text-caption text-neutral-600">{t('inviteHint')}</p>
                </div>
            </div>
            <div className="flex flex-col gap-2 sm:flex-row">
                <MyButton buttonType="secondary" scale="medium" onClick={copy} disable={busy}>
                    <span className="flex items-center gap-2">
                        <Copy size={14} />
                        {t('copyInvite')}
                    </span>
                </MyButton>
                <MyButton
                    buttonType="secondary"
                    scale="medium"
                    onClick={shareOnWhatsApp}
                    disable={busy}
                >
                    <span className="flex items-center gap-2">
                        <WhatsappLogo size={14} />
                        {t('shareWhatsApp')}
                    </span>
                </MyButton>
            </div>
        </div>
    );
}
