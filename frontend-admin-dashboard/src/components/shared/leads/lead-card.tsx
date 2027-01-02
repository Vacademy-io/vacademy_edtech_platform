import { useTranslation } from 'react-i18next';
import { Phone, CalendarBlank, NotePencil } from '@phosphor-icons/react';
import { AiMark } from '@/components/design-system/ai-mark';
import { TatStatusBadge } from '@/components/shared/tat-status-badge';
import { CallPickerPopover } from './call-picker-popover';
import { formatDate, formatDateTime } from '@/lib/formatters';
import { cn } from '@/lib/utils';
import type { LeadProfileSummary } from '@/hooks/use-lead-profiles';
import type { LeadCardVM } from './lead-view-model';
import type { LeadActionHandlers } from './lead-actions';
import { LeadStageChip } from './lead-stage-chip';
import { LeadScoreBar } from './lead-score-bar';
import { LeadCounsellor } from './lead-counsellor';
import { LeadActionsMenu } from './lead-actions-menu';

/**
 * LeadCard — the "Deals Pipeline"-style card rendered inside board columns.
 * Pure presentational: no hooks, no fetching. The parent resolves the profile
 * from the cached batch and passes it in.
 */

interface LeadCardProps {
    vm: LeadCardVM;
    profile?: LeadProfileSummary;
    showScore: boolean;
    showOps: boolean;
    actions: LeadActionHandlers;
    /** Optional extra chip in the top row (e.g. the lead's sub-status on a stage column). */
    badge?: React.ReactNode;
}

/** Follow-up due as "5 Oct, 4:30 pm"; the backend sends UTC without a zone marker. */
const dueText = (iso?: string | null) => {
    if (!iso) return null;
    const normalized = /Z$|[+-]\d{2}:?\d{2}$/i.test(iso) ? iso : `${iso.replace(' ', 'T')}Z`;
    const d = new Date(normalized);
    if (Number.isNaN(d.getTime())) return null;
    return formatDateTime(d, { year: undefined });
};

/** "22 Dec 2026, 5:35 pm" is "22 Dec" on a card; the exact time is in the tooltip. */
const dayText = (iso?: string | null) => (iso ? formatDate(iso, { year: undefined }) : '');

/**
 * Board card, read top to bottom as a counsellor does: who it is and how to reach them, where
 * they came from, how good and how late it is, and at the foot who owns it with the quick actions.
 */
