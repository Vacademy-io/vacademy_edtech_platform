import { useMemo, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { ArrowRight, Lightbulb, X } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { Checkbox } from '@/components/ui/checkbox';
import {
    createLeadStatusRow,
    fetchLeadStatusGroupSuggestions,
    moveLeadStatus,
    updateLeadStatusRow,
    LEAD_STATUSES_QUERY_KEY,
    type LeadStatus,
    type LeadStatusGroupSuggestion,
} from '@/hooks/use-lead-statuses';
import { DEFAULT_STATUS_COLOR } from '@/hooks/use-lead-settings';
import { CONVERTED_KEY, LOST_KEY, serverMessage } from './editor-model';

const DISMISS_STORAGE_KEY = 'lead-status-group-suggestions-dismissed';

function signatureOf(items: LeadStatusGroupSuggestion[]): string {
    return items
        .map((s) => `${s.stage_label}:${s.children.map((c) => c.id).sort().join(',')}`)
        .sort()
        .join('|');
}

interface GroupSuggestionsBannerProps {
    statuses: LeadStatus[];
    /** Set while the editor has unsaved changes: grouping reloads the list. */
    blockedReason?: string | null;
}

/** "We found statuses that look like sub-statuses": one-click grouping of "Stage - Reason" labels. */
export default function GroupSuggestionsBanner({
    statuses,
    blockedReason,
}: GroupSuggestionsBannerProps) {
    const { t } = useTranslation('settingsLeadStatusesManager');
    const queryClient = useQueryClient();
    const [rename, setRename] = useState(true);
    const [dismissed, setDismissed] = useState<string | null>(() => {
        try {
            return window.localStorage.getItem(DISMISS_STORAGE_KEY);
        } catch {
            return null;
        }
    });

    // Under the lead-statuses prefix so each status refresh re-checks the suggestions.
    const { data } = useQuery({
        queryKey: [...LEAD_STATUSES_QUERY_KEY, 'group-suggestions'],
        queryFn: fetchLeadStatusGroupSuggestions,
        staleTime: 5 * 60 * 1000,
    });
    const items = useMemo(() => (data ?? []).filter((s) => s.children.length > 0), [data]);
    const signature = useMemo(() => signatureOf(items), [items]);
    const byId = useMemo(() => new Map(statuses.map((s) => [s.id, s])), [statuses]);

    // Read-only helper: a failed load just means no banner.
    if (items.length === 0 || dismissed === signature) return null;

    const dismiss = () => {
        try {
            window.localStorage.setItem(DISMISS_STORAGE_KEY, signature);
        } catch {
            /* storage unavailable: dismiss for this session only */
        }
        setDismissed(signature);
    };

    const group = async (s: LeadStatusGroupSuggestion) => {
        let stageId = s.existing_stage_id;
        try {
            if (!stageId) {
                const maxOrder = statuses.reduce((m, x) => Math.max(m, x.display_order ?? 0), 0);
                const created = await createLeadStatusRow({
                    label: s.stage_label,
                    color: DEFAULT_STATUS_COLOR,
                    display_order: maxOrder + 1,
                    is_default: false,
                    show_in_filter: true,
                });
                stageId = created?.id ?? null;
            }
        } catch (error) {
            toast.error(
                serverMessage(error) ??
                    t('suggestions.createStageError', {
                        defaultValue: 'Couldn’t create the stage {{stage}}',
                        stage: s.stage_label,
                    })
            );
            return;
        }
        if (!stageId) {
            toast.error(
                t('suggestions.createStageError', {
                    defaultValue: 'Couldn’t create the stage {{stage}}',
                    stage: s.stage_label,
                })
            );
            return;
        }

        const failures: string[] = [];
        // One at a time: each move re-stamps the row server side, and a failure on one
        // child must not hide the others.
        for (const child of s.children) {
            try {
                const newLabel = child.suggested_label?.trim();
                if (rename && newLabel && newLabel !== child.label) {
                    await updateLeadStatusRow(child.id, { parent_id: stageId, label: newLabel });
                } else {
                    await moveLeadStatus(child.id, stageId);
                }
            } catch (error) {
                failures.push(`${child.label}: ${serverMessage(error) ?? ''}`.replace(/: $/, ''));
            }
        }
        await queryClient.invalidateQueries({ queryKey: LEAD_STATUSES_QUERY_KEY });

        const moved = s.children.length - failures.length;
        if (moved > 0) {
            toast.success(
                t('suggestions.grouped', {
                    defaultValue: 'Grouped {{n}} statuses under {{stage}}',
                    n: moved,
                    stage: s.stage_label,
                })
            );
        }
        if (failures.length > 0) {
            toast.error(
                t('suggestions.groupErrors', {
                    defaultValue: 'Some statuses couldn’t be moved: {{list}}',
                    list: failures.join('; '),
                })
            );
        }
    };

    return (
        <div className="rounded-lg border border-neutral-200 bg-neutral-50 p-4">
            <div className="flex items-start gap-3">
                <Lightbulb className="mt-0.5 size-5 shrink-0 text-neutral-500" />
                <div className="min-w-0 flex-1 space-y-3">
                    <div>
                        <p className="text-sm font-medium text-neutral-800">
                            {t('suggestions.title', {
                                defaultValue: 'We found statuses that look like sub-statuses',
                            })}
                        </p>
                        <p className="mt-0.5 text-xs text-neutral-600">
                            {t('suggestions.subtitle', {
                                defaultValue:
                                    'Group them under a stage so reports roll them up. Leads keep their status and history.',
                            })}
                        </p>
                    </div>

                    <ul className="space-y-2">
                        {items.map((s) => {
                            const stage = s.existing_stage_id ? byId.get(s.existing_stage_id) : null;
                            const closesAs =
                                stage?.status_key === LOST_KEY
                                    ? 'Lost'
                                    : stage?.status_key === CONVERTED_KEY
                                    ? 'Converted'
                                    : null;
                            return (
                                <li
                                    key={`${s.stage_label}-${s.existing_stage_id ?? 'new'}`}
                                    className="flex flex-col gap-2 rounded-md border border-neutral-200 bg-white p-3 sm:flex-row sm:items-start sm:justify-between"
                                >
                                    <div className="min-w-0 space-y-1.5">
                                        <p className="text-sm font-medium text-neutral-800">
                                            {s.stage_label}
                                            {!s.existing_stage_id && (
                                                <span className="ms-2 rounded-full bg-neutral-100 px-2 py-0.5 text-caption font-medium text-neutral-700">
                                                    {t('suggestions.newStage', {
                                                        defaultValue: 'New stage',
                                                    })}
                                                </span>
                                            )}
                                        </p>
                                        <ul className="space-y-0.5">
                                            {s.children.map((c) => (
                                                <li
                                                    key={c.id}
                                                    className="flex flex-wrap items-center gap-1.5 text-xs text-neutral-600"
                                                >
                                                    <span>{c.label}</span>
                                                    {rename &&
                                                        c.suggested_label &&
                                                        c.suggested_label !== c.label && (
                                                            <>
                                                                <ArrowRight className="size-3 text-neutral-400" />
                                                                <span className="font-medium text-neutral-700">
                                                                    {c.suggested_label}
                                                                </span>
                                                            </>
                                                        )}
                                                </li>
                                            ))}
                                        </ul>
                                        {closesAs && (
                                            <p className="text-xs text-warning-700">
                                                {t('suggestions.closesAs', {
                                                    defaultValue:
                                                        'Leads on these statuses will count as {{outcome}}.',
                                                    outcome: stage?.label ?? closesAs,
                                                })}
                                            </p>
                                        )}
                                    </div>
                                    <MyButton
                                        buttonType="secondary"
                                        scale="small"
                                        className="shrink-0"
                                        disable={blockedReason ? true : undefined}
                                        title={blockedReason ?? undefined}
                                        onAsyncClick={() => group(s)}
                                        loadingText={t('suggestions.grouping', {
                                            defaultValue: 'Grouping…',
                                        })}
                                    >
                                        {t('suggestions.groupThese', { defaultValue: 'Group these' })}
                                    </MyButton>
                                </li>
                            );
                        })}
                    </ul>

                    <label className="flex cursor-pointer items-center gap-2 text-xs text-neutral-700">
                        <Checkbox
                            checked={rename}
                            onCheckedChange={(v) => setRename(v === true)}
                        />
                        {t('suggestions.rename', {
                            defaultValue: 'Rename each to its short label',
                        })}
                    </label>
                    {blockedReason && (
                        <p className="text-xs text-muted-foreground">{blockedReason}</p>
                    )}
                </div>
                <MyButton
                    buttonType="text"
                    layoutVariant="icon"
                    scale="small"
                    aria-label={t('suggestions.dismiss', { defaultValue: 'Dismiss' })}
                    onClick={dismiss}
                    className="shrink-0 !text-neutral-400"
                >
                    <X className="size-4" />
                </MyButton>
            </div>
        </div>
    );
}
