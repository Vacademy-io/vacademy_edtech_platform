import { useTranslation } from 'react-i18next';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { CheckCircle, Warning, WhatsappLogo } from '@phosphor-icons/react';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Label } from '@/components/ui/label';
import { Switch } from '@/components/ui/switch';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { MyButton } from '@/components/design-system/button';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { fetchAgents } from '@/routes/calling/ai-agents/-services/ai-agents';
import { apiKeyErrorMessage } from '../-services/evaluation-api-keys';
import { fetchWhatsAppCallReadiness, setWhatsAppCalling } from '../-services/whatsapp-calls';

export interface WhatsAppCallsSettings {
    enabled: boolean;
    agentId: string | null;
    record: boolean;
}

interface Props {
    value: WhatsAppCallsSettings;
    onChange: (value: WhatsAppCallsSettings) => void;
}

/**
 * Settings → AI calling → "WhatsApp calls": which agent answers calls to the institute's own
 * WhatsApp number (saved with the rest of the screen), and calling itself, which is switched on
 * at WhatsApp straight away. With the AI off, calls ring in the WhatsApp Inbox for counsellors.
 */
export function WhatsAppCallsCard({ value, onChange }: Props) {
    const { t } = useTranslation('settingsAiCalling');
    const queryClient = useQueryClient();
    const instituteId = getCurrentInstituteId() ?? '';
    const queryKey = ['whatsapp-call-readiness', instituteId];

    const readinessQuery = useQuery({
        queryKey,
        queryFn: () => fetchWhatsAppCallReadiness(instituteId),
        enabled: Boolean(instituteId),
        retry: false,
    });
    const agentsQuery = useQuery({
        queryKey: ['ai-agents', instituteId],
        queryFn: () => fetchAgents(instituteId),
        enabled: Boolean(instituteId),
    });
    const agents = (Array.isArray(agentsQuery.data) ? agentsQuery.data : []).filter(
        (a) => a.id && (a.enabled || a.id === value.agentId)
    );

    const callingMutation = useMutation({
        mutationFn: (on: boolean) => setWhatsAppCalling(instituteId, on),
        onSuccess: (view) => {
            queryClient.setQueryData(queryKey, view);
            toast.success(
                t(view.callingOn ? 'whatsappCalls.turnedOn' : 'whatsappCalls.turnedOff')
            );
        },
        onError: (err: unknown) =>
            toast.error(apiKeyErrorMessage(err) ?? t('whatsappCalls.changeFailed')),
    });

    const number = readinessQuery.data;
    const problems: string[] = [];
    if (number?.connected) {
        if (number.error) problems.push(number.error);
        else {
            if (!number.hasAppSecret || !number.appMatches) {
                problems.push(t('whatsappCalls.appMismatch', { app: number.appName ?? '—' }));
            }
            if (number.onWhatsAppBusinessApp) problems.push(t('whatsappCalls.onPhoneApp'));
        }
    }

    return (
        <Card>
            <CardHeader className="pb-3">
                <CardTitle className="flex items-center gap-2 text-base">
                    <WhatsappLogo className="size-4 text-primary-500" />
                    {t('whatsappCalls.title')}
                </CardTitle>
                <CardDescription>{t('whatsappCalls.description')}</CardDescription>
            </CardHeader>
            <CardContent className="space-y-5">
                {readinessQuery.isLoading && (
                    <p className="text-body text-neutral-500">{t('whatsappCalls.checking')}</p>
                )}
                {readinessQuery.isError && (
                    <p className="text-body text-danger-600">{t('whatsappCalls.checkFailed')}</p>
                )}
                {number && !number.connected && (
                    <p className="text-body text-neutral-600">{t('whatsappCalls.notConnected')}</p>
                )}

                {number?.connected && (
                    <>
                        <div className="flex items-center gap-3">
                            <Switch
                                id="whatsapp-calls-enabled"
                                checked={value.enabled}
                                onCheckedChange={(enabled) => onChange({ ...value, enabled })}
                            />
                            <Label htmlFor="whatsapp-calls-enabled" className="cursor-pointer">
                                {t('whatsappCalls.answer')}
                            </Label>
                        </div>

                        <div className="grid max-w-md gap-2">
                            <Label htmlFor="whatsapp-calls-agent">{t('whatsappCalls.agent')}</Label>
                            <Select
                                value={value.agentId ?? ''}
                                onValueChange={(agentId) => onChange({ ...value, agentId })}
                            >
                                <SelectTrigger id="whatsapp-calls-agent">
                                    <SelectValue placeholder={t('whatsappCalls.agentPlaceholder')} />
                                </SelectTrigger>
                                <SelectContent>
                                    {agents.map((a) => (
                                        <SelectItem key={a.id} value={a.id ?? ''}>
                                            {a.name || a.id}
                                        </SelectItem>
                                    ))}
                                </SelectContent>
                            </Select>
                            <p className="text-caption text-neutral-500">
                                {t('whatsappCalls.agentHint')}
                            </p>
                        </div>

                        <div className="space-y-1">
                            <div className="flex items-center gap-3">
                                <Switch
                                    id="whatsapp-calls-record"
                                    checked={value.record}
                                    onCheckedChange={(record) => onChange({ ...value, record })}
                                />
                                <Label htmlFor="whatsapp-calls-record" className="cursor-pointer">
                                    {t('whatsappCalls.record')}
                                </Label>
                            </div>
                            <p className="text-caption text-neutral-500">
                                {t('whatsappCalls.recordHint')}
                            </p>
                        </div>

                        {problems.map((p) => (
                            <p
                                key={p}
                                className="flex items-start gap-2 rounded-md bg-warning-50 p-3 text-body text-warning-600"
                            >
                                <Warning className="mt-0.5 size-4 shrink-0" />
                                {p}
                            </p>
                        ))}

                        <div className="flex flex-wrap items-center justify-between gap-3 rounded-md border border-neutral-200 p-3">
                            <div className="min-w-0">
                                <p className="flex items-center gap-2 text-body text-neutral-700">
                                    {number.callingOn && (
                                        <CheckCircle className="size-4 shrink-0 text-success-600" />
                                    )}
                                    {t(
                                        number.callingOn
                                            ? 'whatsappCalls.numberOn'
                                            : 'whatsappCalls.numberOff',
                                        { number: number.number ?? '' }
                                    )}
                                </p>
                                <p className="text-caption text-neutral-500">
                                    {t('whatsappCalls.numberHint')}
                                </p>
                            </div>
                            <MyButton
                                type="button"
                                scale="small"
                                buttonType={number.callingOn ? 'secondary' : 'primary'}
                                disable={callingMutation.isPending}
                                onClick={() => callingMutation.mutate(!number.callingOn)}
                            >
                                {t(
                                    number.callingOn
                                        ? 'whatsappCalls.turnOff'
                                        : 'whatsappCalls.turnOn'
                                )}
                            </MyButton>
                        </div>
                    </>
                )}
            </CardContent>
        </Card>
    );
}
