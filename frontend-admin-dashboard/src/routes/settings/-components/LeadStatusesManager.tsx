import { useEffect, useMemo, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { MyButton } from '@/components/design-system/button';
import { Skeleton } from '@/components/ui/skeleton';
import { Switch } from '@/components/ui/switch';
import { toast } from 'sonner';
import { Plus } from '@phosphor-icons/react';
import {
    useLeadStatuses,
    saveLeadStatuses,
    LEAD_STATUSES_QUERY_KEY,
} from '@/hooks/use-lead-statuses';
import { DEFAULT_STATUS_COLOR } from '@/hooks/use-lead-settings';
import AdmissionCourseRuleSetting from './AdmissionCourseRuleSetting';
import StatusRow, { type MoveTarget } from './lead-statuses/StatusRow';
import MoveStatusDialog, { type MoveRequest } from './lead-statuses/MoveStatusDialog';
import StarterPacksCard from './lead-statuses/StarterPacksCard';
import GroupSuggestionsBanner from './lead-statuses/GroupSuggestionsBanner';
import {
    draftsFromTree,
    newUid,
    serverMessage,
    treeFromStatuses,
    type EditorNode,
    type EditorRow,
} from './lead-statuses/editor-model';

/**
 * Table-backed Lead Statuses editor, grouped as stages with their sub-statuses (two levels).
 * Label / colour / order / default / filter edits and new rows persist in one Save via
 * saveLeadStatuses (drafts in tree order). Moving a SAVED status between stages goes through a
 * confirm dialog and the move endpoint right away, because it can change lead outcomes.
 */
export default function LeadStatusesManager() {
    const { t } = useTranslation('settingsLeadStatusesManager');
    const queryClient = useQueryClient();
    const { statuses, isLoading } = useLeadStatuses();

    const [tree, setTree] = useState<EditorNode[]>([]);
    const [hasChanges, setHasChanges] = useState(false);
    const [saving, setSaving] = useState(false);
    const [moveRequest, setMoveRequest] = useState<MoveRequest | null>(null);

    useEffect(() => {
        setTree(treeFromStatuses(statuses));
        setHasChanges(false);
    }, [statuses]);

    const statusById = useMemo(() => new Map(statuses.map((s) => [s.id, s])), [statuses]);

    // Server-side actions (moving a saved status, templates, grouping) reload the list, which
    // would drop unsaved edits, so they wait until the editor is clean.
    const onHoldReason = hasChanges
        ? t('onHold', { defaultValue: 'Save or discard your edits first.' })
        : null;

    const mutate = (fn: (prev: EditorNode[]) => EditorNode[]) => {
        setTree(fn);
        setHasChanges(true);
    };

    const updateRow = (uid: string, patch: Partial<EditorRow>) =>
        mutate((prev) =>
            prev.map((n) =>
                n.row.uid === uid
                    ? { ...n, row: { ...n.row, ...patch } }
                    : {
                          ...n,
                          children: n.children.map((c) => (c.uid === uid ? { ...c, ...patch } : c)),
                      }
            )
        );

    const setDefault = (uid: string) =>
        mutate((prev) =>
            prev.map((n) => ({
                row: { ...n.row, is_default: n.row.uid === uid },
                children: n.children.map((c) => ({ ...c, is_default: c.uid === uid })),
            }))
        );

    // Save writes display_order from tree position, so swapping is all a reorder needs.
    // Stages swap among stages (carrying their sub-statuses); sub-statuses stay in their stage.
    const moveStage = (index: number, dir: -1 | 1) =>
        mutate((prev) => {
            const j = index + dir;
            if (j < 0 || j >= prev.length) return prev;
            const next = prev.slice();
            [next[index], next[j]] = [next[j]!, next[index]!];
            return next;
        });

    const moveChild = (stageUid: string, index: number, dir: -1 | 1) =>
        mutate((prev) =>
            prev.map((n) => {
                if (n.row.uid !== stageUid) return n;
                const j = index + dir;
                if (j < 0 || j >= n.children.length) return n;
                const children = n.children.slice();
                [children[index], children[j]] = [children[j]!, children[index]!];
                return { ...n, children };
            })
        );

    const addStage = () =>
        mutate((prev) => [
            ...prev,
            {
                row: {
                    uid: newUid(),
                    label: '',
                    color: DEFAULT_STATUS_COLOR,
                    display_order: 0,
                    is_default: false,
                    show_in_filter: true,
                },
                children: [],
            },
        ]);

    // A new sub-status starts in its stage's colour; the server generates its key.
    const addChild = (stageUid: string) =>
        mutate((prev) =>
            prev.map((n) =>
                n.row.uid === stageUid
                    ? {
                          ...n,
                          children: [
                              ...n.children,
                              {
                                  uid: newUid(),
                                  label: '',
                                  color: n.row.color || DEFAULT_STATUS_COLOR,
                                  display_order: 0,
                                  is_default: false,
                                  show_in_filter: true,
                              },
                          ],
                      }
                    : n
            )
        );

    // Only unsaved rows can be removed; saved statuses are kept so lead history stays meaningful.
    const removeUnsaved = (uid: string) =>
        mutate((prev) =>
            prev
                .filter((n) => n.row.uid !== uid)
                .map((n) => ({ ...n, children: n.children.filter((c) => c.uid !== uid) }))
        );

    /** Local move for a row that isn't saved yet: nothing reaches the server until Save. */
    const moveUnsaved = (uid: string, targetUid: string | null) =>
        mutate((prev) => {
            const moving =
                prev.find((n) => n.row.uid === uid)?.row ??
                prev.flatMap((n) => n.children).find((c) => c.uid === uid);
            if (!moving) return prev;
            const without = prev
                .filter((n) => n.row.uid !== uid)
                .map((n) => ({ ...n, children: n.children.filter((c) => c.uid !== uid) }));
            const row: EditorRow = { ...moving, require_child: false };
            if (targetUid === null) return [...without, { row, children: [] }];
            return without.map((n) =>
                n.row.uid === targetUid ? { ...n, children: [...n.children, row] } : n
            );
        });

    const requestMove = (row: EditorRow, currentStage: EditorRow | null, targetUid: string | null) => {
        if (!row.id) {
            moveUnsaved(row.uid, targetUid);
            return;
        }
        const target = targetUid ? tree.find((n) => n.row.uid === targetUid)?.row : null;
        if (targetUid && (!target || !target.id)) return;
        const fromSaved = currentStage?.id ? statusById.get(currentStage.id) : undefined;
        const toSaved = target?.id ? statusById.get(target.id) : undefined;
        setMoveRequest({
            statusId: row.id,
            statusLabel: statusById.get(row.id)?.label ?? row.label,
            statusColor: row.color || DEFAULT_STATUS_COLOR,
            from: currentStage
                ? {
                      label: fromSaved?.label ?? currentStage.label,
                      status_key: fromSaved?.status_key ?? currentStage.status_key,
                  }
                : null,
            to: target
                ? {
                      id: target.id!,
                      label: toSaved?.label ?? target.label,
                      status_key: toSaved?.status_key ?? target.status_key,
                      color: target.color,
                  }
                : null,
        });
    };

    /**
     * Stages a row can go under: other top-level rows with a name. A saved row can only go under
     * a saved stage (the move is immediate); an unsaved row may also go under a new stage.
     */
    const targetsFor = (row: EditorRow, currentStageUid: string | null): MoveTarget[] =>
        tree
            .filter(
                (n) =>
                    n.row.uid !== row.uid &&
                    n.row.uid !== currentStageUid &&
                    n.row.label.trim() &&
                    (!row.id || !!n.row.id)
            )
            .map((n) => ({
                uid: n.row.uid,
                label: n.row.label,
                color: n.row.color || DEFAULT_STATUS_COLOR,
            }));

    const handleSave = async () => {
        const unnamedParent = tree.find((n) => !n.row.label.trim() && n.children.some((c) => c.label.trim()));
        if (unnamedParent) {
            toast.error(
                t('toasts.unnamedStage', {
                    defaultValue: 'Name every stage that has sub-statuses before saving.',
                })
            );
            return;
        }
        setSaving(true);
        try {
            await saveLeadStatuses(statuses, draftsFromTree(tree));
            await queryClient.invalidateQueries({ queryKey: LEAD_STATUSES_QUERY_KEY });
            toast.success(t('toasts.saveSuccess'));
            setHasChanges(false);
        } catch (error) {
            // Partial saves are possible (rows save in parallel), so reload what the server has.
            await queryClient.invalidateQueries({ queryKey: LEAD_STATUSES_QUERY_KEY });
            toast.error(serverMessage(error) ?? t('toasts.saveError'));
        } finally {
            setSaving(false);
        }
    };

    const discard = () => {
        setTree(treeFromStatuses(statuses));
        setHasChanges(false);
    };

    const namedStages = tree.filter((n) => n.row.label.trim());
    const onlySystem = statuses.every((s) => s.is_system);

    return (
        <Card>
            <CardHeader>
                <CardTitle>{t('title')}</CardTitle>
                <CardDescription>{t('description')}</CardDescription>
                <CardDescription>
                    {t('hierarchyHint', {
                        defaultValue:
                            'Group detailed reasons under a stage, e.g. Lost › Fees too high. Reports roll sub-statuses up into their stage.',
                    })}
                </CardDescription>
            </CardHeader>
            <CardContent className="space-y-4">
                {isLoading ? (
                    <div className="space-y-2" aria-label={t('loading')}>
                        <Skeleton className="h-12 w-full" />
                        <Skeleton className="h-12 w-full" />
                        <Skeleton className="h-12 w-full" />
                    </div>
                ) : (
                    <>
                        <GroupSuggestionsBanner statuses={statuses} blockedReason={onHoldReason} />

                        {/* Live preview: stages, with how many sub-statuses each has */}
                        {namedStages.length > 0 && (
                            <div className="flex flex-wrap items-center gap-2 rounded-lg border border-neutral-200 bg-neutral-50/60 p-3">
                                {namedStages.map((n) => {
                                    const color = n.row.color || DEFAULT_STATUS_COLOR;
                                    const subCount = n.children.filter((c) => c.label.trim()).length;
                                    return (
                                        <span
                                            key={n.row.uid}
                                            className="inline-flex items-center gap-1.5 rounded-full border px-2.5 py-1 text-xs font-medium"
                                            // Inline style: status colour is arbitrary user-picked hex.
                                            style={{
                                                backgroundColor: `${color}14`,
                                                color,
                                                borderColor: `${color}40`,
                                            }}
                                        >
                                            <span
                                                className="size-1.5 rounded-full"
                                                // Inline style: arbitrary user-picked status colour.
                                                style={{ backgroundColor: color }}
                                            />
                                            {n.row.label}
                                            {subCount > 0 && (
                                                <span className="opacity-60">
                                                    {t('preview.subCount', {
                                                        defaultValue: '· {{n}} sub',
                                                        n: subCount,
                                                    })}
                                                </span>
                                            )}
                                            {(n.row.is_default ||
                                                n.children.some((c) => c.is_default)) && (
                                                <span className="opacity-60">
                                                    {t('preview.defaultBadge')}
                                                </span>
                                            )}
                                        </span>
                                    );
                                })}
                            </div>
                        )}

                        {/* Grouped editable rows */}
                        <div className="divide-y divide-neutral-200 overflow-hidden rounded-lg border border-neutral-200">
                            {tree.length === 0 && (
                                <p className="px-4 py-6 text-center text-sm text-muted-foreground">
                                    {t('empty')}
                                </p>
                            )}
                            {tree.map((node, si) => {
                                const stage = node.row;
                                const hasChildren = node.children.length > 0;
                                return (
                                    <div key={stage.uid} className="bg-white">
                                        <StatusRow
                                            row={stage}
                                            variant="stage"
                                            canMoveUp={si > 0}
                                            canMoveDown={si < tree.length - 1}
                                            onMoveUp={() => moveStage(si, -1)}
                                            onMoveDown={() => moveStage(si, 1)}
                                            onChange={(patch) => updateRow(stage.uid, patch)}
                                            onSetDefault={() => setDefault(stage.uid)}
                                            moveTargets={targetsFor(stage, null)}
                                            canMoveToTop={false}
                                            moveBlockedReason={
                                                stage.is_system
                                                    ? t('row.systemCantMove', {
                                                          defaultValue:
                                                              'New, Converted and Lost always stay top-level. You can still add sub-statuses under them.',
                                                      })
                                                    : hasChildren
                                                    ? t('row.hasChildrenCantMove', {
                                                          defaultValue:
                                                              'This stage has sub-statuses, so it can’t go under another stage. Move its sub-statuses out first.',
                                                      })
                                                    : null
                                            }
                                            moveOnHoldReason={stage.id ? onHoldReason : null}
                                            onMove={(target) => requestMove(stage, null, target)}
                                            onAddChild={() => addChild(stage.uid)}
                                            onRemove={
                                                stage.id ? undefined : () => removeUnsaved(stage.uid)
                                            }
                                        />

                                        {hasChildren && (
                                            <div className="pb-2 ps-6 sm:ps-10">
                                                <div className="border-l-2 border-neutral-100">
                                                    {node.children.map((child, ci) => (
                                                        <StatusRow
                                                            key={child.uid}
                                                            row={child}
                                                            variant="child"
                                                            canMoveUp={ci > 0}
                                                            canMoveDown={ci < node.children.length - 1}
                                                            onMoveUp={() => moveChild(stage.uid, ci, -1)}
                                                            onMoveDown={() => moveChild(stage.uid, ci, 1)}
                                                            onChange={(patch) => updateRow(child.uid, patch)}
                                                            onSetDefault={() => setDefault(child.uid)}
                                                            moveTargets={targetsFor(child, stage.uid)}
                                                            canMoveToTop
                                                            moveOnHoldReason={child.id ? onHoldReason : null}
                                                            onMove={(target) =>
                                                                requestMove(child, stage, target)
                                                            }
                                                            onRemove={
                                                                child.id
                                                                    ? undefined
                                                                    : () => removeUnsaved(child.uid)
                                                            }
                                                        />
                                                    ))}
                                                </div>
                                                <div className="flex flex-wrap items-center justify-between gap-3 pe-3 pt-2">
                                                    <MyButton
                                                        buttonType="text"
                                                        scale="small"
                                                        onClick={() => addChild(stage.uid)}
                                                    >
                                                        <span className="flex items-center gap-1.5">
                                                            <Plus className="size-3.5" />
                                                            {t('row.addSubStatus', {
                                                                defaultValue: 'Add sub-status',
                                                            })}
                                                        </span>
                                                    </MyButton>
                                                    <label className="flex cursor-pointer items-center gap-2 text-xs text-neutral-600">
                                                        <Switch
                                                            checked={!!stage.require_child}
                                                            onCheckedChange={(v) =>
                                                                updateRow(stage.uid, { require_child: v })
                                                            }
                                                        />
                                                        <span
                                                            title={t('row.requireChildHint', {
                                                                defaultValue:
                                                                    'Counsellors must pick a sub-status. Automations can still set the stage itself.',
                                                            })}
                                                        >
                                                            {t('row.requireChild', {
                                                                defaultValue: 'Require a sub-status',
                                                            })}
                                                        </span>
                                                    </label>
                                                </div>
                                            </div>
                                        )}
                                    </div>
                                );
                            })}
                        </div>

                        <MyButton buttonType="secondary" onClick={addStage} className="w-full border-dashed">
                            <span className="flex items-center gap-2">
                                <Plus className="size-4" />
                                {t('addStatus')}
                            </span>
                        </MyButton>

                        <div className="flex flex-col gap-3 border-t border-neutral-200 pt-3 sm:flex-row sm:items-center sm:justify-between">
                            <span className="text-xs text-muted-foreground">{t('footer.hint')}</span>
                            <div className="flex items-center justify-end gap-2">
                                {hasChanges && (
                                    <MyButton
                                        buttonType="text"
                                        scale="medium"
                                        onClick={discard}
                                        disable={saving ? true : undefined}
                                    >
                                        {t('footer.discard', { defaultValue: 'Discard' })}
                                    </MyButton>
                                )}
                                <MyButton
                                    buttonType="primary"
                                    scale="medium"
                                    onClick={handleSave}
                                    disable={saving || !hasChanges}
                                >
                                    {saving ? t('footer.saving') : t('footer.save')}
                                </MyButton>
                            </div>
                        </div>

                        <StarterPacksCard defaultOpen={onlySystem} blockedReason={onHoldReason} />

                        <AdmissionCourseRuleSetting
                            statusLabel={
                                statuses.find((s) => s.status_key === 'CONVERTED')?.label ??
                                t('admissionRule.convertedFallback')
                            }
                        />
                    </>
                )}
                {/* Confirms "Move under…" for a saved status; opens when requestMove sets a request. */}
                <MoveStatusDialog request={moveRequest} onClose={() => setMoveRequest(null)} />
            </CardContent>
        </Card>
    );
}
