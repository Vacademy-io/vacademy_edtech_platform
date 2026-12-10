import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { ArrowRight, Info, Users, Warning } from '@phosphor-icons/react';
import { MyDialog } from '@/components/design-system/dialog';
import { MyButton } from '@/components/design-system/button';
import { Skeleton } from '@/components/ui/skeleton';
import {
    fetchLeadStatusUsage,
    moveLeadStatus,
    LEAD_STATUSES_QUERY_KEY,
} from '@/hooks/use-lead-statuses';
import { CONVERTED_KEY, LOST_KEY, NEW_KEY, serverMessage } from './editor-model';

export interface MoveRequest {
    statusId: string;
    statusLabel: string;
    statusColor: string;
    /** Current stage, or null when the status is top-level. */
    from: { label: string; status_key?: string } | null;
    /** Target stage, or null to move to top level. */
    to: { id: string; label: string; status_key?: string; color: string } | null;
}

interface MoveStatusDialogProps {
    request: MoveRequest | null;
    onClose: () => void;
}

function Chip({ label, color }: { label: string; color?: string }) {
    if (!color) {
        return (
            <span className="inline-flex items-center rounded-full border border-neutral-200 bg-neutral-50 px-2.5 py-1 text-xs font-medium text-neutral-600">
                {label}
            </span>
        );
    }
    return (
        <span
            className="inline-flex max-w-full items-center gap-1.5 truncate rounded-full border px-2.5 py-1 text-xs font-medium"
            // Inline style: status colour is arbitrary user-picked hex.
            style={{ backgroundColor: `${color}14`, color, borderColor: `${color}40` }}
        >
            <span
                className="size-1.5 shrink-0 rounded-full"
                // Inline style: arbitrary user-picked status colour.
                style={{ backgroundColor: color }}
            />
            {label}
        </span>
    );
}

/**
 * Confirms moving a SAVED status under another stage (or to top level). Fetches the live lead
 * count and spells out what the move does to outcomes before calling the move endpoint.
 */
