import { useEffect, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { useTranslation } from 'react-i18next';

import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Label } from '@/components/ui/label';
import { WhatsAppSenderLine } from '@/components/messaging/WhatsAppSenderLine';
import { TemplateSelector } from '@/components/templates';
import {
    TemplateSearchableSelect,
    type TemplateOption,
} from '@/components/templates/TemplateSearchableSelect';
import { MessageTemplate } from '@/types/message-template-types';
import { getMessageTemplate } from '@/services/message-template-service';
import { getInstituteId } from '@/constants/helper';
import {
    clearResultTemplate,
    getResultTemplate,
    listResultWhatsAppTemplates,
    setResultTemplate,
    setResultWhatsAppTemplate,
    type ResultAudience,
    type ResultChannel,
} from '@/services/result-notification-templates';

/** i18n key prefix of one picker: the learner's own, or the parents' copy. */
const keyPrefix = (channel: ResultChannel, audience: ResultAudience) =>
    `${audience === 'PARENT' ? 'parents.' : ''}${channel === 'EMAIL' ? 'email' : 'whatsapp'}`;

/**
 * Which email and WhatsApp template go out when results are released, institute-wide.
 * An assessment can override these. With no email template chosen the platform's default
 * result email is sent, so learners always get their report; WhatsApp is sent only when a
 * template (approved by WhatsApp, with a document header) is chosen. Parents get nothing
 * until a parent template is chosen.
 */
function ResultTemplateChannel({
    channel,
    audience = 'LEARNER',
}: {
    channel: ResultChannel;
    audience?: ResultAudience;
}) {
    const { t } = useTranslation('settingsResultNotification');
    const queryClient = useQueryClient();
    const instituteId = getInstituteId() ?? '';
    const [selected, setSelected] = useState<MessageTemplate | null>(null);
    const queryKey = ['result-notification-template', instituteId, channel, audience];
    const keys = keyPrefix(channel, audience);
    const label = t(`${keys}.label`);

    const { data: config, isLoading } = useQuery({
        queryKey,
        queryFn: () => getResultTemplate(instituteId, channel, undefined, audience),
        enabled: !!instituteId,
        staleTime: 60 * 1000,
    });

    useEffect(() => {
        if (!config?.template_id) {
            setSelected(null);
            return;
        }
        getMessageTemplate(config.template_id)
            .then(setSelected)
            .catch(() => setSelected(null));
    }, [config?.template_id]);

    const { mutate: save } = useMutation({
        mutationFn: (templateId: string | null) =>
            templateId
                ? setResultTemplate(instituteId, channel, templateId, undefined, audience)
                : clearResultTemplate(instituteId, channel, undefined, audience),
        onSuccess: () => {
            toast.success(t('toasts.updated', { label }));
            queryClient.invalidateQueries({ queryKey });
        },
        onError: () => toast.error(t('toasts.updateFailed', { label: label.toLowerCase() })),
    });

    return (
        <div className="flex flex-col gap-2">
            <Label>{label}</Label>
            <p className="text-caption text-neutral-500">{t(`${keys}.description`)}</p>
            {isLoading ? (
                <div className="text-body text-neutral-500">{t('loading')}</div>
            ) : (
                <TemplateSelector
                    templateType={channel}
                    selectedTemplate={selected}
                    onTemplateSelect={(template: MessageTemplate | null) => {
                        setSelected(template);
                        save(template?.id ?? null);
                    }}
                    variant="dropdown"
                    placeholder={t(`${keys}.placeholder`)}
                />
            )}
        </div>
    );
}

/**
 * WhatsApp templates live in the WhatsApp template builder (notification-service), so they are
 * listed from there and bound by name; the server registers the chosen one on first use. For
 * learners only approved templates with a Document header are offered (the report PDF is that
 * document); parents may also get a text-only template.
 */
