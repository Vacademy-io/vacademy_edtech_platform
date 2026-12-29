import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { CircleNotch, PencilSimple, Plus, Star, Trash } from '@phosphor-icons/react';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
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
import { noAutofillProps } from '@/lib/no-autofill';
import { useWhatsAppSenderAccounts } from '@/hooks/use-message-senders';
import {
    addWhatsAppNumber,
    channelIdFromCredentials,
    createChannelMapping,
    deleteChannelMapping,
    getWebhookUrl,
    makeWhatsAppNumberDefault,
    providerToChannelType,
    removeWhatsAppNumber,
    updateWhatsAppNumber,
    PROVIDER_CREDENTIAL_FIELDS,
    type CredentialField,
    type WhatsAppNumberDetails,
} from '@/services/whatsapp-provider-service';

type Props = {
    providerName: string;
    providerLabel: string;
    /** The provider's own (first) number, shown above the others. */
    firstChannelId?: string;
    firstIsDefault: boolean;
    numbers: WhatsAppNumberDetails[];
    onChanged: () => Promise<void> | void;
};

type Editing = { id: string | null; label: string; credentials: Record<string, string> };

const errorText = (e: unknown, fallback: string) => {
    const err = e as { response?: { data?: { ex?: string; message?: string } }; message?: string };
    return err?.response?.data?.ex || err?.response?.data?.message || err?.message || fallback;
};

/** Inbound messages are routed by this mapping; a failure here must not undo the saved number. */
const mapChannel = async (provider: string, channelId: string | undefined) => {
    if (!channelId) return;
    await createChannelMapping({
        channelId,
        channelType: providerToChannelType(provider),
        displayChannelNumber: provider.toUpperCase() === 'WATI' ? channelId : '',
    }).catch(() => {});
};

const unmapChannel = async (channelId: string | null | undefined) => {
    if (!channelId) return;
    await deleteChannelMapping(channelId).catch(() => {});
};

/**
 * Every number of one provider: its first number, and the ones added after it. Each can be
 * named, edited, removed, or made the number that sends when nobody picks one.
 */
