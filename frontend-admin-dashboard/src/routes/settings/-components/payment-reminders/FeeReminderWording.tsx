/**
 * Settings → Payment reminders: the wording of each reminder (saved in
 * FEE_REMINDER_SETTING.messages) and the WhatsApp templates the institute registers with Meta
 * for that wording. The parent owns the text and saves it with the rest of the setting.
 */
import { useTranslation } from 'react-i18next';
import { ChatText, WhatsappLogo, Warning } from '@phosphor-icons/react';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Accordion, AccordionContent, AccordionItem, AccordionTrigger } from '@/components/ui/accordion';
import { Badge } from '@/components/ui/badge';
import { Skeleton } from '@/components/ui/skeleton';
import { MyButton } from '@/components/design-system/button';
import {
    FEE_MESSAGE_GROUPS,
    sameWording,
    type FeeMessageKey,
    type FeeReminderMessagesResponse,
} from './fee-reminder-wording';
import { MessageField, PlaceholderList as SharedPlaceholderList, WhatsAppTemplateCard } from '../message-wording/WordingParts';

interface StateProps {
    isLoading: boolean;
    isError: boolean;
    onRetry: () => void;
}

function LoadState({ isLoading, isError, onRetry }: StateProps) {
    const { t } = useTranslation('settingsPaymentReminders');
    if (isLoading) {
        return (
            <div className="space-y-3">
                <Skeleton className="h-10 w-full" />
                <Skeleton className="h-10 w-full" />
                <Skeleton className="h-10 w-full" />
            </div>
        );
    }
    if (isError) {
        return (
            <div className="flex items-center gap-3 text-body text-danger-600">
                {t('wording.loadFailed')}
                <MyButton type="button" buttonType="text" scale="small" onClick={onRetry}>
                    {t('retry')}
                </MyButton>
            </div>
        );
    }
    return null;
}

/** The {{placeholders}} a message may use, each with what it is filled with. */
function PlaceholderList({ placeholders }: { placeholders: string[] }) {
    const { t } = useTranslation('settingsPaymentReminders');
    return (
        <SharedPlaceholderList
            title={t('wording.placeholdersTitle')}
            hint={t('wording.boldHint')}
            items={placeholders.map((p) => ({ key: p, label: t(`placeholders.${p}`, { defaultValue: p }) }))}
        />
    );
}

interface WordingProps extends StateProps {
    data: FeeReminderMessagesResponse | undefined;
    wording: Partial<Record<FeeMessageKey, string>>;
    onChange: (key: FeeMessageKey, text: string) => void;
}

export function FeeReminderWording({ data, wording, onChange, ...state }: WordingProps) {
    const { t } = useTranslation('settingsPaymentReminders');
    return (
        <Card>
            <CardHeader>
                <CardTitle className="flex items-center gap-2">
                    <ChatText className="size-5 text-primary-500" />
                    {t('wording.title')}
                </CardTitle>
                <CardDescription>{t('wording.description')}</CardDescription>
            </CardHeader>
            <CardContent className="space-y-4">
                <LoadState {...state} />
                {data && (
                    <>
                        <PlaceholderList placeholders={data.placeholders} />
                        <Accordion type="multiple" className="w-full">
                            {FEE_MESSAGE_GROUPS.map((group) => (
                                <AccordionItem key={group.id} value={group.id}>
                                    <AccordionTrigger className="text-subtitle">
                                        <span className="flex items-center gap-2">
                                            {t(`wording.groups.${group.id}`)}
                                            {group.keys.some(
                                                (k) => !sameWording(wording[k], data.defaults[k])
                                            ) && (
                                                <Badge variant="secondary">{t('wording.edited')}</Badge>
                                            )}
                                        </span>
                                    </AccordionTrigger>
                                    <AccordionContent>
                                        <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
                                            {group.keys.map((key, i) => (
                                                <MessageField
                                                    key={key}
                                                    id={`fee-message-${key}`}
                                                    label={
                                                        group.id === 'popup'
                                                            ? t(i === 0 ? 'wording.popupDue' : 'wording.popupOverdue')
                                                            : t(i === 0 ? 'wording.single' : 'wording.multi')
                                                    }
                                                    text={wording[key] ?? ''}
                                                    defaultText={data.defaults[key]}
                                                    onChange={(text) => onChange(key, text)}
                                                    resetLabel={t('wording.reset')}
                                                    emptyHint={t('wording.emptyUsesDefault')}
                                                />
                                            ))}
                                        </div>
                                    </AccordionContent>
                                </AccordionItem>
                            ))}
                        </Accordion>
                    </>
                )}
            </CardContent>
        </Card>
    );
}

