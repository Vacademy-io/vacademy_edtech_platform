import { WhatsAppSenderLine } from '@/components/messaging/WhatsAppSenderLine';
import { Fragment, useMemo } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { WhatsappLogo } from '@phosphor-icons/react';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { Separator } from '@/components/ui/separator';
import {
    fetchWhatsAppTemplates,
    type WhatsAppTemplateInfo,
} from '@/routes/automation/chatbot-flows/-services/chatbot-flow-api';
import { listTemplates } from '@/routes/communication/whatsapp-templates/-services/template-api';
import {
    IN_PERSON_WHATSAPP_MESSAGES,
    LIVE_CLASS_WHATSAPP_MESSAGES,
    LIVE_CLASS_WHATSAPP_VALUES,
    type LiveClassWhatsAppMessage,
    type LiveClassWhatsAppTemplate,
    type LiveClassWhatsAppValue,
} from '@/services/live-session-settings';

type TemplatesByMessage = Partial<Record<LiveClassWhatsAppMessage, LiveClassWhatsAppTemplate>>;

interface LiveClassWhatsAppTemplatesCardProps {
    instituteId: string;
    value: TemplatesByMessage;
    /** The institute teaches in rooms, so those classes need templates of their own. */
    withInPerson: boolean;
    onChange: (next: TemplatesByMessage) => void;
}

const NOT_SENT = '__not_sent__';

/** What a freshly picked template's blanks are pre-filled with, in order. */
const DEFAULT_FILL: LiveClassWhatsAppValue[] = [
    'NAME',
    'SESSION_TITLE',
    'DATE_TIME',
    'LINK',
    'INSTITUTE_NAME',
    'DATE',
    'TIME',
    'ALL_TIMEZONE_TIMES',
];

const IN_PERSON_FILL: LiveClassWhatsAppValue[] = ['NAME', 'SESSION_TITLE', 'DATE_TIME', 'PLACE'];

const templateKey = (template: { name: string; language: string }) =>
    `${template.name}::${template.language}`;

/** Number of {{n}} blanks in the template body (the highest n, or the reported count). */
const blankCount = (template: WhatsAppTemplateInfo): number => {
    const numbers = [...(template.bodyText ?? '').matchAll(/\{\{\s*(\d+)\s*\}\}/g)].map((m) =>
        Number(m[1])
    );
    return Math.max(template.bodyParamCount ?? 0, ...numbers, 0);
};

const blank = (index: number) => `{{${index + 1}}}`;

/**
 * Settings → Live Sessions → WhatsApp messages: which approved WhatsApp template each live-class
 * message is sent with, and which class value fills each of the template's blanks.
 *
 * Stored in LIVE_SESSION_SETTING.whatsappTemplates and saved with the page's Save button. The
 * backend sends the values positionally ({{1}}, {{2}}…), so any approved template works however
 * its variables were named in the template builder.
 */