export function ProviderNumbers({
    providerName,
    providerLabel,
    firstChannelId,
    firstIsDefault,
    numbers,
    onChanged,
}: Props) {
    const { t } = useTranslation('settingsWhatsApp');
    const fields: CredentialField[] = PROVIDER_CREDENTIAL_FIELDS[providerName] || [];
    const [editing, setEditing] = useState<Editing | null>(null);
    const [busy, setBusy] = useState<string | null>(null);
    const [removing, setRemoving] = useState<WhatsAppNumberDetails | null>(null);

    const isSaved = (n: WhatsAppNumberDetails | undefined, field: CredentialField) =>
        field.type === 'password' && Boolean(n?.savedKeys?.includes(field.key));

    const startEdit = (n?: WhatsAppNumberDetails) =>
        setEditing({
            id: n?.id ?? null,
            label: n?.label ?? '',
            credentials: n ? { ...n.credentials } : {},
        });

    const save = async () => {
        if (!editing) return;
        const current = numbers.find((n) => n.id === editing.id);
        // Meta's App ID, App Secret and WABA ID help the webhook and templates, but a number
        // sends with its token and phone number ID alone.
        const required = fields.filter((f) =>
            providerName === 'META' ? ['access_token', 'phoneNumberId'].includes(f.key) : true
        );
        if (required.some((f) => !editing.credentials[f.key]?.trim() && !isSaved(current, f))) {
            toast.error(t('errors.fillAllFields'));
            return;
        }
        setBusy('save');
        try {
            const request = {
                provider: providerName,
                label: editing.label,
                credentials: editing.credentials,
            };
            const newChannel = channelIdFromCredentials(providerName, editing.credentials);
            if (editing.id) {
                await updateWhatsAppNumber(editing.id, request);
                if (current?.channelId && newChannel && current.channelId !== newChannel) {
                    await unmapChannel(current.channelId);
                }
                await mapChannel(providerName, newChannel);
                toast.success(t('numbers.updated'));
            } else {
                await addWhatsAppNumber(request);
                await mapChannel(providerName, newChannel);
                toast.success(t('numbers.added'));
            }
            setEditing(null);
            await onChanged();
        } catch (e) {
            toast.error(errorText(e, t('numbers.saveFailed')));
        } finally {
            setBusy(null);
        }
    };

    const makeDefault = async (n: WhatsAppNumberDetails) => {
        setBusy(`default:${n.id}`);
        try {
            await makeWhatsAppNumberDefault(n.id);
            toast.success(t('numbers.madeDefault'));
            await onChanged();
        } catch (e) {
            toast.error(errorText(e, t('numbers.saveFailed')));
        } finally {
            setBusy(null);
        }
    };

    const remove = async (n: WhatsAppNumberDetails) => {
        setBusy(`remove:${n.id}`);
        try {
            await removeWhatsAppNumber(n.id);
            await unmapChannel(n.channelId);
            toast.success(t('numbers.removed'));
            await onChanged();
        } catch (e) {
            toast.error(errorText(e, t('numbers.saveFailed')));
        } finally {
            setBusy(null);
            setRemoving(null);
        }
    };

    const editingCurrent = numbers.find((n) => n.id === editing?.id);

    // The phone number and business name people see, read from the number itself: the
    // channel id alone (a Meta phone number ID) means nothing to an admin.
    const { data: senderAccounts = [] } = useWhatsAppSenderAccounts();
    const shownAs = (channelId?: string | null) => {
        if (!channelId) return '';
        const account = senderAccounts.find((a) => a.channelId === channelId);
        return [account?.number, account?.businessName].filter(Boolean).join(' · ');
    };
    const numberText = (channelId?: string | null) => {
        const shown = shownAs(channelId);
        return (
            <>
                {shown && <span className="truncate text-sm text-neutral-700">{shown}</span>}
                {channelId && channelId !== shown && (
                    <span className="truncate font-mono text-xs text-neutral-400">{channelId}</span>
                )}
            </>
        );
    };

    return (
        <div className="space-y-3 border-t pt-4">
            <p className="text-xs font-medium text-muted-foreground">{t('numbers.title')}</p>

            <ul className="divide-y rounded-md border">
                <li className="flex flex-wrap items-center justify-between gap-2 px-3 py-2">
                    <div className="flex min-w-0 items-center gap-2">
                        <span className="text-sm font-medium text-neutral-800">
                            {t('numbers.firstNumber')}
                        </span>
                        {numberText(firstChannelId)}
                        {firstIsDefault && (
                            <Badge className="bg-green-100 text-green-700 hover:bg-green-100">
                                {t('numbers.default')}
                            </Badge>
                        )}
                    </div>
                </li>
                {numbers.map((n) => (
                    <li
                        key={n.id}
                        className="flex flex-wrap items-center justify-between gap-2 px-3 py-2"
                    >
                        <div className="min-w-0 space-y-0.5">
                            <div className="flex min-w-0 items-center gap-2">
                                <span className="truncate text-sm font-medium text-neutral-800">
                                    {n.label || providerLabel}
                                </span>
                                {numberText(n.channelId)}
                            </div>
                            {providerName === 'WATI' && n.channelId && (
                                <p className="break-all text-xs text-neutral-500">
                                    {getWebhookUrl('WATI', n.channelId)}
                                </p>
                            )}
                        </div>
                        <div className="flex items-center gap-1">
                            <Button
                                size="sm"
                                variant="ghost"
                                title={t('numbers.defaultHint')}
                                disabled={busy !== null}
                                onClick={() => makeDefault(n)}
                            >
                                {busy === `default:${n.id}` ? (
                                    <CircleNotch className="me-1 size-3 animate-spin" />
                                ) : (
                                    <Star className="me-1 size-3" />
                                )}
                                {t('numbers.makeDefault')}
                            </Button>
                            <Button
                                size="sm"
                                variant="ghost"
                                aria-label={t('card.edit')}
                                disabled={busy !== null}
                                onClick={() => startEdit(n)}
                            >
                                <PencilSimple className="size-4" />
                            </Button>
                            <Button
                                size="sm"
                                variant="ghost"
                                aria-label={t('numbers.remove')}
                                disabled={busy !== null}
                                onClick={() => setRemoving(n)}
                            >
                                <Trash className="size-4 text-danger-600" />
                            </Button>
                        </div>
                    </li>
                ))}
            </ul>

            {editing ? (
                <div className="space-y-4 rounded-md border bg-neutral-50 p-4">
                    <p className="text-sm font-medium">
                        {editing.id
                            ? t('numbers.editTitle')
                            : t('numbers.addTitle', { provider: providerLabel })}
                    </p>
                    <div className="grid gap-4 md:grid-cols-2 lg:grid-cols-3">
                        <div className="space-y-1">
                            <Label htmlFor={`${providerName}-number-label`}>
                                {t('numbers.label')}
                            </Label>
                            <Input
                                id={`${providerName}-number-label`}
                                placeholder={t('numbers.labelPlaceholder')}
                                value={editing.label}
                                onChange={(e) =>
                                    setEditing((prev) =>
                                        prev ? { ...prev, label: e.target.value } : prev
                                    )
                                }
                            />
                        </div>
                        {fields.map((field) => (
                            <div key={field.key} className="space-y-1">
                                <Label htmlFor={`${providerName}-number-${field.key}`}>
                                    {field.label}
                                </Label>
                                <Input
                                    id={`${providerName}-number-${field.key}`}
                                    type="text"
                                    {...noAutofillProps('text')}
                                    placeholder={
                                        isSaved(editingCurrent, field)
                                            ? t('editMode.keepSavedKey')
                                            : field.placeholder
                                    }
                                    value={editing.credentials[field.key] || ''}
                                    onChange={(e) =>
                                        setEditing((prev) =>
                                            prev
                                                ? {
                                                      ...prev,
                                                      credentials: {
                                                          ...prev.credentials,
                                                          [field.key]: e.target.value,
                                                      },
                                                  }
                                                : prev
                                        )
                                    }
                                />
                            </div>
                        ))}
                    </div>
                    <p className="text-xs text-muted-foreground">{t('numbers.templatesNote')}</p>
                    <div className="flex items-center justify-end gap-2">
                        <Button variant="ghost" size="sm" onClick={() => setEditing(null)}>
                            {t('editMode.cancel')}
                        </Button>
                        <Button size="sm" onClick={save} disabled={busy !== null}>
                            {busy === 'save' && <CircleNotch className="me-1 size-3 animate-spin" />}
                            {t('numbers.save')}
                        </Button>
                    </div>
                </div>
            ) : (
                <Button size="sm" variant="outline" onClick={() => startEdit()}>
                    <Plus className="me-1 size-3" />
                    {t('numbers.add')}
                </Button>
            )}

            <AlertDialog open={removing !== null} onOpenChange={(open) => !open && setRemoving(null)}>
                <AlertDialogContent>
                    <AlertDialogHeader>
                        <AlertDialogTitle>{t('numbers.remove')}</AlertDialogTitle>
                        <AlertDialogDescription>{t('numbers.removeConfirm')}</AlertDialogDescription>
                    </AlertDialogHeader>
                    <AlertDialogFooter>
                        <AlertDialogCancel>{t('editMode.cancel')}</AlertDialogCancel>
                        <AlertDialogAction
                            onClick={(e) => {
                                e.preventDefault();
                                if (removing) remove(removing);
                            }}
                            disabled={busy !== null}
                        >
                            {t('numbers.remove')}
                        </AlertDialogAction>
                    </AlertDialogFooter>
                </AlertDialogContent>
            </AlertDialog>
        </div>
    );
}

export default ProviderNumbers;
