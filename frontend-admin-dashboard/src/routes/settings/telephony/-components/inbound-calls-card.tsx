import { useEffect, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { PhoneIncoming, WarningCircle } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import {
    fetchTelephonyConfig,
    fetchTelephonyProviders,
    upsertTelephonyConfig,
} from '../-services/telephony-admin';

/**
 * Inbound call routing for human counsellors. Always shown, whatever the provider:
 * when a lead calls back, Vacademy rings the counsellor who last called them and,
 * if nobody picks up, forwards the call to the fallback number set here.
 *
 * That routing only runs on providers that call our routing URL while the phone
 * rings (`SYNC_INBOUND_APPLET`, e.g. Exotel and Plivo). On any other provider
 * (e.g. Airtel IQ) the card still shows, but saving is refused with an
 * explanation, here and again by the backend.
 */
export function InboundCallsCard() {
    const instituteId = getCurrentInstituteId() ?? '';
    const queryClient = useQueryClient();

    const configQuery = useQuery({
        queryKey: ['telephony-config', instituteId],
        queryFn: () => fetchTelephonyConfig(instituteId),
        enabled: !!instituteId,
    });
    const providersQuery = useQuery({
        queryKey: ['telephony-providers'],
        queryFn: fetchTelephonyProviders,
    });

    const cfg = configQuery.data;
    const providerType = cfg?.providerType ?? '';
    const provider = providersQuery.data?.find((p) => p.providerType === providerType);
    const providerName = provider?.displayName || providerType;
    const supportsInbound = !!provider?.capabilities?.includes('SYNC_INBOUND_APPLET');
    const canSave = !!providerType && supportsInbound;

    const [fallbackNumber, setFallbackNumber] = useState('');
    useEffect(() => {
        setFallbackNumber(cfg?.inboundVoicemailNumber ?? '');
    }, [cfg]);

    const unsupportedMessage = providerType
        ? `${providerName} does not support inbound call routing in Vacademy. Set up who answers incoming calls in your provider's own portal.`
        : 'Save a calling provider in the Provider tab first.';

    const saveMutation = useMutation({
        mutationFn: () =>
            upsertTelephonyConfig(instituteId, {
                providerType,
                inboundVoicemailNumber: fallbackNumber.trim(),
            }),
        onSuccess: () => {
            toast.success('Inbound settings saved');
            queryClient.invalidateQueries({ queryKey: ['telephony-config', instituteId] });
        },
        onError: (err) => {
            const data = (err as { response?: { data?: { ex?: string; message?: string } } })
                ?.response?.data;
            toast.error(data?.ex || data?.message || 'Failed to save inbound settings');
        },
    });

    const onSave = () => {
        if (!canSave) {
            toast.error(unsupportedMessage);
            return;
        }
        saveMutation.mutate();
    };

    const isLoading = configQuery.isLoading || providersQuery.isLoading;
    const loadFailed = configQuery.isError || providersQuery.isError;

    return (
        <div className="rounded-lg border border-neutral-200 bg-white p-5">
            <div className="mb-4 flex items-center gap-2">
                <PhoneIncoming className="size-5 text-primary-600" />
                <div>
                    <h2 className="text-base font-semibold text-neutral-900">Inbound calls</h2>
                    <p className="text-sm text-neutral-500">
                        When a lead calls back, we ring the counsellor who last called them. If
                        nobody is available, the call goes to the fallback number below.
                    </p>
                </div>
            </div>

            {isLoading ? (
                <p className="text-sm text-neutral-500">Loading…</p>
            ) : loadFailed ? (
                <p className="text-sm text-danger-600">
                    Could not load calling settings. Refresh the page to try again.
                </p>
            ) : (
                <div className="flex flex-col gap-4">
                    {!canSave && (
                        <div className="flex items-start gap-2 rounded-md border border-warning-200 bg-warning-50 p-3 text-sm text-warning-700">
                            <WarningCircle className="mt-0.5 size-4 shrink-0" />
                            <span>{unsupportedMessage}</span>
                        </div>
                    )}

                    <div className="space-y-1.5">
                        <MyInput
                            label="Voicemail / fallback number"
                            inputType="tel"
                            inputPlaceholder="+91xxxxxxxxxx"
                            input={fallbackNumber}
                            onChangeFunction={(e) => setFallbackNumber(e.target.value)}
                            size="large"
                        />
                        <p className="text-xs text-neutral-500">
                            Leave blank to remove it. Calls nobody answers then show up as missed
                            calls on the lead&apos;s timeline.
                        </p>
                    </div>

                    <div className="flex justify-end">
                        <MyButton
                            buttonType="primary"
                            scale="medium"
                            onClick={onSave}
                            disable={saveMutation.isPending}
                        >
                            {saveMutation.isPending ? 'Saving…' : 'Save'}
                        </MyButton>
                    </div>
                </div>
            )}
        </div>
    );
}