interface TemplatesProps extends StateProps {
    data: FeeReminderMessagesResponse | undefined;
    /** The wording on screen differs from what is saved, so these templates are out of date. */
    unsaved: boolean;
}

const TEMPLATE_GROUP: Record<string, { group: string; variant: 'single' | 'multi' }> = {
    BEFORE_SINGLE: { group: 'before', variant: 'single' },
    BEFORE_MULTI: { group: 'before', variant: 'multi' },
    DUE_SINGLE: { group: 'due', variant: 'single' },
    DUE_MULTI: { group: 'due', variant: 'multi' },
    OVERDUE_SINGLE: { group: 'overdue', variant: 'single' },
    OVERDUE_MULTI: { group: 'overdue', variant: 'multi' },
};

export function FeeReminderWhatsAppTemplates({ data, unsaved, ...state }: TemplatesProps) {
    const { t } = useTranslation('settingsPaymentReminders');
    const done = t('whatsapp.copied');
    const failed = t('whatsapp.copyFailed');
    return (
        <Card>
            <CardHeader>
                <CardTitle className="flex items-center gap-2">
                    <WhatsappLogo className="size-5 text-success-600" />
                    {t('whatsapp.title')}
                </CardTitle>
                <CardDescription>{t('whatsapp.description')}</CardDescription>
            </CardHeader>
            <CardContent className="space-y-4">
                <ul className="list-disc space-y-1 pl-5 text-body text-neutral-700">
                    <li>{t('whatsapp.stepRegister')}</li>
                    <li>{t('whatsapp.stepExactName')}</li>
                    <li>{t('whatsapp.stepCategory')}</li>
                    <li>{t('whatsapp.stepReregister')}</li>
                </ul>
                {unsaved && (
                    <div className="flex items-start gap-2 rounded-md bg-warning-50 p-3 text-caption text-warning-700 ring-1 ring-warning-200">
                        <Warning className="mt-0.5 size-4 shrink-0" />
                        <span>{t('whatsapp.unsaved')}</span>
                    </div>
                )}
                <LoadState {...state} />
                {data && (
                    <div className="grid grid-cols-1 gap-4 xl:grid-cols-2">
                        {data.whatsapp.map((tpl) => {
                            const meta = TEMPLATE_GROUP[tpl.key];
                            return (
                                <WhatsAppTemplateCard
                                    key={tpl.key}
                                    tpl={tpl}
                                    title={
                                        meta
                                            ? `${t(`wording.groups.${meta.group}`)} · ${t(`wording.${meta.variant}`)}`
                                            : tpl.key
                                    }
                                    words={{
                                        name: t('whatsapp.name'),
                                        body: t('whatsapp.body'),
                                        params: t('whatsapp.params'),
                                        copyName: t('whatsapp.copyName'),
                                        copyBody: t('whatsapp.copyBody'),
                                        copied: done,
                                        copyFailed: failed,
                                    }}
                                    paramLabel={(p) => t(`placeholders.${p}`, { defaultValue: p })}
                                />
                            );
                        })}
                    </div>
                )}
            </CardContent>
        </Card>
    );
}
