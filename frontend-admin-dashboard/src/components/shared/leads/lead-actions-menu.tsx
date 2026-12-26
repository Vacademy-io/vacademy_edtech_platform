import {
    DotsThreeVertical,
    ArrowUpRight,
    Phone,
    Plus,
    UserPlus,
    Flame,
    Tag,
} from '@phosphor-icons/react';
import {
    DropdownMenu,
    DropdownMenuTrigger,
    DropdownMenuContent,
    DropdownMenuItem,
    DropdownMenuSeparator,
    DropdownMenuSub,
    DropdownMenuSubTrigger,
    DropdownMenuSubContent,
} from '@/components/ui/dropdown-menu';
import { cn } from '@/lib/utils';
import type { LeadCardVM } from './lead-view-model';
import type { LeadActionHandlers, LeadStatus } from './lead-actions';
import { useLeadTiers } from '@/hooks/use-lead-tiers';
import { useLeadTerminology } from '@/hooks/use-lead-terminology';
import { useMemo } from 'react';
import { buildStatusTree, useLeadStatuses } from '@/hooks/use-lead-statuses';

/**
 * LeadActionsMenu — the overflow (⋮) menu shared by the list rows and board
 * cards. Items degrade gracefully: tier/note/assign actions only appear when the
 * lead system is on (`showOps`) and the lead has a linked user id.
 */

const STATUSES: { value: LeadStatus; label: string }[] = [
    { value: 'LEAD', label: 'Lead' },
    { value: 'CONVERTED', label: 'Converted' },
    { value: 'LOST', label: 'Lost' },
];

interface LeadActionsMenuProps {
    vm: LeadCardVM;
    currentTier?: string | null;
    currentStatus?: string | null;
    showOps: boolean;
    actions: LeadActionHandlers;
    className?: string;
}

