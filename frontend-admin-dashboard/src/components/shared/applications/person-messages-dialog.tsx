/** What the admission process wrote to one family, and a switch that stops it for them. */
import { useMutation, useQueries, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { Label } from '@/components/ui/label';
import { Switch } from '@/components/ui/switch';
import { formatDate } from '@/lib/formatters';
import {
    fetchPersonMessages,
    pausePersonMessages,
    personMessagesKey,
} from '@/routes/audience-manager/onboarding/-services/admission-messages';
import { serverMessage } from '@/routes/audience-manager/onboarding/-services/step-types';

export function PersonMessagesDialog({
    flowIds,
    userId,
    onClose,
}: {
    flowIds: string[];
    userId: string;
    onClose: () => void;
}) {
    const { t } = useTranslation('applications');
    const queryClient = useQueryClient();
    const results = useQueries({
        queries: flowIds.map((flowId) => ({
            queryKey: personMessagesKey(flowId, userId),
            queryFn: () => fetchPersonMessages(flowId, userId),
            staleTime: 0,
            retry: 1,
        })),
    });
    const loading = results.some((r) => r.isLoading);
    const failed = results.some((r) => r.isError);
    const people = results.flatMap((r) => r.data ?? []);
    const messages = people
        .flatMap((p) => p.messages)
        .filter((m) => m.channel !== 'STAFF')
        .sort((a, b) => new Date(b.at).getTime() - new Date(a.at).getTime());
    const on = people.some((p) => !p.paused);

    const pause = useMutation({
        mutationFn: (paused: boolean) =>
            Promise.all(flowIds.map((flowId) => pausePersonMessages(flowId, userId, paused))),
        onError: (error) => toast.error(serverMessage(error, t('failed'))),
        onSettled: () =>
            Promise.all(
                flowIds.map((flowId) =>
                    queryClient.invalidateQueries({ queryKey: personMessagesKey(flowId, userId) })
                )
            ),
    });

    return (
        <MyDialog
            open
            onOpenChange={(open) => !open && onClose()}
            heading={t('messages.title')}
            dialogWidth="w-full max-w-lg"
        >
            <div className="flex flex-col gap-4 p-6">
                {loading ? (
                    <p className="text-body text-neutral-500">{t('loading')}</p>
                ) : failed ? (
                    <div className="flex items-center justify-between gap-2">
                        <p className="text-body text-danger-600">{t('messages.loadFailed')}</p>
                        <MyButton
                            buttonType="secondary"
                            scale="small"
                            onClick={() => results.forEach((r) => r.refetch())}
                        >
                            {t('retry')}
                        </MyButton>
                    </div>
                ) : (
                    <>
                        <div className="flex items-start justify-between gap-4 rounded-lg border border-neutral-200 p-3">
                            <div>
                                <Label htmlFor="family-messages-on">
                                    {t('messages.automatic')}
                                </Label>
                                <p className="text-caption text-neutral-500">
                                    {t('messages.automaticHint')}
                                </p>
                            </div>
                            <Switch
                                id="family-messages-on"
                                checked={on}
                                disabled={pause.isPending}
                                onCheckedChange={(next) => pause.mutate(!next)}
                            />
                        </div>
                        {messages.length === 0 ? (
                            <p className="text-body text-neutral-500">{t('messages.none')}</p>
                        ) : (
                            <ul className="flex flex-col divide-y divide-neutral-100">
                                {messages.map((m, index) => (
                                    <li key={index} className="flex flex-col gap-0.5 py-2">
                                        <span className="text-body text-neutral-900">
                                            {m.title}
                                        </span>
                                        <span className="text-caption text-neutral-500">
                                            {formatDate(m.at)}
                                            {m.channel &&
                                                ` · ${t(`messages.channel.${m.channel}`)}`}
                                            {m.status === 'FAILED' && (
                                                <span className="text-danger-600">
                                                    {' · '}
                                                    {t('messages.notSent')}
                                                </span>
                                            )}
                                        </span>
                                    </li>
                                ))}
                            </ul>
                        )}
                    </>
                )}
            </div>
        </MyDialog>
    );
}
