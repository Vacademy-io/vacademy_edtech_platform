/**
 * Settings → Payment reminders: the wording of each reminder (saved in
 * FEE_REMINDER_SETTING.messages) and the WhatsApp templates the institute registers with Meta
 * for that wording. The parent owns the text and saves it with the rest of the setting.
 */
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { ArrowCounterClockwise, ChatText, Copy, WhatsappLogo, Warning } from '@phosphor-icons/react';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Accordion, AccordionContent, AccordionItem, AccordionTrigger } from '@/components/ui/accordion';
import { Badge } from '@/components/ui/badge';
import { Label } from '@/components/ui/label';
import { Skeleton } from '@/components/ui/skeleton';
import { Textarea } from '@/components/ui/textarea';
import { MyButton } from '@/components/design-system/button';
import { cn } from '@/lib/utils';
import {
    FEE_MESSAGE_GROUPS,
    sameWording,
    type FeeMessageKey,
    type FeeReminderMessagesResponse,
} from './fee-reminder-wording';

const braces = (name: string) => `{{${name}}}`;

const copy = async (text: string, done: string, failed: string) => {
    try {
        await navigator.clipboard.writeText(text);
        toast.success(done);
    } catch {
        toast.error(failed);
    }
};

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
        <div className="rounded-lg border border-neutral-200 bg-neutral-50 p-4">
            <p className="mb-2 text-body font-semibold text-neutral-700">{t('wording.placeholdersTitle')}</p>
            <ul className="grid grid-cols-1 gap-x-6 gap-y-1 sm:grid-cols-2">
                {placeholders.map((p) => (
                    <li key={p} className="flex flex-wrap items-baseline gap-2 text-caption text-neutral-600">
                        <code className="rounded-sm bg-card px-1 font-mono text-primary-600 ring-1 ring-neutral-200">
                            {braces(p)}
                        </code>
                        <span>{t(`placeholders.${p}`, { defaultValue: p })}</span>
                    </li>
                ))}
            </ul>
            <p className="mt-2 text-caption text-neutral-500">{t('wording.boldHint')}</p>
        </div>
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
                                            {group.keys.map((key, i) => {
                                                const text = wording[key] ?? '';
                                                const isDefault = sameWording(text, data.defaults[key]);
                                                const id = `fee-message-${key}`;
                                                return (
                                                    <div key={key} className="space-y-2">
                                                        <div className="flex items-center justify-between gap-2">
                                                            <Label htmlFor={id}>
                                                                {group.id === 'popup'
                                                                    ? t(i === 0 ? 'wording.popupDue' : 'wording.popupOverdue')
                                                                    : t(i === 0 ? 'wording.single' : 'wording.multi')}
                                                            </Label>
                                                            <MyButton
                                                                type="button"
                                                                buttonType="text"
                                                                scale="small"
                                                                disable={isDefault}
                                                                onClick={() => onChange(key, data.defaults[key] ?? '')}
                                                            >
                                                                <ArrowCounterClockwise className="size-4" />
                                                                {t('wording.reset')}
                                                            </MyButton>
                                                        </div>
                                                        <Textarea
                                                            id={id}
                                                            rows={9}
                                                            value={text}
                                                            onChange={(e) => onChange(key, e.target.value)}
                                                            className="font-mono text-caption"
                                                        />
                                                        {text.trim() === '' && (
                                                            <p className="text-caption text-neutral-500">
                                                                {t('wording.emptyUsesDefault')}
                                                            </p>
                                                        )}
                                                    </div>
                                                );
                                            })}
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
                                <div
                                    key={tpl.key}
                                    className="flex flex-col gap-3 rounded-lg border border-neutral-200 bg-card p-4"
                                >
                                    <div className="flex flex-wrap items-center justify-between gap-2">
                                        <p className="text-subtitle font-semibold text-neutral-800">
                                            {meta
                                                ? `${t(`wording.groups.${meta.group}`)} · ${t(`wording.${meta.variant}`)}`
                                                : tpl.key}
                                        </p>
                                    </div>
                                    <div className="flex flex-wrap items-center gap-2">
                                        <span className="text-caption text-neutral-500">{t('whatsapp.name')}</span>
                                        <code className="rounded-sm bg-neutral-50 px-2 py-0.5 font-mono text-body text-neutral-800 ring-1 ring-neutral-200">
                                            {tpl.name}
                                        </code>
                                        <MyButton
                                            type="button"
                                            buttonType="text"
                                            scale="small"
                                            onClick={() => copy(tpl.name, done, failed)}
                                        >
                                            <Copy className="size-4" />
                                            {t('whatsapp.copyName')}
                                        </MyButton>
                                    </div>
                                    <div className="space-y-1">
                                        <div className="flex items-center justify-between gap-2">
                                            <span className="text-caption text-neutral-500">{t('whatsapp.body')}</span>
                                            <MyButton
                                                type="button"
                                                buttonType="text"
                                                scale="small"
                                                onClick={() => copy(tpl.body, done, failed)}
                                            >
                                                <Copy className="size-4" />
                                                {t('whatsapp.copyBody')}
                                            </MyButton>
                                        </div>
                                        <pre
                                            className={cn(
                                                'max-h-64 overflow-auto whitespace-pre-wrap break-words rounded-md bg-neutral-50 p-3',
                                                'font-mono text-caption text-neutral-800 ring-1 ring-neutral-200'
                                            )}
                                        >
                                            {tpl.body}
                                        </pre>
                                    </div>
                                    {tpl.params.length > 0 && (
                                        <div className="space-y-1">
                                            <span className="text-caption text-neutral-500">
                                                {t('whatsapp.params')}
                                            </span>
                                            <ul className="space-y-0.5">
                                                {tpl.params.map((p, i) => (
                                                    <li
                                                        key={`${p}-${i}`}
                                                        className="flex flex-wrap items-baseline gap-2 text-caption text-neutral-700"
                                                    >
                                                        <code className="font-mono text-primary-600">
                                                            {braces(String(i + 1))}
                                                        </code>
                                                        <span>{t(`placeholders.${p}`, { defaultValue: p })}</span>
                                                    </li>
                                                ))}
                                            </ul>
                                        </div>
                                    )}
                                </div>
                            );
                        })}
                    </div>
                )}
            </CardContent>
        </Card>
    );
}