export function LeadActionsMenu({
    vm,
    currentTier,
    currentStatus,
    showOps,
    actions,
    className,
}: LeadActionsMenuProps) {
    const { userId, name } = vm;
    // Tier options come from the institute catalog (custom tiers included).
    const { tiers } = useLeadTiers();
    const terminology = useLeadTerminology();
    // Sub-statuses of Converted / Lost (e.g. loss reasons) appear as a nested pick.
    const { statuses } = useLeadStatuses({ skip: !(showOps && actions.onSetStatus) });
    const tree = useMemo(() => buildStatusTree(statuses), [statuses]);
    const canOps = showOps && !!userId;
    const extra = actions.renderExtraActions?.(vm);

    return (
        <DropdownMenu>
            <DropdownMenuTrigger asChild>
                <button
                    type="button"
                    onClick={(e) => e.stopPropagation()}
                    aria-label="Lead actions"
                    className={cn(
                        'inline-flex size-7 items-center justify-center rounded-md text-neutral-500 hover:bg-neutral-100 hover:text-neutral-700',
                        className
                    )}
                >
                    <DotsThreeVertical className="size-4" />
                </button>
            </DropdownMenuTrigger>
            <DropdownMenuContent align="end" className="w-44">
                <DropdownMenuItem onClick={() => actions.onOpenDetails(vm)}>
                    <ArrowUpRight className="mr-2 size-4" />
                    Open details
                </DropdownMenuItem>

                {canOps &&
                    actions.onCallLead &&
                    actions.canCall &&
                    (() => {
                        const gate = actions.canCall(vm);
                        return (
                            <DropdownMenuItem
                                disabled={!gate.allowed}
                                title={gate.allowed ? undefined : gate.reason}
                                onClick={() => actions.onCallLead!(vm)}
                            >
                                <Phone className="mr-2 size-4" />
                                Call lead
                            </DropdownMenuItem>
                        );
                    })()}
                {canOps && actions.onAddNote && (
                    <DropdownMenuItem
                        onClick={() => actions.onAddNote!(userId!, name, vm.responseId)}
                    >
                        <Plus className="mr-2 size-4" />
                        Add note
                    </DropdownMenuItem>
                )}
                {canOps && actions.onAssignCounsellor && (
                    <DropdownMenuItem onClick={() => actions.onAssignCounsellor!(userId!, name)}>
                        <UserPlus className="mr-2 size-4" />
                        Assign counsellor
                    </DropdownMenuItem>
                )}
                {canOps && actions.onSetStatus && (
                    <DropdownMenuSub>
                        <DropdownMenuSubTrigger>
                            <Tag className="mr-2 size-4" />
                            Set status
                        </DropdownMenuSubTrigger>
                        <DropdownMenuSubContent>
                            {STATUSES.map((s) => {
                                const isCurrent = (currentStatus ?? '').toUpperCase() === s.value;
                                const node = tree.find((n) => n.status.status_key === s.value);
                                const children = node?.children ?? [];
                                // No sub-statuses: the plain item, exactly as before.
                                if (children.length === 0) {
                                    return (
                                        <DropdownMenuItem
                                            key={s.value}
                                            disabled={isCurrent}
                                            onClick={() =>
                                                actions.onSetStatus!(userId!, name, s.value)
                                            }
                                        >
                                            {s.label}
                                            {isCurrent && (
                                                <span className="ml-auto text-xs text-neutral-400">
                                                    Current
                                                </span>
                                            )}
                                        </DropdownMenuItem>
                                    );
                                }
                                // With sub-statuses (e.g. loss reasons): pick the reason here. The
                                // bare stage is offered only when the stage does not require one.
                                return (
                                    <DropdownMenuSub key={s.value}>
                                        <DropdownMenuSubTrigger>{s.label}</DropdownMenuSubTrigger>
                                        <DropdownMenuSubContent>
                                            {!node?.status.require_child && (
                                                <DropdownMenuItem
                                                    disabled={isCurrent}
                                                    onClick={() =>
                                                        actions.onSetStatus!(userId!, name, s.value)
                                                    }
                                                >
                                                    {s.label} (no reason)
                                                </DropdownMenuItem>
                                            )}
                                            {children.map((c) => (
                                                <DropdownMenuItem
                                                    key={c.status_key}
                                                    onClick={() =>
                                                        actions.onSetStatus!(
                                                            userId!,
                                                            name,
                                                            c.status_key
                                                        )
                                                    }
                                                >
                                                    <span
                                                        className="me-2 size-2 shrink-0 rounded-full"
                                                        // User-picked status colour: no token equivalent.
                                                        style={{ backgroundColor: c.color }}
                                                    />
                                                    {c.label}
                                                </DropdownMenuItem>
                                            ))}
                                        </DropdownMenuSubContent>
                                    </DropdownMenuSub>
                                );
                            })}
                        </DropdownMenuSubContent>
                    </DropdownMenuSub>
                )}
                {canOps && actions.onSetTier && (
                    <DropdownMenuSub>
                        <DropdownMenuSubTrigger>
                            <Flame className="mr-2 size-4" />
                            Set {terminology.tier.toLowerCase()}
                        </DropdownMenuSubTrigger>
                        <DropdownMenuSubContent>
                            {tiers.map((t) => (
                                <DropdownMenuItem
                                    key={t.tier_key}
                                    disabled={(currentTier ?? '').toUpperCase() === t.tier_key}
                                    onClick={() => actions.onSetTier!(userId!, name, t.tier_key)}
                                >
                                    <span
                                        className="mr-2 size-2 shrink-0 rounded-full"
                                        style={{ backgroundColor: t.color }}
                                    />
                                    {t.label}
                                    {(currentTier ?? '').toUpperCase() === t.tier_key && (
                                        <span className="ml-auto text-xs text-neutral-400">
                                            Current
                                        </span>
                                    )}
                                </DropdownMenuItem>
                            ))}
                        </DropdownMenuSubContent>
                    </DropdownMenuSub>
                )}

                {extra && (
                    <>
                        <DropdownMenuSeparator />
                        {extra}
                    </>
                )}
            </DropdownMenuContent>
        </DropdownMenu>
    );
}