export function LeadCard({ vm, profile, showScore, showOps, actions, badge }: LeadCardProps) {
    const { t } = useTranslation('crmPages');
    const callGate = actions.onCallLead && actions.canCall ? actions.canCall(vm) : null;
    const aiGateFn = actions.canAiCall ?? actions.canCall;
    const aiGate = actions.onAiCallLead && aiGateFn ? aiGateFn(vm) : null;
    const due = dueText(vm.followUpDueAt);
    const stop = (e: React.MouseEvent) => e.stopPropagation();
    const quick =
        'inline-flex size-7 items-center justify-center rounded-md text-neutral-600 transition-colors hover:bg-neutral-100 hover:text-neutral-900 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring disabled:cursor-not-allowed disabled:text-neutral-300 disabled:hover:bg-transparent';
    const showTier =
        showOps && (!!profile?.lead_tier || profile?.conversion_status === 'CONVERTED');
    const late = vm.tatOverdue || vm.tatDueSoon || vm.followUpOverdue;
    const came = [vm.audience !== '-' ? vm.audience : '', dayText(vm.submittedIso)].filter(Boolean);
    return (
        <div
            onClick={() => actions.onOpenDetails(vm)}
            className="group cursor-pointer rounded-lg border border-neutral-200 bg-card transition-colors hover:border-neutral-300"
        >
            <div className="space-y-2.5 p-3">
                <div className="flex items-start justify-between gap-2">
                    <div className="min-w-0">
                        <p className="truncate text-body font-semibold text-neutral-900">
                            {vm.name}
                        </p>
                        {vm.phone !== '-' && (
                            <p className="truncate text-body tabular-nums text-neutral-700">
                                {vm.phone}
                            </p>
                        )}
                        {vm.email !== '-' && vm.email !== vm.name && (
                            <p className="truncate text-caption text-neutral-600" title={vm.email}>
                                {vm.email}
                            </p>
                        )}
                    </div>
                    <LeadActionsMenu
                        vm={vm}
                        currentTier={profile?.lead_tier}
                        showOps={showOps}
                        actions={actions}
                        className="-me-1 -mt-1"
                    />
                </div>

                {came.length > 0 && (
                    <p
                        className="truncate text-caption text-neutral-600"
                        title={`${vm.audience} · ${vm.submittedDisplay}`}
                    >
                        {came.join(' · ')}
                    </p>
                )}

                {(showTier || badge || late) && (
                    <div className="flex flex-wrap items-center gap-1">
                        {showTier && (
                            <LeadStageChip
                                tier={profile?.lead_tier}
                                conversionStatus={profile?.conversion_status}
                            />
                        )}
                        {badge}
                        <TatStatusBadge
                            tatOverdue={vm.tatOverdue}
                            tatDueSoon={vm.tatDueSoon}
                            followUpOverdue={vm.followUpOverdue}
                        />
                    </div>
                )}

                {((showScore && profile) || due) && (
                    <div className="flex items-center gap-3">
                        {showScore && profile && (
                            <LeadScoreBar score={profile.best_score} className="min-w-0 flex-1" />
                        )}
                        {due && (
                            <span
                                className={cn(
                                    'flex shrink-0 items-center gap-1 text-caption',
                                    vm.followUpOverdue
                                        ? 'font-medium text-danger-600'
                                        : 'text-neutral-600'
                                )}
                                title={t('leadCard.nextFollowUp')}
                            >
                                <CalendarBlank className="size-3.5" />
                                {due}
                            </span>
                        )}
                    </div>
                )}
            </div>

            <div className="flex min-h-10 items-center justify-between gap-2 border-t border-neutral-100 px-3 py-1.5">
                {showOps && vm.userId ? (
                    <LeadCounsellor
                        counsellorName={profile?.assigned_counselor_name}
                        counsellorId={profile?.assigned_counselor_id}
                        onAssign={
                            actions.onAssignCounsellor
                                ? () => actions.onAssignCounsellor!(vm.userId!, vm.name)
                                : undefined
                        }
                    />
                ) : (
                    <span />
                )}
                <div className="-me-1.5 flex shrink-0 items-center" onClick={stop}>
                    {callGate && (
                        <CallPickerPopover
                            leadUserId={vm.userId}
                            disabled={!callGate.allowed}
                            disabledReason={callGate.reason}
                            onConfirm={(preferredNumberId) =>
                                actions.onCallLead?.(vm, preferredNumberId)
                            }
                            trigger={
                                <button
                                    type="button"
                                    className={quick}
                                    disabled={!callGate.allowed}
                                    aria-label={t('leadCard.callTitle')}
                                    title={
                                        callGate.allowed
                                            ? t('leadCard.callTitle')
                                            : callGate.reason ?? t('leadCard.callTitle')
                                    }
                                    onClick={stop}
                                >
                                    <Phone className="size-4" />
                                </button>
                            }
                        />
                    )}
                    {aiGate && (
                        <button
                            type="button"
                            className={quick}
                            disabled={!aiGate.allowed}
                            aria-label={t('leadCard.aiTitle')}
                            title={
                                aiGate.allowed
                                    ? t('leadCard.aiTitle')
                                    : aiGate.reason ?? t('leadCard.aiTitle')
                            }
                            onClick={(e) => {
                                stop(e);
                                if (aiGate.allowed) actions.onAiCallLead?.(vm);
                            }}
                        >
                            <AiMark className="size-4" />
                        </button>
                    )}
                    {actions.onAddNote && vm.userId && (
                        <button
                            type="button"
                            className={quick}
                            aria-label={t('leadCard.noteTitle')}
                            title={t('leadCard.noteTitle')}
                            onClick={(e) => {
                                stop(e);
                                actions.onAddNote?.(vm.userId!, vm.name, vm.responseId);
                            }}
                        >
                            <NotePencil className="size-4" />
                        </button>
                    )}
                </div>
            </div>
        </div>
    );
}
