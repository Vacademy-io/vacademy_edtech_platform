import { useEffect, useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { MyDialog } from '@/components/design-system/dialog';
import { MyButton } from '@/components/design-system/button';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Badge } from '@/components/ui/badge';
import { Info } from '@phosphor-icons/react';
import type {
    DripCondition,
    DripConditionBehavior,
    DripConditionContentLevel,
    DripScheduleDefaults,
} from '@/types/course-settings';
import { DEFAULT_DRIP_SCHEDULE } from '@/types/course-settings';
import {
    applyDripSchedule,
    buildDripSchedule,
    clearDripSchedule,
    getLevelDisplayName,
    previewDripSchedule,
    type DripScheduleItem,
} from '@/utils/drip-conditions';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';

export interface DripScheduleDialogProps {
    open: boolean;
    onClose: () => void;
    /**
     * Content available to schedule, in course order, per level. Levels with no
     * items are not offered.
     */
    itemsByLevel: Partial<Record<DripConditionContentLevel, DripScheduleItem[]>>;
    dripConditions: DripCondition[];
    onSave: (updatedConditions: DripCondition[]) => Promise<void>;
    /** Institute-wide starting point for the form (Settings → Course). */
    defaults?: DripScheduleDefaults;
    dripEnabled?: boolean;
}

/**
 * Lay a day-wise release schedule over a whole course in one pass.
 *
 * This is the bulk answer to "30-day course, one chapter a day": picking a
 * level and an interval writes one day-wise rule per item, counted from each
 * learner's own enrollment, so the schedule works for someone who joins today
 * and someone who joins in March alike.
 */