function ResultWhatsAppChannel({ audience = 'LEARNER' }: { audience?: ResultAudience }) {
    const { t } = useTranslation('settingsResultNotification');
    const queryClient = useQueryClient();
    const instituteId = getInstituteId() ?? '';
    const textAllowed = audience === 'PARENT';
    const queryKey = ['result-notification-template', instituteId, 'WHATSAPP', audience];
    const keys = keyPrefix('WHATSAPP', audience);
    const label = t(`${keys}.label`);

    const { data: config, isLoading: configLoading } = useQuery({
        queryKey,
        queryFn: () => getResultTemplate(instituteId, 'WHATSAPP', undefined, audience),
        enabled: !!instituteId,
        staleTime: 60 * 1000,
    });

    // The number the binding sends from ('' = the default); its templates are listed below.
    const [sender, setSender] = useState('');
    useEffect(() => {
        setSender(config?.whatsapp_sender ?? '');
    }, [config?.whatsapp_sender]);

    const {
        data: available = [],
        isLoading: listLoading,
        isError: listError,
    } = useQuery({
        queryKey: ['result-notification-whatsapp-templates', instituteId, textAllowed, sender],
        queryFn: () => listResultWhatsAppTemplates(instituteId, { textAllowed, sender: sender || undefined }),
        enabled: !!instituteId,
        staleTime: 5 * 60 * 1000,
    });

    const options: TemplateOption[] = available.map((template) => ({
        value: `${template.name}::${template.language}`,
        name: template.name,
        language: template.language,
        category: template.category,
        status: 'APPROVED',
        preview: template.bodyText,
    }));
    const current = config?.template_name
        ? options.find((option) => option.name === config.template_name)
        : undefined;

    const { mutate: save, isPending } = useMutation({
        mutationFn: ({ value, from }: { value: string; from: string }) => {
            if (value === 'none')
                return clearResultTemplate(instituteId, 'WHATSAPP', undefined, audience);
            const [name = '', language = 'en'] = value.split('::');
            return setResultWhatsAppTemplate(instituteId, name, language, undefined, audience, from);
        },
        onSuccess: () => {
            toast.success(t('toasts.updated', { label }));
            queryClient.invalidateQueries({ queryKey });
        },
        onError: (error: unknown) => {
            const reason = (error as { response?: { data?: { ex?: string; message?: string } } })
                ?.response?.data;
            toast.error(
                reason?.ex ||
                    reason?.message ||
                    t('toasts.updateFailed', { label: label.toLowerCase() })
            );
        },
    });

    return (
        <div className="flex flex-col gap-2">
            <Label>{label}</Label>
            <p className="text-caption text-neutral-500">{t(`${keys}.description`)}</p>
            <WhatsAppSenderLine
                value={sender}
                onChange={(next) => {
                    setSender(next);
                    // A bound template moves with the number; it must be approved on that number too.
                    if (config?.template_name) {
                        const language = current?.language ?? 'en';
                        save({ value: `${config.template_name}::${language}`, from: next });
                    }
                }}
            />
            {listError ? (
                <p className="text-caption text-danger-600">{t('whatsapp.loadFailed')}</p>
            ) : (
                <TemplateSearchableSelect
                    options={options}
                    value={current?.value ?? (config?.template_name ? undefined : 'none')}
                    onChange={(value) => save({ value, from: sender })}
                    loading={configLoading || listLoading}
                    disabled={isPending}
                    placeholder={config?.template_name ?? t(`${keys}.placeholder`)}
                    emptyText={t(`${keys}.empty`)}
                    noneOption={{ value: 'none', label: t(`${keys}.placeholder`) }}
                />
            )}
            {current?.preview && (
                <p className="whitespace-pre-wrap rounded-md bg-neutral-50 px-3 py-2 text-caption text-neutral-700">
                    {current.preview}
                </p>
            )}
            {!listLoading && !listError && options.length === 0 && (
                <p className="text-caption text-neutral-500">{t(`${keys}.empty`)}</p>
            )}
        </div>
    );
}

const RESULT_VARIABLES = [
    'student_name',
    'parent_name',
    'first_name',
    'assessment_name',
    'institute_name',
    'score',
    'max_score',
    'percentage',
    'rank',
    'participants',
    'enrollment_number',
    'result_date',
];

export default function ResultNotificationTemplatesCard() {
    const { t } = useTranslation('settingsResultNotification');
    return (
        <Card>
            <CardHeader>
                <CardTitle>{t('title')}</CardTitle>
                <CardDescription>{t('description')}</CardDescription>
            </CardHeader>
            <CardContent className="flex flex-col gap-6">
                <ResultTemplateChannel channel="EMAIL" />
                <ResultWhatsAppChannel />
                <div className="flex flex-col gap-4 border-t border-neutral-200 pt-4">
                    <div className="flex flex-col gap-1">
                        <span className="text-subtitle font-semibold text-neutral-700">
                            {t('parents.title')}
                        </span>
                        <p className="text-caption text-neutral-500">{t('parents.description')}</p>
                    </div>
                    <ResultTemplateChannel channel="EMAIL" audience="PARENT" />
                    <ResultWhatsAppChannel audience="PARENT" />
                </div>
                <div className="flex flex-col gap-2 text-caption text-neutral-500">
                    <span>{t('variablesHelp')}</span>
                    <div className="flex flex-wrap gap-1">
                        {RESULT_VARIABLES.map((name) => (
                            <code
                                key={name}
                                className="rounded-sm bg-neutral-100 px-1 text-neutral-700"
                            >
                                {`{{${name}}}`}
                            </code>
                        ))}
                    </div>
                    <span>
                        {t('variablesProfile')}{' '}
                        <code className="rounded-sm bg-neutral-100 px-1 text-neutral-700">
                            {'{{scholarship_percent}}'}
                        </code>
                    </span>
                </div>
            </CardContent>
        </Card>
    );
}