export default function MoveStatusDialog({ request, onClose }: MoveStatusDialogProps) {
    const { t, i18n } = useTranslation('settingsLeadStatusesManager');
    const queryClient = useQueryClient();
    const open = !!request;

    const usage = useQuery({
        queryKey: ['lead-status-usage', request?.statusId],
        queryFn: () => fetchLeadStatusUsage(request!.statusId),
        enabled: open,
        staleTime: 0,
        gcTime: 0,
    });

    if (!request) return null;

    const count = usage.data?.lead_count ?? 0;
    const fromKey = request.from?.status_key;
    const toKey = request.to?.status_key;
    const intoLost = toKey === LOST_KEY && fromKey !== LOST_KEY;
    const intoConverted = toKey === CONVERTED_KEY && fromKey !== CONVERTED_KEY;
    const intoNew = toKey === NEW_KEY && fromKey !== NEW_KEY;
    const outOfLost = fromKey === LOST_KEY && toKey !== LOST_KEY;
    const outOfConverted = fromKey === CONVERTED_KEY && toKey !== CONVERTED_KEY;
    const topLevel = t('row.topLevel', { defaultValue: 'Top level' });

    const confirm = async () => {
        try {
            await moveLeadStatus(request.statusId, request.to?.id ?? null);
            await queryClient.invalidateQueries({ queryKey: LEAD_STATUSES_QUERY_KEY });
            toast.success(
                request.to
                    ? t('move.success', {
                          defaultValue: '“{{status}}” moved under {{stage}}',
                          status: request.statusLabel,
                          stage: request.to.label,
                      })
                    : t('move.successTop', {
                          defaultValue: '“{{status}}” is now a top-level status',
                          status: request.statusLabel,
                      })
            );
            onClose();
        } catch (error) {
            toast.error(
                serverMessage(error) ??
                    t('move.error', { defaultValue: 'Couldn’t move this status' })
            );
        }
    };

    const leadsPhrase =
        count === 0 || usage.isError
            ? t('move.anyLeads', { defaultValue: 'leads' })
            : count === 1
            ? t('move.oneLead', { defaultValue: '1 lead' })
            : t('move.manyLeads', { defaultValue: '{{n}} leads', n: count.toLocaleString(i18n.language) });

    return (
        <MyDialog
            heading={t('move.heading', { defaultValue: 'Move status' })}
            open={open}
            onOpenChange={(next) => !next && onClose()}
            dialogWidth="max-w-lg"
            footer={
                <>
                    <MyButton buttonType="secondary" scale="medium" onClick={onClose}>
                        {t('move.cancel', { defaultValue: 'Cancel' })}
                    </MyButton>
                    <MyButton
                        buttonType="primary"
                        scale="medium"
                        onAsyncClick={confirm}
                        loadingText={t('move.moving', { defaultValue: 'Moving…' })}
                        disable={usage.isLoading ? true : undefined}
                    >
                        {t('move.confirm', { defaultValue: 'Move status' })}
                    </MyButton>
                </>
            }
        >
            <div className="space-y-4">
                {/* From → to */}
                <div className="flex flex-wrap items-center gap-2 rounded-lg border border-neutral-200 bg-neutral-50 p-3">
                    <Chip label={request.statusLabel} color={request.statusColor} />
                    <span className="text-xs text-muted-foreground">
                        {t('move.from', { defaultValue: 'from' })}
                    </span>
                    <span className="text-sm font-medium text-neutral-700">
                        {request.from?.label ?? topLevel}
                    </span>
                    <ArrowRight className="size-4 text-neutral-400" />
                    <span className="text-sm font-medium text-neutral-700">
                        {request.to?.label ?? topLevel}
                    </span>
                </div>

                {/* Live usage */}
                <div className="flex items-center gap-2 text-sm text-neutral-700">
                    <Users className="size-4 shrink-0 text-neutral-400" />
                    {usage.isLoading ? (
                        <Skeleton className="h-4 w-48" />
                    ) : usage.isError ? (
                        <span className="text-muted-foreground">
                            {t('move.usageError', {
                                defaultValue: 'Couldn’t count the leads on this status.',
                            })}
                        </span>
                    ) : count === 0 ? (
                        <span>
                            {t('move.usageNone', {
                                defaultValue: 'No leads are on this status right now.',
                            })}
                        </span>
                    ) : count === 1 ? (
                        <span>
                            {t('move.usageOne', {
                                defaultValue: '1 lead is on this status right now.',
                            })}
                        </span>
                    ) : (
                        <span>
                            {t('move.usageSome', {
                                defaultValue: '{{leads}} are on this status right now.',
                                leads: leadsPhrase,
                            })}
                        </span>
                    )}
                </div>

                <ul className="space-y-2 text-sm text-neutral-600">
                    <li className="flex gap-2">
                        <Info className="mt-0.5 size-4 shrink-0 text-info-500" />
                        <span>
                            {t('move.noLeadChange', {
                                defaultValue:
                                    'No lead is changed. Leads keep this status and their history, and no workflows, notifications or timeline entries run.',
                            })}
                        </span>
                    </li>
                    <li className="flex gap-2">
                        <Info className="mt-0.5 size-4 shrink-0 text-info-500" />
                        <span>
                            {request.to
                                ? t('move.reportsRegroup', {
                                      defaultValue:
                                          'Reports regroup right away, including past data: this status rolls up into {{stage}}.',
                                      stage: request.to.label,
                                  })
                                : t('move.reportsRegroupTop', {
                                      defaultValue:
                                          'Reports regroup right away, including past data: this status is reported as its own stage.',
                                  })}
                        </span>
                    </li>
                </ul>

                {(intoNew || intoLost || intoConverted || outOfLost || outOfConverted) && (
                    <div className="space-y-2 rounded-lg border border-warning-200 bg-warning-50 p-3 text-sm text-warning-700">
                        <div className="flex items-center gap-2 font-medium">
                            <Warning className="size-4 shrink-0" weight="fill" />
                            {t('move.outcomeHeading', { defaultValue: 'This changes outcomes' })}
                        </div>
                        {intoNew && (
                            <p>
                                {t('move.intoNew', {
                                    defaultValue:
                                        'The {{leads}} on this status will count as New again: open and not yet worked in the sales dashboard and revenue forecast.',
                                    leads: leadsPhrase,
                                })}
                            </p>
                        )}
                        {intoLost && (
                            <p>
                                {t('move.intoLost', {
                                    defaultValue:
                                        'The {{leads}} on this status will count as Lost: closed and off the follow-up SLA.',
                                    leads: leadsPhrase,
                                })}
                            </p>
                        )}
                        {intoConverted && (
                            <p>
                                {t('move.intoConverted', {
                                    defaultValue:
                                        'The {{leads}} on this status will count as Converted: closed, off the follow-up SLA, hidden from the default leads list and counted in conversions.',
                                    leads: leadsPhrase,
                                })}
                            </p>
                        )}
                        {outOfLost && (
                            <p>
                                {t('move.outOfLost', {
                                    defaultValue:
                                        'The {{leads}} on this status will no longer count as Lost.',
                                    leads: leadsPhrase,
                                })}
                            </p>
                        )}
                        {outOfConverted && (
                            <p>
                                {t('move.outOfConverted', {
                                    defaultValue:
                                        'Leads already counted as converted stay converted until their next status change.',
                                })}
                            </p>
                        )}
                    </div>
                )}
            </div>
        </MyDialog>
    );
}
