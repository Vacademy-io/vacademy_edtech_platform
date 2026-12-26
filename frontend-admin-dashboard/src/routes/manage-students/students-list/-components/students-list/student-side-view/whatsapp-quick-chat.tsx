import { useCallback, useEffect, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { ArrowSquareOut, CircleNotch, WhatsappLogo } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { Popover, PopoverAnchor, PopoverContent } from '@/components/ui/popover';
import { getInstituteId } from '@/constants/helper';
import { isMaskedContact, reshapePhone } from '@/lib/privacy/data-privacy';
import { ChatPanel } from '@/routes/communication/inbox/-components/chat-panel';
import { getMessages } from '@/routes/communication/inbox/-services/inbox-api';
import { useInboxStore } from '@/routes/communication/inbox/-stores/inbox-store';
import { describeApiError } from '@/routes/communication/inbox/-utils/whatsapp-errors';
import { getWhatsAppProviderStatus } from '@/services/whatsapp-provider-service';
import { normalizePhoneForInput } from '@/utils/form-validation';

const STATUS_STALE_MS = 5 * 60 * 1000;
const PAGE_SIZE = 50;

/** The inbox conversation with one number, shown in a dialog. */
function ChatDialog({
    phone,
    heading,
    onClose,
}: {
    phone: string;
    heading: string;
    onClose: () => void;
}) {
    const { t } = useTranslation('manageStudentsProfileUi');
    const instituteId = getInstituteId() || '';
    const selectedPhone = useInboxStore((s) => s.selectedPhone);
    const [opened, setOpened] = useState(false);

    const load = useCallback(
        async (cursor?: string) => {
            const store = useInboxStore.getState();
            store.setIsLoadingMessages(true);
            try {
                const data = await getMessages(phone, instituteId, cursor);
                if (useInboxStore.getState().selectedPhone !== phone) return;
                // Newest first from the server, oldest first on screen.
                if (cursor) store.prependMessages(data.reverse());
                else store.setMessages(data.reverse());
                store.setHasMoreMessages(data.length >= PAGE_SIZE);
                store.setMessagesError(null);
            } catch (error) {
                store.setMessagesError(describeApiError(error, t('whatsappChat.loadFailed')));
            } finally {
                store.setIsLoadingMessages(false);
            }
        },
        [phone, instituteId, t]
    );

    useEffect(() => {
        // Usually nothing, so the inbox page does not open on this chat by itself. When the profile
        // was opened from the inbox, the chat that was open there comes back.
        const before = useInboxStore.getState().selectedPhone;
        useInboxStore.getState().selectPhone(phone);
        setOpened(true);
        void load();
        return () => useInboxStore.getState().selectPhone(before);
    }, [phone, load]);

    // The chat's own "back" button clears the selection: here that means close.
    useEffect(() => {
        if (opened && selectedPhone === null) onClose();
    }, [opened, selectedPhone, onClose]);

    return (
        <MyDialog
            open
            onOpenChange={(open) => !open && onClose()}
            heading={heading}
            // `!`: the dialog's own w-full otherwise wins and stretches the chat edge to edge.
            className="!w-dialog-md"
        >
            <div className="-m-6 flex h-dialog-chat min-h-0">
                {selectedPhone === phone && (
                    <ChatPanel
                        onLoadOlder={() => {
                            const oldest = useInboxStore.getState().messages[0]?.timestamp;
                            if (oldest) void load(oldest);
                        }}
                        onRetry={() => void load()}
                    />
                )}
            </div>
        </MyDialog>
    );
}

/**
 * The WhatsApp button of a profile. With WhatsApp connected for the institute it opens the chat
 * here; without it, it says so and offers WhatsApp itself. A number hidden from this role is
 * never handed to WhatsApp, which would show it.
 */
export function WhatsAppQuickChat({
    phone,
    name,
    className,
}: {
    phone: string;
    name?: string | null;
    className?: string;
}) {
    const { t } = useTranslation('manageStudentsProfileUi');
    const queryClient = useQueryClient();
    const [checking, setChecking] = useState(false);
    const [notice, setNotice] = useState<'notSetUp' | 'checkFailed' | null>(null);
    const [chatPhone, setChatPhone] = useState<string | null>(null);
    const hidden = isMaskedContact(phone);
    const label = `${t('quickContact.whatsapp')}: ${phone.trim()}`;
    const closeChat = useCallback(() => setChatPhone(null), []);

    const handleClick = async () => {
        if (notice) return setNotice(null);
        const instituteId = getInstituteId();
        setChecking(true);
        try {
            const status = await queryClient.fetchQuery({
                queryKey: ['whatsapp-provider-status', instituteId],
                queryFn: getWhatsAppProviderStatus,
                staleTime: STATUS_STALE_MS,
            });
            const connected = status.providers?.some(
                (p) => p.name === status.activeProvider && (p.configured || p.isConfigured)
            );
            const next = connected ? reshapePhone(phone, (n) => normalizePhoneForInput(n)) : '';
            if (next) setChatPhone(next);
            else setNotice(connected ? 'checkFailed' : 'notSetUp');
        } catch (error) {
            console.error('Could not check the WhatsApp setup', error);
            setNotice('checkFailed');
        } finally {
            setChecking(false);
        }
    };

    return (
        <>
            <Popover open={notice !== null} onOpenChange={(open) => !open && setNotice(null)}>
                <PopoverAnchor asChild>
                    <button
                        type="button"
                        onClick={() => void handleClick()}
                        disabled={checking}
                        title={label}
                        aria-label={label}
                        className={className}
                    >
                        {checking ? (
                            <CircleNotch className="size-4 animate-spin" />
                        ) : (
                            <WhatsappLogo className="size-4" weight="duotone" />
                        )}
                    </button>
                </PopoverAnchor>
                <PopoverContent align="start" className="space-y-3">
                    <p className="text-body text-neutral-700">
                        {notice === 'checkFailed'
                            ? t('whatsappChat.checkFailed')
                            : t('whatsappChat.notSetUp')}
                    </p>
                    {hidden ? (
                        <p className="text-caption text-neutral-500">
                            {t('whatsappChat.numberHidden')}
                        </p>
                    ) : (
                        <MyButton
                            buttonType="secondary"
                            scale="small"
                            onClick={() => {
                                window.open(
                                    `https://wa.me/${phone.replace(/\D/g, '')}`,
                                    '_blank',
                                    'noopener,noreferrer'
                                );
                                setNotice(null);
                            }}
                        >
                            <ArrowSquareOut className="size-3.5" />
                            {t('whatsappChat.openDirect')}
                        </MyButton>
                    )}
                </PopoverContent>
            </Popover>
            {chatPhone && (
                <ChatDialog
                    phone={chatPhone}
                    heading={name?.trim() || t('quickContact.whatsapp')}
                    onClose={closeChat}
                />
            )}
        </>
    );
}
