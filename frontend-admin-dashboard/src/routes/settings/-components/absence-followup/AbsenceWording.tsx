/**
 * Settings → Absence follow-up: the wording of each message (ABSENCE_FOLLOWUP_SETTING.messages)
 * and the WhatsApp templates to register with Meta for it. The parent owns the text and saves it.
 */
import { useTranslation } from 'react-i18next';
import { ChatText, Warning, WhatsappLogo } from '@phosphor-icons/react';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { Skeleton } from '@/components/ui/skeleton';
import { MyButton } from '@/components/design-system/button';
import type { AbsenceMessageKey, AbsenceMessagesResponse } from '@/services/absence-followup';
import { sameWording } from '../payment-reminders/fee-reminder-wording';
import {
    MessageField,
    PlaceholderList,
    WhatsAppTemplateCard,
} from '../message-wording/WordingParts';

const GROUPS: Array<{ id: 'student' | 'staff'; keys: AbsenceMessageKey[] }> = [
    { id: 'student', keys: ['STUDENT_MISSED', 'STUDENT_REMINDER'] },
    { id: 'staff', keys: ['STAFF_ALERT', 'STAFF_RISK'] },
];

interface StateProps {
    isLoading: boolean;
    isError: boolean;
    onRetry: () => void;
}

function LoadState({ isLoading, isError, onRetry }: StateProps) {
    const { t } = useTranslation('settingsAbsenceFollowup');
    if (isLoading) {
        return (
            <div className="space-y-3">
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

const usePlaceholderLabel = () => {
    const { t } = useTranslation('settingsAbsenceFollowup');
    return (data: AbsenceMessagesResponse | undefined, p: string) =>
        t(`placeholders.${p}`, { defaultValue: data?.placeholders[p] ?? p });
};

export function AbsenceWording({
    data,
    wording,
    onChange,
    ...state
}: StateProps & {
    data: AbsenceMessagesResponse | undefined;
    wording: Partial<Record<AbsenceMessageKey, string>>;
    onChange: (key: AbsenceMessageKey, text: string) => void;
}) {
    const { t } = useTranslation('settingsAbsenceFollowup');
    const label = usePlaceholderLabel();
    return (
        <Card>
            <CardHeader>
                <CardTitle className="flex items-center gap-2">
                    <ChatText className="size-5 text-primary-500" />
                    {t('wording.title')}
                </CardTitle>
                <CardDescription>{t('wording.description')}</CardDescription>
            </CardHeader>
            <CardContent className="space-y-6">
                <LoadState {...state} />
                {data && (
                    <>
                        <PlaceholderList
                            title={t('wording.placeholdersTitle')}
                            hint={t('wording.boldHint')}
                            items={Object.keys(data.placeholders).map((p) => ({
                                key: p,
                                label: label(data, p),
                            }))}
                        />
                        {GROUPS.map((group) => (
                            <div key={group.id} className="space-y-3">
                                <p className="flex items-center gap-2 text-subtitle font-semibold text-neutral-700">
                                    {t(`wording.groups.${group.id}`)}
                                    {group.keys.some(
                                        (k) => !sameWording(wording[k], data.defaults[k])
                                    ) && <Badge variant="secondary">{t('wording.edited')}</Badge>}
                                </p>
                                <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
                                    {group.keys.map((key) => (
                                        <MessageField
                                            key={key}
                                            id={`absence-message-${key}`}
                                            label={t(`messages.${key}`)}
                                            text={wording[key] ?? ''}
                                            defaultText={data.defaults[key]}
                                            onChange={(text) => onChange(key, text)}
                                            resetLabel={t('wording.reset')}
                                            emptyHint={t('wording.emptyUsesDefault')}
                                            rows={key === 'STAFF_ALERT' ? 8 : 5}
                                        />
                                    ))}
                                </div>
                            </div>
                        ))}
                    </>
                )}
            </CardContent>
        </Card>
    );
}

export function AbsenceWhatsAppTemplates({
    data,
    unsaved,
    ...state
}: StateProps & { data: AbsenceMessagesResponse | undefined; unsaved: boolean }) {
    const { t } = useTranslation('settingsAbsenceFollowup');
    const label = usePlaceholderLabel();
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
                <ul className="list-disc space-y-1 ps-5 text-body text-neutral-700">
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
                        {data.whatsapp.map((tpl) => (
                            <WhatsAppTemplateCard
                                key={tpl.key}
                                tpl={tpl}
                                title={t(`messages.${tpl.key}`, { defaultValue: tpl.key })}
                                words={{
                                    name: t('whatsapp.name'),
                                    body: t('whatsapp.body'),
                                    params: t('whatsapp.params'),
                                    copyName: t('whatsapp.copyName'),
                                    copyBody: t('whatsapp.copyBody'),
                                    copied: t('whatsapp.copied'),
                                    copyFailed: t('whatsapp.copyFailed'),
                                }}
                                paramLabel={(p) => label(data, p)}
                            />
                        ))}
                    </div>
                )}
            </CardContent>
        </Card>
    );
}
