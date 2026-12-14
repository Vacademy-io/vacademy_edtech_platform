import { useTranslation } from 'react-i18next';
import {
    ArrowDown,
    ArrowUp,
    DotsThreeVertical,
    Eye,
    EyeSlash,
    ListPlus,
    Star,
    TreeStructure,
    Trash,
    ArrowLineLeft,
    WarningCircle,
} from '@phosphor-icons/react';
import { Input } from '@/components/ui/input';
import { MyButton } from '@/components/design-system/button';
import {
    DropdownMenu,
    DropdownMenuContent,
    DropdownMenuItem,
    DropdownMenuLabel,
    DropdownMenuSeparator,
    DropdownMenuSub,
    DropdownMenuSubContent,
    DropdownMenuSubTrigger,
    DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import { DEFAULT_STATUS_COLOR } from '@/hooks/use-lead-settings';
import { cn } from '@/lib/utils';
import type { EditorRow } from './editor-model';

export interface MoveTarget {
    uid: string;
    label: string;
    color: string;
}

interface StatusRowProps {
    row: EditorRow;
    variant: 'stage' | 'child';
    canMoveUp: boolean;
    canMoveDown: boolean;
    onMoveUp: () => void;
    onMoveDown: () => void;
    onChange: (patch: Partial<EditorRow>) => void;
    onSetDefault: () => void;
    /** Stages this row may be moved under (current stage excluded). */
    moveTargets: MoveTarget[];
    /** Offer "Top level" (sub-statuses only). */
    canMoveToTop: boolean;
    /** Why this row can't be moved at all; the menu shows it instead of targets. */
    moveBlockedReason?: string | null;
    /** Why a saved row's move is on hold (unsaved edits elsewhere). */
    moveOnHoldReason?: string | null;
    onMove: (targetUid: string | null) => void;
    onAddChild?: () => void;
    /** Only for rows that aren't saved yet. */
    onRemove?: () => void;
}

/** One editable status row: a stage, or a sub-status indented under it. */
export default function StatusRow({
    row,
    variant,
    canMoveUp,
    canMoveDown,
    onMoveUp,
    onMoveDown,
    onChange,
    onSetDefault,
    moveTargets,
    canMoveToTop,
    moveBlockedReason,
    moveOnHoldReason,
    onMove,
    onAddChild,
    onRemove,
}: StatusRowProps) {
    const { t } = useTranslation('settingsLeadStatusesManager');
    const isChild = variant === 'child';
    const hidden = row.show_in_filter === false;
    const color = row.color || DEFAULT_STATUS_COLOR;
    const hasMoveOptions = moveTargets.length > 0 || canMoveToTop;
    const warns = !!row.warn_on_change;

    return (
        <div
            className={cn(
                'group flex items-center gap-2 py-2 pe-3 transition-colors hover:bg-neutral-50 sm:gap-3',
                isChild ? 'ps-3' : 'bg-white ps-3'
            )}
        >
            {/* Colour swatch */}
            <label
                className={cn(
                    'relative shrink-0 cursor-pointer rounded-md border border-neutral-200 shadow-sm transition-transform hover:scale-105',
                    isChild ? 'size-5' : 'size-7'
                )}
                // Inline style: arbitrary user-picked status colour.
                style={{ backgroundColor: color }}
                title={t('row.changeColorTitle')}
            >
                <input
                    type="color"
                    value={color}
                    onChange={(e) => onChange({ color: e.target.value })}
                    className="absolute inset-0 size-full cursor-pointer opacity-0"
                    aria-label={t('row.colorAriaLabel', {
                        name: row.label || t('row.statusFallback'),
                    })}
                />
            </label>

            <Input
                placeholder={
                    isChild
                        ? t('row.subNamePlaceholder', {
                              defaultValue: 'Sub-status name (e.g. Fees too high)',
                          })
                        : t('row.namePlaceholder')
                }
                value={row.label}
                onChange={(e) => onChange({ label: e.target.value })}
                className={cn(
                    'min-w-0 flex-1 border-transparent bg-transparent shadow-none focus-visible:border-input focus-visible:bg-white',
                    isChild ? 'h-8 text-sm' : 'h-9 font-medium'
                )}
            />

            {row.is_system && (
                <span
                    className="hidden shrink-0 rounded-full bg-neutral-100 px-2 py-0.5 text-xs font-medium text-neutral-500 sm:inline"
                    title={t('row.systemDefaultTitle')}
                >
                    {t('row.systemDefaultBadge')}
                </span>
            )}
            {!row.id && (
                <span className="hidden shrink-0 rounded-full bg-info-50 px-2 py-0.5 text-xs font-medium text-info-600 sm:inline">
                    {t('row.unsavedBadge', { defaultValue: 'New' })}
                </span>
            )}

            <div className="flex shrink-0 items-center">
                <MyButton
                    buttonType="text"
                    layoutVariant="icon"
                    scale="small"
                    aria-label={t('row.moveUp')}
                    onClick={onMoveUp}
                    disable={!canMoveUp}
                    className="!text-neutral-400"
                >
                    <ArrowUp className="size-4" />
                </MyButton>
                <MyButton
                    buttonType="text"
                    layoutVariant="icon"
                    scale="small"
                    aria-label={t('row.moveDown')}
                    onClick={onMoveDown}
                    disable={!canMoveDown}
                    className="!text-neutral-400"
                >
                    <ArrowDown className="size-4" />
                </MyButton>
            </div>

            <MyButton
                buttonType="text"
                layoutVariant="icon"
                scale="small"
                aria-label={hidden ? t('row.showInFilterAriaLabel') : t('row.hideFromFilterAriaLabel')}
                title={hidden ? t('row.showInFilterTitle') : t('row.hideFromFilterTitle')}
                onClick={() => onChange({ show_in_filter: hidden })}
                className={
                    hidden
                        ? 'shrink-0 !text-neutral-300 hover:!text-primary-500'
                        : 'shrink-0 !text-primary-500'
                }
            >
                {hidden ? <EyeSlash className="size-4" /> : <Eye className="size-4" />}
            </MyButton>

            <MyButton
                buttonType="text"
                layoutVariant="icon"
                scale="small"
                aria-pressed={warns}
                aria-label={
                    warns
                        ? t('row.warnOnChangeOffAriaLabel', {
                              defaultValue: 'Stop asking to confirm moves in or out',
                          })
                        : t('row.warnOnChangeOnAriaLabel', {
                              defaultValue: 'Ask to confirm moves in or out',
                          })
                }
                title={
                    warns
                        ? t('row.warnOnChangeOnTitle', {
                              defaultValue:
                                  'Warning on: counsellors confirm before moving a lead into or out of this status',
                          })
                        : t('row.warnOnChangeOffTitle', {
                              defaultValue:
                                  'Warn counsellors before they move a lead into or out of this status',
                          })
                }
                onClick={() => onChange({ warn_on_change: !warns })}
                className={
                    warns
                        ? 'shrink-0 !text-warning-500'
                        : 'shrink-0 !text-neutral-300 hover:!text-warning-500'
                }
            >
                <WarningCircle className="size-4" weight={warns ? 'fill' : 'regular'} />
            </MyButton>

            <MyButton
                buttonType="text"
                layoutVariant="icon"
                scale="small"
                aria-label={
                    row.is_default ? t('row.defaultStatusAriaLabel') : t('row.setAsDefaultAriaLabel')
                }
                title={
                    row.is_default ? t('row.defaultStatusAriaLabel') : t('row.setAsDefaultAriaLabel')
                }
                onClick={onSetDefault}
                className={
                    row.is_default
                        ? 'shrink-0 !text-warning-500'
                        : 'shrink-0 !text-neutral-300 hover:!text-warning-500'
                }
            >
                <Star className="size-4" weight={row.is_default ? 'fill' : 'regular'} />
            </MyButton>

            {onAddChild && (
                <MyButton
                    buttonType="text"
                    layoutVariant="icon"
                    scale="small"
                    aria-label={t('row.addSubStatus', { defaultValue: 'Add sub-status' })}
                    title={t('row.addSubStatus', { defaultValue: 'Add sub-status' })}
                    onClick={onAddChild}
                    className="shrink-0 !text-neutral-400 hover:!text-primary-500"
                >
                    <ListPlus className="size-4" />
                </MyButton>
            )}

            <DropdownMenu>
                <DropdownMenuTrigger asChild>
                    <MyButton
                        buttonType="text"
                        layoutVariant="icon"
                        scale="small"
                        aria-label={t('row.moreActions', { defaultValue: 'More actions' })}
                        className="shrink-0 !text-neutral-400"
                    >
                        <DotsThreeVertical className="size-4" weight="bold" />
                    </MyButton>
                </DropdownMenuTrigger>
                <DropdownMenuContent align="end" className="w-56">
                    {moveBlockedReason ? (
                        <>
                            <DropdownMenuItem disabled className="gap-2">
                                <TreeStructure className="size-4" />
                                {t('row.moveUnder', { defaultValue: 'Move under…' })}
                            </DropdownMenuItem>
                            <p className="px-2 pb-1.5 text-xs text-muted-foreground">
                                {moveBlockedReason}
                            </p>
                        </>
                    ) : moveOnHoldReason ? (
                        <>
                            <DropdownMenuItem disabled className="gap-2">
                                <TreeStructure className="size-4" />
                                {t('row.moveUnder', { defaultValue: 'Move under…' })}
                            </DropdownMenuItem>
                            <p className="px-2 pb-1.5 text-xs text-muted-foreground">
                                {moveOnHoldReason}
                            </p>
                        </>
                    ) : hasMoveOptions ? (
                        <DropdownMenuSub>
                            <DropdownMenuSubTrigger>
                                <TreeStructure className="size-4" />
                                {t('row.moveUnder', { defaultValue: 'Move under…' })}
                            </DropdownMenuSubTrigger>
                            <DropdownMenuSubContent className="max-h-72 w-56 overflow-y-auto">
                                {canMoveToTop && (
                                    <>
                                        <DropdownMenuItem
                                            className="gap-2"
                                            onSelect={() => onMove(null)}
                                        >
                                            <ArrowLineLeft className="size-4 text-neutral-400" />
                                            {t('row.topLevel', { defaultValue: 'Top level' })}
                                        </DropdownMenuItem>
                                        {moveTargets.length > 0 && <DropdownMenuSeparator />}
                                    </>
                                )}
                                {moveTargets.length > 0 && (
                                    <DropdownMenuLabel className="text-xs font-normal text-muted-foreground">
                                        {t('row.stages', { defaultValue: 'Stages' })}
                                    </DropdownMenuLabel>
                                )}
                                {moveTargets.map((target) => (
                                    <DropdownMenuItem
                                        key={target.uid}
                                        className="gap-2"
                                        onSelect={() => onMove(target.uid)}
                                    >
                                        <span
                                            className="size-2 shrink-0 rounded-full"
                                            // Inline style: arbitrary user-picked status colour.
                                            style={{ backgroundColor: target.color }}
                                        />
                                        <span className="truncate">{target.label}</span>
                                    </DropdownMenuItem>
                                ))}
                            </DropdownMenuSubContent>
                        </DropdownMenuSub>
                    ) : (
                        <DropdownMenuItem disabled className="gap-2">
                            <TreeStructure className="size-4" />
                            {t('row.noStagesToMove', { defaultValue: 'No other stages yet' })}
                        </DropdownMenuItem>
                    )}
                    {onRemove && (
                        <>
                            <DropdownMenuSeparator />
                            <DropdownMenuItem
                                className="gap-2 text-danger-600 focus:text-danger-600"
                                onSelect={onRemove}
                            >
                                <Trash className="size-4" />
                                {t('row.removeUnsaved', { defaultValue: 'Remove' })}
                            </DropdownMenuItem>
                        </>
                    )}
                </DropdownMenuContent>
            </DropdownMenu>
        </div>
    );
}