export function DripScheduleDialog({
    open,
    onClose,
    itemsByLevel,
    dripConditions,
    onSave,
    defaults = DEFAULT_DRIP_SCHEDULE,
    dripEnabled = true,
}: DripScheduleDialogProps) {
    const { t } = useTranslation('studyLibraryDripScheduleDialog');
    const availableLevels = useMemo(
        () =>
            (['subject', 'module', 'chapter', 'slide'] as DripConditionContentLevel[]).filter(
                (level) => (itemsByLevel[level]?.length ?? 0) > 0
            ),
        [itemsByLevel]
    );

    const [level, setLevel] = useState<DripConditionContentLevel>(defaults.level);
    const [startDay, setStartDay] = useState(defaults.startDay);
    const [intervalDays, setIntervalDays] = useState(defaults.intervalDays);
    const [behavior, setBehavior] = useState<DripConditionBehavior>(defaults.behavior);
    const [anchor, setAnchor] = useState(defaults.anchor);
    const [unlockTime, setUnlockTime] = useState(defaults.unlockTime);
    const [saving, setSaving] = useState(false);

    // Reset to the institute's defaults each time the dialog opens, falling back
    // to a level that actually has content in this course.
    useEffect(() => {
        if (!open) return;
        setLevel(
            availableLevels.includes(defaults.level)
                ? defaults.level
                : (availableLevels[0] ?? 'chapter')
        );
        setStartDay(defaults.startDay);
        setIntervalDays(defaults.intervalDays);
        setBehavior(defaults.behavior);
        setAnchor(defaults.anchor);
        setUnlockTime(defaults.unlockTime);
    }, [open, defaults, availableLevels]);

    const items = itemsByLevel[level] ?? [];
    const preview = useMemo(
        () => previewDripSchedule(items, { startDay, intervalDays }),
        [items, startDay, intervalDays]
    );
    const lastDay = preview.length > 0 ? preview[preview.length - 1]!.day : 0;

    const existingCount = useMemo(
        () =>
            dripConditions.filter(
                (c) => c.level === level && items.some((item) => item.id === c.level_id)
            ).length,
        [dripConditions, level, items]
    );

    const currentOptions: DripScheduleDefaults = {
        level,
        startDay,
        intervalDays,
        behavior,
        anchor,
        unlockTime,
    };

    const handleApply = async () => {
        try {
            setSaving(true);
            const generated = buildDripSchedule(items, level, currentOptions);
            await onSave(applyDripSchedule(dripConditions, level, generated));
            onClose();
        } finally {
            setSaving(false);
        }
    };

    const handleClear = async () => {
        // Deletes every rule at this level in one action and opens the whole
        // course — too far-reaching to do on a single stray click.
        if (
            !window.confirm(
                t('clearConfirm', {
                    count: existingCount,
                    level: getLevelDisplayName(level).toLowerCase(),
                })
            )
        ) {
            return;
        }
        try {
            setSaving(true);
            await onSave(
                clearDripSchedule(
                    dripConditions,
                    level,
                    items.map((item) => item.id)
                )
            );
            onClose();
        } finally {
            setSaving(false);
        }
    };

    return (
        <MyDialog open={open} onOpenChange={onClose} heading={t('heading')}>
            <div className="space-y-4">
                {!dripEnabled && (
                    <Alert className="border-amber-200 bg-amber-50">
                        <Info className="size-4 text-amber-600" />
                        <AlertDescription className="text-sm text-amber-900">
                            {t('alerts.dripDisabled')}
                        </AlertDescription>
                    </Alert>
                )}

                {availableLevels.length === 0 ? (
                    <div className="text-center px-4 py-8 text-body text-neutral-600">
                        {t('emptyState')}
                    </div>
                ) : (
                    <>
                        <div className="grid gap-3 sm:grid-cols-2">
                            <div className="space-y-1">
                                <Label>{t('form.releaseOne')}</Label>
                                <Select
                                    value={level}
                                    onValueChange={(v) =>
                                        setLevel(v as DripConditionContentLevel)
                                    }
                                >
                                    <SelectTrigger aria-label={t('form.releaseOne')}>
                                        <SelectValue />
                                    </SelectTrigger>
                                    <SelectContent>
                                        {availableLevels.map((option) => (
                                            <SelectItem key={option} value={option}>
                                                {getLevelDisplayName(option)} (
                                                {itemsByLevel[option]?.length ?? 0})
                                            </SelectItem>
                                        ))}
                                    </SelectContent>
                                </Select>
                            </div>
                            <div className="space-y-1">
                                <Label>{t('form.everyDays')}</Label>
                                <Input aria-label={t('form.everyDays')}
                                    type="number"
                                    min={1}
                                    value={intervalDays}
                                    onChange={(e) =>
                                        setIntervalDays(
                                            Math.max(1, parseInt(e.target.value, 10) || 1)
                                        )
                                    }
                                />
                            </div>
                            <div className="space-y-1">
                                <Label>{t('form.firstOneOpensOnDay')}</Label>
                                <Input aria-label={t('form.firstOneOpensOnDay')}
                                    type="number"
                                    min={1}
                                    value={startDay}
                                    onChange={(e) =>
                                        setStartDay(Math.max(1, parseInt(e.target.value, 10) || 1))
                                    }
                                />
                            </div>
                            <div className="space-y-1">
                                <Label>{t('form.countedFrom')}</Label>
                                <Select
                                    value={anchor}
                                    onValueChange={(v) =>
                                        setAnchor(v as DripScheduleDefaults['anchor'])
                                    }
                                >
                                    <SelectTrigger aria-label={t('form.countedFrom')}>
                                        <SelectValue />
                                    </SelectTrigger>
                                    <SelectContent>
                                        <SelectItem value="enrollment">
                                            {t('form.anchorEnrollment')}
                                        </SelectItem>
                                        <SelectItem value="session_start">
                                            {t('form.anchorSessionStart')}
                                        </SelectItem>
                                    </SelectContent>
                                </Select>
                            </div>
                            <div className="space-y-1">
                                <Label>{t('form.opensAt')}</Label>
                                <Input aria-label={t('form.opensAt')}
                                    type="time"
                                    value={unlockTime}
                                    onChange={(e) => setUnlockTime(e.target.value || '00:00')}
                                />
                            </div>
                            <div className="space-y-1">
                                <Label>{t('form.untilThen')}</Label>
                                <Select
                                    value={behavior}
                                    onValueChange={(v) => setBehavior(v as DripConditionBehavior)}
                                >
                                    <SelectTrigger aria-label={t('form.untilThen')}>
                                        <SelectValue />
                                    </SelectTrigger>
                                    <SelectContent>
                                        <SelectItem value="lock">{t('form.showLocked')}</SelectItem>
                                        <SelectItem value="hide">{t('form.hideCompletely')}</SelectItem>
                                    </SelectContent>
                                </Select>
                            </div>
                        </div>

                        <Alert className="border-neutral-200 bg-neutral-50">
                            <Info className="size-4 text-neutral-500" />
                            <AlertDescription className="text-sm text-neutral-700">
                                {t('preview.summary', {
                                    count: lastDay,
                                    items: `${preview.length} ${getLevelDisplayName(level).toLowerCase()}${preview.length === 1 ? '' : 's'}`,
                                })}
                                {existingCount > 0 && (
                                    <span className="block text-xs">
                                        {t('preview.existingRules', { count: existingCount })}
                                    </span>
                                )}
                            </AlertDescription>
                        </Alert>

                        <div className="max-h-64 overflow-y-auto rounded-xl border border-neutral-200">
                            <Table bare>
                                <TableHeader className="bg-neutral-50 shadow-baseline sticky top-0">
                                    <TableRow>
                                        <TableHead className="w-24">{t('table.day')}</TableHead>
                                        <TableHead>
                                            {getLevelDisplayName(level)}
                                        </TableHead>
                                    </TableRow>
                                </TableHeader>
                                <TableBody>
                                    {preview.map((entry) => (
                                        <TableRow key={entry.id}>
                                            <TableCell>
                                                <Badge variant="outline">
                                                    {t('table.dayLabel', { day: entry.day })}
                                                </Badge>
                                            </TableCell>
                                            <TableCell>
                                                {entry.name}
                                            </TableCell>
                                        </TableRow>
                                    ))}
                                </TableBody>
                            </Table>
                        </div>

                        <div className="flex items-center justify-between border-t pt-4">
                            <MyButton
                                buttonType="secondary"
                                scale="small"
                                onClick={handleClear}
                                disabled={saving || existingCount === 0}
                            >
                                {t('actions.clearSchedule')}
                            </MyButton>
                            <div className="flex gap-2">
                                <MyButton
                                    buttonType="secondary"
                                    onClick={onClose}
                                    disabled={saving}
                                >
                                    {t('actions.cancel')}
                                </MyButton>
                                <MyButton
                                    onClick={handleApply}
                                    disabled={saving || preview.length === 0}
                                >
                                    {saving ? t('actions.saving') : t('actions.applySchedule')}
                                </MyButton>
                            </div>
                        </div>
                    </>
                )}
            </div>
        </MyDialog>
    );
}