export function LiveClassWhatsAppTemplatesCard({
    instituteId,
    value,
    withInPerson,
    onChange,
}: LiveClassWhatsAppTemplatesCardProps) {
    const { t } = useTranslation('settingsLiveSession');
    // One number sends every live-class message; it is kept on each chosen template.
    const sender = Object.values(value).find((v) => v?.sender)?.sender ?? '';
    const changeSender = (next: string) => {
        const updated: TemplatesByMessage = {};
        for (const [message, template] of Object.entries(value)) {
            if (!template) continue;
            const { sender: _old, ...rest } = template;
            updated[message as LiveClassWhatsAppMessage] = next ? { ...rest, sender: next } : rest;
        }
        onChange(updated);
    };
    const {
        data: templates = [],
        isLoading,
        isError,
    } = useQuery({
        queryKey: ['live-class-whatsapp-templates', instituteId, sender],
        // Another number's templates are those synced from its own account.
        queryFn: async (): Promise<WhatsAppTemplateInfo[]> =>
            sender
                ? (await listTemplates(instituteId, undefined, sender)).map((tpl) => ({
                      name: tpl.name,
                      language: tpl.language ?? 'en',
                      category: tpl.category ?? '',
                      status: tpl.status ?? '',
                      headerType: tpl.headerType ?? 'NONE',
                      bodyText: tpl.bodyText,
                      bodyParamCount: 0,
                  }))
                : fetchWhatsAppTemplates(instituteId),
        enabled: !!instituteId,
        staleTime: 5 * 60 * 1000,
    });
    const approved = useMemo(
        () => templates.filter((tpl) => (tpl.status ?? '').toUpperCase() === 'APPROVED'),
        [templates]
    );

    const messages: readonly LiveClassWhatsAppMessage[] = withInPerson
        ? [...LIVE_CLASS_WHATSAPP_MESSAGES, ...IN_PERSON_WHATSAPP_MESSAGES]
        : LIVE_CLASS_WHATSAPP_MESSAGES;

    const pickTemplate = (message: LiveClassWhatsAppMessage, key: string) => {
        const next: TemplatesByMessage = { ...value };
        if (key === NOT_SENT) {
            delete next[message];
            onChange(next);
            return;
        }
        const template = approved.find((tpl) => templateKey(tpl) === key);
        if (!template) return;
        const fills = message.endsWith('_IN_PERSON') ? IN_PERSON_FILL : DEFAULT_FILL;
        next[message] = {
            name: template.name,
            language: template.language,
            params: Array.from(
                { length: blankCount(template) },
                (_, i) => fills[i] ?? 'NAME'
            ),
            ...(sender ? { sender } : {}),
        };
        onChange(next);
    };

    const fillBlank = (
        message: LiveClassWhatsAppMessage,
        index: number,
        fill: LiveClassWhatsAppValue
    ) => {
        const current = value[message];
        if (!current) return;
        const params = [...current.params];
        params[index] = fill;
        onChange({ ...value, [message]: { ...current, params } });
    };

    const preview = (template: WhatsAppTemplateInfo | undefined, chosen: LiveClassWhatsAppTemplate) =>
        (template?.bodyText ?? '').replace(/\{\{\s*(\d+)\s*\}\}/g, (match, n: string) => {
            const fill = chosen.params[Number(n) - 1];
            return fill ? `[${t(`whatsappTemplates.values.${fill}`)}]` : match;
        });

    return (
        <Card className="border-neutral-200 shadow-none">
            <CardHeader className="flex-row items-start gap-3 space-y-0 p-5 pb-4">
                <div className="flex size-9 items-center justify-center rounded-md bg-primary-50 text-primary-500">
                    <WhatsappLogo size={18} />
                </div>
                <div className="flex-1">
                    <CardTitle className="text-base">{t('whatsappTemplates.title')}</CardTitle>
                    <CardDescription>{t('whatsappTemplates.description')}</CardDescription>
                </div>
            </CardHeader>
            <CardContent className="flex flex-col gap-3 border-t border-neutral-100 p-5">
                <WhatsAppSenderLine value={sender} onChange={changeSender} />
                {isLoading ? (
                    <p className="text-sm text-neutral-500">{t('whatsappTemplates.loading')}</p>
                ) : isError ? (
                    <p className="text-sm text-danger-600">{t('whatsappTemplates.loadFailed')}</p>
                ) : (
                    <>
                        {approved.length === 0 && (
                            <p className="mb-3 rounded-md bg-neutral-50 px-3 py-2 text-xs text-neutral-600">
                                {t('whatsappTemplates.noApproved')}
                            </p>
                        )}
                        {messages.map((message, messageIndex) => {
                            const chosen = value[message];
                            const chosenTemplate = chosen
                                ? approved.find((tpl) => templateKey(tpl) === templateKey(chosen))
                                : undefined;
                            return (
                                <Fragment key={message}>
                                    {messageIndex > 0 && <Separator />}
                                    <div className="flex flex-col gap-3 py-3">
                                        <div className="flex flex-wrap items-start justify-between gap-4">
                                            <div className="min-w-0 flex-1">
                                                <div className="text-sm font-medium text-neutral-800">
                                                    {t(`whatsappTemplates.messages.${message}.title`)}
                                                </div>
                                                <div className="mt-0.5 text-xs text-neutral-500">
                                                    {t(
                                                        `whatsappTemplates.messages.${message}.description`
                                                    )}
                                                </div>
                                            </div>
                                            <Select
                                                value={chosen ? templateKey(chosen) : NOT_SENT}
                                                onValueChange={(key) => pickTemplate(message, key)}
                                            >
                                                <SelectTrigger className="h-9 w-64">
                                                    <SelectValue />
                                                </SelectTrigger>
                                                <SelectContent>
                                                    <SelectItem value={NOT_SENT}>
                                                        {t('whatsappTemplates.notSent')}
                                                    </SelectItem>
                                                    {chosen && !chosenTemplate && (
                                                        <SelectItem value={templateKey(chosen)}>
                                                            {chosen.name} ({chosen.language})
                                                        </SelectItem>
                                                    )}
                                                    {approved.map((tpl) => (
                                                        <SelectItem
                                                            key={templateKey(tpl)}
                                                            value={templateKey(tpl)}
                                                        >
                                                            {tpl.name} ({tpl.language})
                                                        </SelectItem>
                                                    ))}
                                                </SelectContent>
                                            </Select>
                                        </div>

                                        {chosen && !chosenTemplate && (
                                            <p className="text-xs text-warning-600">
                                                {t('whatsappTemplates.notApproved', {
                                                    name: chosen.name,
                                                })}
                                            </p>
                                        )}

                                        {chosen && chosenTemplate?.bodyText && (
                                            <div className="whitespace-pre-wrap rounded-md bg-neutral-50 px-3 py-2 text-xs text-neutral-700">
                                                {preview(chosenTemplate, chosen)}
                                            </div>
                                        )}

                                        {chosen && chosen.params.length > 0 && (
                                            <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
                                                {chosen.params.map((fill, index) => (
                                                    <div
                                                        key={index}
                                                        className="flex items-center gap-2"
                                                    >
                                                        <span className="w-12 shrink-0 font-mono text-xs text-neutral-500">
                                                            {blank(index)}
                                                        </span>
                                                        <Select
                                                            value={fill}
                                                            onValueChange={(v) =>
                                                                fillBlank(
                                                                    message,
                                                                    index,
                                                                    v as LiveClassWhatsAppValue
                                                                )
                                                            }
                                                        >
                                                            <SelectTrigger className="h-8 flex-1">
                                                                <SelectValue />
                                                            </SelectTrigger>
                                                            <SelectContent>
                                                                {LIVE_CLASS_WHATSAPP_VALUES.map(
                                                                    (option) => (
                                                                        <SelectItem
                                                                            key={option}
                                                                            value={option}
                                                                        >
                                                                            {t(
                                                                                `whatsappTemplates.values.${option}`
                                                                            )}
                                                                        </SelectItem>
                                                                    )
                                                                )}
                                                            </SelectContent>
                                                        </Select>
                                                    </div>
                                                ))}
                                            </div>
                                        )}
                                    </div>
                                </Fragment>
                            );
                        })}
                        <p className="mt-2 text-xs text-neutral-500">
                            {t('whatsappTemplates.footnote')}
                        </p>
                    </>
                )}
            </CardContent>
        </Card>
    );
}
