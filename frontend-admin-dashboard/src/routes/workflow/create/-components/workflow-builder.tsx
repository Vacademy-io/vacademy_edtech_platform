import { useCallback, useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import ReactFlow, {
    Background,
    Controls,
    MiniMap,
    ReactFlowProvider,
} from 'reactflow';
import 'reactflow/dist/style.css';
import { useNavigate } from '@tanstack/react-router';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import {
    ArrowLeft,
    ArrowRight,
    CalendarBlank,
    CaretDown,
    CaretUp,
    CheckCircle,
    FloppyDisk,
    GearSix,
    Lightning,
    PencilSimple,
    Play,
} from '@phosphor-icons/react';
import { AiMark } from '@/components/design-system/ai-mark';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { useInstituteQuery } from '@/services/student-list-section/getInstituteDetails';
import { useSuspenseQuery, useQueryClient } from '@tanstack/react-query';
import { createWorkflow, updateWorkflow, testRunWorkflow, validateWorkflow, getTriggerEventsCatalogQuery } from '@/services/workflow-service';
import { WorkflowBuilderDTO } from '@/types/workflow/workflow-types';
import { getUserId } from '@/utils/userDetails';
import { cn } from '@/lib/utils';
import { useWorkflowBuilderStore } from '../-stores/workflow-builder-store';
import { WorkflowCustomNode } from './workflow-custom-node';
import { NodePalette } from './node-palette';
import { NodeConfigPanel } from './node-config-panel';
import { TemplateGallery } from './template-gallery';
import { NodeSuggestions } from './node-suggestions';
import { WorkflowWizard } from './workflow-wizard';
import { AiDraftPanel } from './ai-draft-panel';
import { EventEntityPicker, useEntityLabels } from './event-entity-picker';
import { UseCaseWizardStep } from './use-case-wizard-step';
import { Segmented } from '@/components/design-system/segmented';
import { MyButton } from '@/components/design-system/button';
import { PageHeader } from '@/components/design-system/page-header';
import { Steps } from '@/components/design-system/steps';
import { ChoiceCard } from '@/components/design-system/choice-card';
import { actionName } from '@/lib/action-names';

const nodeTypes = { workflowNode: WorkflowCustomNode };

/** Convert datetime-local value (2026-04-24T16:24) to Instant-compatible string (2026-04-24T16:24:00Z) */
function normalizeToInstant(val: string): string {
    if (!val) return val;
    // datetime-local gives "2026-04-24T16:24", add seconds if missing
    let normalized = val;
    if (normalized.length === 16) normalized += ':00';        // add :00 seconds
    if (!normalized.endsWith('Z') && !normalized.includes('+')) normalized += 'Z'; // add UTC marker
    return normalized;
}

// ─── Grouped trigger events for cleaner display ───
function groupCatalogByCategory(
    items: Array<{ key: string; label: string; category: string; event_applied_type?: string }>,
    t: TFunction
) {
    const groups: Record<string, typeof items> = {};
    items.forEach((item) => {
        const cat = item.category || t('setup.step3.generalCategory');
        if (!groups[cat]) groups[cat] = [];
        groups[cat]!.push(item);
    });
    return groups;
}

// ═══════════════════════════════════════════════════
// SCHEDULE PICKER — Human-readable frequency picker
// ═══════════════════════════════════════════════════

type ScheduleFrequency = 'DAILY' | 'WEEKLY' | 'MONTHLY' | 'INTERVAL' | 'CUSTOM';

function buildWeekdays(t: TFunction): { value: string; label: string; short: string }[] {
    return [
        { value: '1', label: t('weekdays.mon'), short: t('weekdays.monShort') },
        { value: '2', label: t('weekdays.tue'), short: t('weekdays.tueShort') },
        { value: '3', label: t('weekdays.wed'), short: t('weekdays.wedShort') },
        { value: '4', label: t('weekdays.thu'), short: t('weekdays.thuShort') },
        { value: '5', label: t('weekdays.fri'), short: t('weekdays.friShort') },
        { value: '6', label: t('weekdays.sat'), short: t('weekdays.satShort') },
        { value: '0', label: t('weekdays.sun'), short: t('weekdays.sunShort') },
    ];
}

function parseCronToFrequency(cron: string): { frequency: ScheduleFrequency; hour: number; minute: number; weekdays: string[]; dayOfMonth: number } {
    const defaults = { frequency: 'DAILY' as ScheduleFrequency, hour: 9, minute: 0, weekdays: [] as string[], dayOfMonth: 1 };
    if (!cron) return defaults;

    const parts = cron.trim().split(/\s+/);
    if (parts.length < 6) return { ...defaults, frequency: 'CUSTOM' };

    const [sec, min, hr, dom, , dow] = parts;
    const hour = parseInt(hr!) || 0;
    const minute = parseInt(min!) || 0;

    // Daily: 0 0 9 * * ?
    if (dom === '*' && dow === '?') {
        return { frequency: 'DAILY', hour, minute, weekdays: [], dayOfMonth: 1 };
    }
    // Weekly: 0 0 9 ? * 1,3,5
    if (dom === '?' && dow !== '*' && dow !== '?') {
        const weekdays = dow!.split(',');
        return { frequency: 'WEEKLY', hour, minute, weekdays, dayOfMonth: 1 };
    }
    // Monthly: 0 0 9 15 * ?
    if (dom !== '*' && dom !== '?' && dow === '?') {
        return { frequency: 'MONTHLY', hour, minute, weekdays: [], dayOfMonth: parseInt(dom!) || 1 };
    }

    return { ...defaults, frequency: 'CUSTOM', hour, minute };
}

function buildCron(frequency: ScheduleFrequency, hour: number, minute: number, weekdays: string[], dayOfMonth: number): string {
    switch (frequency) {
        case 'DAILY':
            return `0 ${minute} ${hour} * * ?`;
        case 'WEEKLY':
            return `0 ${minute} ${hour} ? * ${weekdays.length > 0 ? weekdays.join(',') : '1'}`;
        case 'MONTHLY':
            return `0 ${minute} ${hour} ${dayOfMonth} * ?`;
        default:
            return `0 ${minute} ${hour} * * ?`;
    }
}

function SchedulePickerSection({ scheduleConfig, setScheduleConfig }: {
    scheduleConfig: { scheduleType: string; cronExpression: string; intervalMinutes: number; timezone: string; startDate: string; endDate: string };
    setScheduleConfig: (config: Record<string, unknown>) => void;
}) {
    const { t } = useTranslation('workflowBuilder');
    const WEEKDAYS = buildWeekdays(t);
    const parsed = parseCronToFrequency(scheduleConfig.cronExpression);
    const [frequency, setFrequency] = useState<ScheduleFrequency>(
        scheduleConfig.scheduleType === 'INTERVAL' ? 'INTERVAL' : parsed.frequency
    );
    const [hour, setHour] = useState(parsed.hour);
    const [minute, setMinute] = useState(parsed.minute);
    const [weekdays, setWeekdays] = useState<string[]>(parsed.weekdays);
    const [dayOfMonth, setDayOfMonth] = useState(parsed.dayOfMonth);

    const updateCron = (freq: ScheduleFrequency, h: number, m: number, wd: string[], dom: number) => {
        if (freq === 'INTERVAL') {
            setScheduleConfig({ scheduleType: 'INTERVAL' });
        } else if (freq === 'CUSTOM') {
            setScheduleConfig({ scheduleType: 'CRON' });
        } else {
            const cron = buildCron(freq, h, m, wd, dom);
            setScheduleConfig({ scheduleType: 'CRON', cronExpression: cron });
        }
    };

    const handleFrequency = (f: ScheduleFrequency) => {
        setFrequency(f);
        // Set sensible defaults per frequency
        if (f === 'WEEKLY' && weekdays.length === 0) {
            const defaultDays = ['1', '3', '5']; // Mon, Wed, Fri
            setWeekdays(defaultDays);
            updateCron(f, hour, minute, defaultDays, dayOfMonth);
        } else {
            updateCron(f, hour, minute, weekdays, dayOfMonth);
        }
    };

    const handleTime = (h: number, m: number) => {
        setHour(h);
        setMinute(m);
        updateCron(frequency, h, m, weekdays, dayOfMonth);
    };

    const toggleWeekday = (day: string) => {
        const updated = weekdays.includes(day)
            ? weekdays.filter((d) => d !== day)
            : [...weekdays, day];
        setWeekdays(updated);
        updateCron(frequency, hour, minute, updated, dayOfMonth);
    };

    const handleDayOfMonth = (d: number) => {
        setDayOfMonth(d);
        updateCron(frequency, hour, minute, weekdays, d);
    };

    // Quick presets for weekday selection
    const applyWeekdayPreset = (preset: string[]) => {
        setWeekdays(preset);
        updateCron(frequency, hour, minute, preset, dayOfMonth);
    };

    // Human-readable summary
    const getSummary = () => {
        const timeStr = `${hour.toString().padStart(2, '0')}:${minute.toString().padStart(2, '0')}`;
        switch (frequency) {
            case 'DAILY': return t('schedulePicker.summary.daily', { time: timeStr });
            case 'WEEKLY': {
                const dayNames = weekdays
                    .sort((a, b) => parseInt(a) - parseInt(b))
                    .map((d) => WEEKDAYS.find((w) => w.value === d)?.label)
                    .filter(Boolean);
                if (dayNames.length === 0) return t('schedulePicker.summary.selectAtLeastOneDay');
                if (dayNames.length === 5 && !weekdays.includes('6') && !weekdays.includes('0')) return t('schedulePicker.summary.weekdaysOnly', { time: timeStr });
                if (dayNames.length === 7) return t('schedulePicker.summary.daily', { time: timeStr });
                return t('schedulePicker.summary.customDays', { days: dayNames.join(', '), time: timeStr });
            }
            case 'MONTHLY': {
                return t('schedulePicker.summary.monthly', { day: dayOfMonth, time: timeStr });
            }
            case 'INTERVAL': return t('schedulePicker.summary.interval', { count: scheduleConfig.intervalMinutes });
            case 'CUSTOM': return scheduleConfig.cronExpression || t('schedulePicker.summary.customPlaceholder');
        }
    };

    const FREQUENCY_OPTIONS: { value: ScheduleFrequency; label: string; desc: string }[] = [
        { value: 'DAILY', label: t('schedulePicker.frequency.daily.label'), desc: t('schedulePicker.frequency.daily.desc') },
        { value: 'WEEKLY', label: t('schedulePicker.frequency.weekly.label'), desc: t('schedulePicker.frequency.weekly.desc') },
        { value: 'MONTHLY', label: t('schedulePicker.frequency.monthly.label'), desc: t('schedulePicker.frequency.monthly.desc') },
        { value: 'INTERVAL', label: t('schedulePicker.frequency.interval.label'), desc: t('schedulePicker.frequency.interval.desc') },
        { value: 'CUSTOM', label: t('schedulePicker.frequency.custom.label'), desc: t('schedulePicker.frequency.custom.desc') },
    ];

    return (
        <div className="space-y-5 rounded-xl border border-neutral-200 bg-card p-5">
            <div className="flex flex-col gap-2">
                <Label>{t('schedulePicker.howOften')}</Label>
                <Segmented
                    asRadio
                    label={t('schedulePicker.howOften')}
                    value={frequency}
                    onChange={handleFrequency}
                    options={FREQUENCY_OPTIONS.map(({ value, label, desc }) => ({
                        value,
                        label,
                        title: desc,
                    }))}
                />
                <p className="text-caption text-neutral-600">
                    {FREQUENCY_OPTIONS.find((option) => option.value === frequency)?.desc}
                </p>
            </div>

            {/* Configuration area — highlighted container */}
            {frequency !== 'CUSTOM' && frequency !== 'INTERVAL' && (
                <div className="flex flex-col gap-4">
                    {/* Time picker */}
                    <div>
                        <Label>{t('schedulePicker.atWhatTime')}</Label>
                        <div className="mt-1.5 flex items-center gap-2">
                            <Input aria-label={t('schedulePicker.atWhatTime')}
                                type="time"
                                value={`${hour.toString().padStart(2, '0')}:${minute.toString().padStart(2, '0')}`}
                                onChange={(e) => {
                                    const [h, m] = e.target.value.split(':').map(Number);
                                    handleTime(h ?? 9, m ?? 0);
                                }}
                                className="w-36"
                            />
                        </div>
                    </div>

                    {/* Weekday selector — for WEEKLY */}
                    {frequency === 'WEEKLY' && (
                        <div>
                            <Label>{t('schedulePicker.onWhichDays')}</Label>
                            <div className="mt-2 flex gap-2">
                                {WEEKDAYS.map((day) => (
                                    <button
                                        key={day.value}
                                        type="button"
                                        aria-pressed={weekdays.includes(day.value)}
                                        className={cn(
                                            'size-9 rounded-lg border text-body font-medium transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring',
                                            weekdays.includes(day.value)
                                                ? 'border-neutral-900 bg-neutral-900 text-white'
                                                : 'border-neutral-300 bg-card text-neutral-700 hover:border-neutral-400'
                                        )}
                                        onClick={() => toggleWeekday(day.value)}
                                        title={day.label}
                                    >
                                        {day.short}
                                    </button>
                                ))}
                            </div>
                            {/* Quick presets */}
                            <div className="mt-2 flex flex-wrap gap-x-4 gap-y-1">
                                <button
                                    type="button"
                                    className="text-caption font-medium text-neutral-600 underline-offset-2 hover:text-neutral-900 hover:underline"
                                    onClick={() => applyWeekdayPreset(['1', '2', '3', '4', '5'])}
                                >
                                    {t('schedulePicker.presets.weekdays')}
                                </button>
                                <button
                                    type="button"
                                    className="text-caption font-medium text-neutral-600 underline-offset-2 hover:text-neutral-900 hover:underline"
                                    onClick={() => applyWeekdayPreset(['6', '0'])}
                                >
                                    {t('schedulePicker.presets.weekends')}
                                </button>
                                <button
                                    type="button"
                                    className="text-caption font-medium text-neutral-600 underline-offset-2 hover:text-neutral-900 hover:underline"
                                    onClick={() => applyWeekdayPreset(['1', '3', '5'])}
                                >
                                    {t('schedulePicker.presets.monWedFri')}
                                </button>
                                <button
                                    type="button"
                                    className="text-caption font-medium text-neutral-600 underline-offset-2 hover:text-neutral-900 hover:underline"
                                    onClick={() => applyWeekdayPreset(['2', '4'])}
                                >
                                    {t('schedulePicker.presets.tueThu')}
                                </button>
                                <button
                                    type="button"
                                    className="text-caption font-medium text-neutral-600 underline-offset-2 hover:text-neutral-900 hover:underline"
                                    onClick={() => applyWeekdayPreset(['0', '1', '2', '3', '4', '5', '6'])}
                                >
                                    {t('schedulePicker.presets.everyDay')}
                                </button>
                            </div>
                        </div>
                    )}

                    {/* Day of month — for MONTHLY */}
                    {frequency === 'MONTHLY' && (
                        <div>
                            <Label>{t('schedulePicker.onWhichDayOfMonth')}</Label>
                            <div className="mt-2 grid w-fit grid-cols-7 gap-1.5">
                                {Array.from({ length: 28 }, (_, i) => i + 1).map((d) => (
                                    <button
                                        key={d}
                                        type="button"
                                        aria-pressed={dayOfMonth === d}
                                        className={cn(
                                            'size-9 rounded-lg border text-body font-medium tabular-nums transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring',
                                            dayOfMonth === d
                                                ? 'border-neutral-900 bg-neutral-900 text-white'
                                                : 'border-neutral-300 bg-card text-neutral-700 hover:border-neutral-400'
                                        )}
                                        onClick={() => handleDayOfMonth(d)}
                                    >
                                        {d}
                                    </button>
                                ))}
                            </div>
                        </div>
                    )}
                </div>
            )}

            {/* Interval config */}
            {frequency === 'INTERVAL' && (
                <div>
                    <Label>{t('schedulePicker.runEvery')}</Label>
                    <div className="mt-1.5 flex items-center gap-2">
                        <Input aria-label={t('schedulePicker.runEvery')}
                            type="number"
                            value={scheduleConfig.intervalMinutes}
                            onChange={(e) => setScheduleConfig({ intervalMinutes: parseInt(e.target.value) || 60 })}
                            className="w-24"
                            min={1}
                        />
                        <span className="text-sm text-gray-600">{t('schedulePicker.minutes')}</span>
                    </div>
                    {/* Quick presets */}
                    <Segmented
                        className="mt-2"
                        value={scheduleConfig.intervalMinutes}
                        onChange={(value) => setScheduleConfig({ intervalMinutes: value })}
                        options={[
                            { label: t('schedulePicker.intervalPresets.min15'), value: 15 },
                            { label: t('schedulePicker.intervalPresets.min30'), value: 30 },
                            { label: t('schedulePicker.intervalPresets.hour1'), value: 60 },
                            { label: t('schedulePicker.intervalPresets.hours2'), value: 120 },
                            { label: t('schedulePicker.intervalPresets.hours6'), value: 360 },
                            { label: t('schedulePicker.intervalPresets.hours12'), value: 720 },
                        ]}
                    />
                </div>
            )}

            {/* Custom cron */}
            {frequency === 'CUSTOM' && (
                <div>
                    <Label>{t('schedulePicker.cronLabel')}</Label>
                    <Input
                        value={scheduleConfig.cronExpression}
                        onChange={(e) => setScheduleConfig({ cronExpression: e.target.value })}
                        className="mt-1.5 font-mono"
                        placeholder={t('schedulePicker.cronPlaceholder') as string}
                    />
                    <p className="mt-1 text-2xs text-neutral-500">
                        {t('schedulePicker.cronHint')}
                    </p>
                </div>
            )}

            {/* Summary banner */}
            <div className="rounded-lg bg-neutral-50 border border-neutral-200 px-4 py-2.5 flex items-center gap-2">
                <CalendarBlank size={16} className="text-primary-500 shrink-0" />
                <span className="text-sm text-primary-600 font-medium">{getSummary()}</span>
            </div>

            {/* Timezone + dates */}
            <div className="grid grid-cols-2 gap-3 border-t pt-4">
                <div>
                    <Label>{t('schedulePicker.timezone')}</Label>
                    <select
                        className="mt-1.5 w-full rounded-md border border-input bg-background px-3 py-2 text-sm"
                        value={scheduleConfig.timezone}
                        onChange={(e) => setScheduleConfig({ timezone: e.target.value })}
                    >
                        <option value="Asia/Kolkata">{t('schedulePicker.timezones.kolkata')}</option>
                        <option value="UTC">{t('schedulePicker.timezones.utc')}</option>
                        <option value="America/New_York">{t('schedulePicker.timezones.newYork')}</option>
                        <option value="Europe/London">{t('schedulePicker.timezones.london')}</option>
                        <option value="Asia/Dubai">{t('schedulePicker.timezones.dubai')}</option>
                    </select>
                </div>
                <div>
                    <Label>{t('schedulePicker.startDate')}</Label>
                    <Input aria-label={t('schedulePicker.startDate')}
                        type="datetime-local"
                        value={scheduleConfig.startDate}
                        onChange={(e) => setScheduleConfig({ startDate: e.target.value })}
                        className="mt-1.5 text-xs"
                    />
                </div>
            </div>
            <div>
                <Label>{t('schedulePicker.endDate')}</Label>
                <Input aria-label={t('schedulePicker.endDate')}
                    type="datetime-local"
                    value={scheduleConfig.endDate}
                    onChange={(e) => setScheduleConfig({ endDate: e.target.value })}
                    className="mt-1.5 text-xs"
                />
            </div>
        </div>
    );
}

// ═══════════════════════════════════════════════════
// SETUP STEP — Shown before the canvas
// ═══════════════════════════════════════════════════
function WorkflowSetupStep({ onComplete, triggerEventsCatalog, instituteId }: {
    onComplete: () => void;
    triggerEventsCatalog: Array<{ key: string; label: string; description: string; category: string; event_applied_type?: string }>;
    instituteId: string;
}) {
    const navigate = useNavigate();
    const { t } = useTranslation('workflowBuilder');
    const {
        workflowName, workflowDescription, workflowType,
        scheduleConfig, triggerConfig,
        setWorkflowName, setWorkflowDescription, setWorkflowType,
        setScheduleConfig, setTriggerConfig,
    } = useWorkflowBuilderStore();

    const [currentStep, setCurrentStep] = useState(1);

    /** Called when user picks "Build from scratch" (advanced) on Step 4 */
    const handleAdvancedMode = () => {
        if (workflowType === 'EVENT_DRIVEN' && triggerConfig.eventName) {
            const store = useWorkflowBuilderStore.getState();
            const existingTrigger = store.nodes.find((n) => n.data.nodeType === 'TRIGGER');
            if (!existingTrigger) {
                store.addNode('TRIGGER', t('setup.step2.triggerNodeName', { event: triggerConfig.eventName.replace(/_/g, ' ').toLowerCase() }), { x: 250, y: 50 });
                const newTrigger = useWorkflowBuilderStore.getState().nodes.find((n) => n.data.nodeType === 'TRIGGER');
                if (newTrigger) {
                    store.updateNodeConfig(newTrigger.id, { triggerEvent: triggerConfig.eventName });
                }
            }
        }
        onComplete();
    };

    /** Called when use-case wizard generates nodes */
    const handleTemplateComplete = () => {
        onComplete();
    };

    const groupedEvents = groupCatalogByCategory(triggerEventsCatalog, t);

    // Step validation
    const canGoToStep2 = workflowName.trim().length > 0;
    const canGoToStep3 = canGoToStep2;
    const canGoToStep4 =
        canGoToStep2 &&
        (workflowType === 'SCHEDULED'
            ? (scheduleConfig.scheduleType === 'CRON' ? scheduleConfig.cronExpression.trim().length > 0 : scheduleConfig.intervalMinutes > 0)
            : triggerConfig.eventName.length > 0);

    const STEPS = [
        { num: 1, label: t('setup.steps.name') },
        { num: 2, label: t('setup.steps.triggerType') },
        { num: 3, label: workflowType === 'EVENT_DRIVEN' ? t('setup.steps.eventSetup') : t('setup.steps.schedule') },
        { num: 4, label: t('setup.steps.buildWorkflow') },
    ];

    return (
        <div className="flex h-[calc(100vh-64px)] flex-col">
            <div className="flex flex-col gap-4 border-b border-neutral-200 px-6 py-4">
                <PageHeader
                    title={t('setup.title')}
                    onBack={() => navigate({ to: '/workflow/list' })}
                />
                <Steps
                    className="w-full max-w-3xl"
                    label={t('setup.title')}
                    steps={STEPS.map((step) => {
                        const open =
                            step.num === 1 ||
                            (step.num === 2 && canGoToStep2) ||
                            (step.num === 3 && canGoToStep3) ||
                            (step.num === 4 && canGoToStep4);
                        return {
                            key: String(step.num),
                            label: step.label,
                            state:
                                step.num < currentStep
                                    ? 'done'
                                    : step.num === currentStep
                                      ? 'current'
                                      : 'todo',
                            onSelect: open ? () => setCurrentStep(step.num) : undefined,
                        };
                    })}
                />
            </div>

            {/* Step content */}
            <div className="flex-1 overflow-y-auto">
                <div className="mx-auto max-w-2xl py-8 px-4">

                    {/* ─── STEP 1: Name ─── */}
                    {currentStep === 1 && (
                        <div className="space-y-6">
                            <AiDraftPanel instituteId={instituteId} onComplete={onComplete} />
                            <div className="flex items-center gap-3">
                                <span className="h-px flex-1 bg-neutral-200" />
                                <span className="text-caption text-neutral-600">
                                    {t('setup.orManual')}
                                </span>
                                <span className="h-px flex-1 bg-neutral-200" />
                            </div>
                            <div>
                                <h2 className="text-h3 text-neutral-900">{t('setup.step1.heading')}</h2>
                                <p className="mt-1 text-body text-neutral-600">{t('setup.step1.subheading')}</p>
                            </div>
                            <div className="space-y-4 rounded-xl border border-neutral-200 bg-card p-5">
                                <div>
                                    <Label>{t('setup.step1.nameLabel')}<span className="ms-0.5 text-danger-600">*</span></Label>
                                    <Input
                                        value={workflowName}
                                        onChange={(e) => setWorkflowName(e.target.value)}
                                        placeholder={t('setup.step1.namePlaceholder') as string}
                                        className="mt-2"
                                        autoFocus
                                    />
                                </div>
                                <div>
                                    <Label>{t('setup.step1.descriptionLabel')} <span className="text-caption font-normal text-neutral-600">{t('setup.optional')}</span></Label>
                                    <textarea
                                        className="mt-2 w-full rounded-md border border-input bg-background px-3 py-2.5 text-sm"
                                        rows={2}
                                        value={workflowDescription}
                                        onChange={(e) => setWorkflowDescription(e.target.value)}
                                        placeholder={t('setup.step1.descriptionPlaceholder') as string}
                                    />
                                </div>
                            </div>
                            <div className="flex justify-end">
                                <MyButton onClick={() => setCurrentStep(2)} disable={!canGoToStep2}>
                                    {t('setup.step1.next')}
                                    <ArrowRight size={16} className="rtl:rotate-180" />
                                </MyButton>
                            </div>
                        </div>
                    )}

                    {/* ─── STEP 2: Type selection ─── */}
                    {currentStep === 2 && (
                        <div className="space-y-6">
                            <div>
                                <h2 className="text-h3 text-neutral-900">{t('setup.step2.heading')}</h2>
                                <p className="mt-1 text-body text-neutral-600">{t('setup.step2.subheading')}</p>
                            </div>
                            <div
                                className="grid gap-3 sm:grid-cols-2"
                                role="group"
                                aria-label={t('setup.steps.triggerType')}
                            >
                                <ChoiceCard
                                    icon={Lightning}
                                    title={t('setup.step2.eventDriven.title')}
                                    description={t('setup.step2.eventDriven.desc')}
                                    selected={workflowType === 'EVENT_DRIVEN'}
                                    onSelect={() => setWorkflowType('EVENT_DRIVEN')}
                                />
                                <ChoiceCard
                                    icon={CalendarBlank}
                                    title={t('setup.step2.scheduled.title')}
                                    description={t('setup.step2.scheduled.desc')}
                                    selected={workflowType === 'SCHEDULED'}
                                    onSelect={() => setWorkflowType('SCHEDULED')}
                                />
                            </div>
                            <div className="flex justify-between">
                                <MyButton buttonType="secondary" onClick={() => setCurrentStep(1)}>
                                    <ArrowLeft size={16} className="rtl:rotate-180" /> {t('setup.back')}
                                </MyButton>
                                <MyButton onClick={() => setCurrentStep(3)}>
                                    {workflowType === 'EVENT_DRIVEN' ? t('setup.step2.nextEvent') : t('setup.step2.nextSchedule')}
                                    <ArrowRight size={16} className="rtl:rotate-180" />
                                </MyButton>
                            </div>
                        </div>
                    )}

                    {/* ─── STEP 3: Configuration ─── */}
                    {currentStep === 3 && (
                        <div className="space-y-6">
                            {workflowType === 'EVENT_DRIVEN' ? (
                                <>
                                    <div>
                                        <h2 className="text-h3 text-neutral-900">{t('setup.step3.eventHeading')}</h2>
                                        <p className="mt-1 text-body text-neutral-600">{t('setup.step3.eventSubheading')}</p>
                                    </div>
                                    <div className="space-y-5 rounded-xl border border-neutral-200 bg-card p-5">
                                        {/* Event selector */}
                                        <div>
                                            <Label>{t('setup.step3.selectEventLabel')}<span className="ms-0.5 text-danger-600">*</span></Label>
                                            <select
                                                className="mt-2 w-full rounded-lg border border-gray-300 bg-white px-3 py-3 text-sm focus:border-primary-500 focus:ring-1 focus:ring-primary-500"
                                                value={triggerConfig.eventName}
                                                onChange={(e) => {
                                                    const eventName = e.target.value;
                                                    const catalogItem = triggerEventsCatalog.find((c) => c.key === eventName);
                                                    const appliedType = catalogItem?.event_applied_type ?? '';
                                                    setTriggerConfig({ eventName, eventAppliedType: appliedType, eventId: undefined });
                                                }}
                                            >
                                                <option value="">{t('setup.step3.selectEventPlaceholder')}</option>
                                                {Object.entries(groupedEvents).map(([category, items]) => (
                                                    <optgroup key={category} label={category}>
                                                        {items.map((item) => (
                                                            <option key={item.key} value={item.key}>{item.label}</option>
                                                        ))}
                                                    </optgroup>
                                                ))}
                                            </select>
                                        </div>

                                        {/* Event description */}
                                        {triggerConfig.eventName && (() => {
                                            const selected = triggerEventsCatalog.find((c) => c.key === triggerConfig.eventName);
                                            return selected ? (
                                                <div className="rounded-lg bg-neutral-50 px-4 py-3 text-body text-neutral-700">
                                                    {selected.description}
                                                </div>
                                            ) : null;
                                        })()}

                                        {/* Entity picker — clearly separated */}
                                        {triggerConfig.eventAppliedType && (
                                            <div className="border-t pt-5 space-y-3">
                                                <div>
                                                    <h3 className="text-body font-semibold text-neutral-900">{t('setup.step3.scopeHeading')}</h3>
                                                    <p className="mt-0.5 text-xs text-neutral-500">
                                                        {t('setup.step3.scopeHint', { type: triggerConfig.eventAppliedType.replace(/_/g, ' ').toLowerCase() })}
                                                    </p>
                                                </div>
                                                <EventEntityPicker
                                                    eventAppliedType={triggerConfig.eventAppliedType}
                                                    multiValue={triggerConfig.eventIds ?? (triggerConfig.eventId ? [triggerConfig.eventId] : [])}
                                                    onMultiChange={(ids) => setTriggerConfig({ eventIds: ids, eventId: ids.length === 1 ? ids[0] : undefined })}
                                                    instituteId={instituteId}
                                                />
                                            </div>
                                        )}

                                        {/* Description */}
                                        <div className="border-t pt-5">
                                            <Label>{t('setup.step3.triggerDescriptionLabel')} <span className="text-caption font-normal text-neutral-600">{t('setup.optional')}</span></Label>
                                            <Input
                                                value={triggerConfig.description}
                                                onChange={(e) => setTriggerConfig({ description: e.target.value })}
                                                className="mt-2"
                                                placeholder={t('setup.step3.triggerDescriptionPlaceholder') as string}
                                            />
                                        </div>
                                    </div>
                                </>
                            ) : (
                                <>
                                    <div>
                                        <h2 className="text-h3 text-neutral-900">{t('setup.step3.scheduleHeading')}</h2>
                                        <p className="mt-1 text-body text-neutral-600">{t('setup.step3.scheduleSubheading')}</p>
                                    </div>
                                    <SchedulePickerSection
                                        scheduleConfig={scheduleConfig}
                                        setScheduleConfig={setScheduleConfig}
                                    />
                                </>
                            )}

                            <div className="flex justify-between">
                                <MyButton buttonType="secondary" onClick={() => setCurrentStep(2)}>
                                    <ArrowLeft size={16} className="rtl:rotate-180" /> {t('setup.back')}
                                </MyButton>
                                <MyButton onClick={() => setCurrentStep(4)} disable={!canGoToStep4}>
                                    {t('setup.step3.next')}
                                    <ArrowRight size={16} className="rtl:rotate-180" />
                                </MyButton>
                            </div>
                        </div>
                    )}

                    {/* ─── STEP 4: Use-case template or advanced ─── */}
                    {currentStep === 4 && (
                        <UseCaseWizardStep
                            onComplete={handleTemplateComplete}
                            onAdvanced={handleAdvancedMode}
                            onBack={() => setCurrentStep(3)}
                            instituteId={instituteId}
                        />
                    )}
                </div>
            </div>
        </div>
    );
}

// ═══════════════════════════════════════════════════
// TRIGGER SCOPE — which entities the workflow actually fires for
// ═══════════════════════════════════════════════════
/**
 * Names, not counts. "1 selected" told an admin nothing about WHICH audience a workflow was
 * wired to -- the only way to find out was to reopen the setup wizard, and the ids the
 * summary fell back to are not something anyone can recognise. Labels come from the same
 * hook that populates EventEntityPicker, so what's shown here is exactly what was picked.
 */
function TriggerEntitySummary({ eventAppliedType, eventIds, eventId, instituteId }: {
    eventAppliedType?: string;
    eventIds?: string[];
    eventId?: string;
    instituteId: string;
}) {
    const { t } = useTranslation('workflowBuilder');
    const ids = eventIds?.length ? eventIds : eventId ? [eventId] : [];
    const { labels, isLoading } = useEntityLabels(eventAppliedType, ids, instituteId);

    // An empty selection is the deliberate "fires for everything" choice, not missing data.
    if (ids.length === 0) {
        return <span className="text-neutral-500">{t('triggerSummary.allOf', { type: (eventAppliedType ?? 'record').replace(/_/g, ' ').toLowerCase() })}</span>;
    }
    if (isLoading) {
        return <span className="text-neutral-500">{t('triggerSummary.selectedCount', { count: ids.length })}</span>;
    }
    return (
        <span className="flex flex-wrap items-center gap-1">
            {labels.map((l) => (
                <span
                    key={l.id}
                    title={l.resolved ? l.id : t('triggerSummary.noLongerExists', { id: l.id }) as string}
                    className={cn(
                        'rounded-full px-2 py-0.5 text-caption font-medium',
                        l.resolved ? 'bg-warning-50 text-warning-700' : 'bg-danger-50 text-danger-700 line-through'
                    )}
                >
                    {l.label}
                </span>
            ))}
        </span>
    );
}

// ═══════════════════════════════════════════════════
// COMPACT CONFIG SUMMARY — Always visible at top of right panel
// ═══════════════════════════════════════════════════
function WorkflowConfigSummary({ triggerEventsCatalog, onEdit, instituteId }: {
    triggerEventsCatalog: Array<{ key: string; label: string; event_applied_type?: string }>;
    onEdit: () => void;
    instituteId: string;
}) {
    const { t } = useTranslation('workflowBuilder');
    const { workflowType, scheduleConfig, triggerConfig } = useWorkflowBuilderStore();
    const [expanded, setExpanded] = useState(false);

    const selectedEvent = triggerEventsCatalog.find((c) => c.key === triggerConfig.eventName);

    return (
        <div className="border-b bg-gray-50 px-4 py-3">
            <div className="flex items-center justify-between">
                <div className="flex items-center gap-2">
                    {workflowType === 'EVENT_DRIVEN' ? (
                        <Lightning size={14} className="text-neutral-500" />
                    ) : (
                        <CalendarBlank size={14} className="text-neutral-500" />
                    )}
                    <span className="text-caption font-medium text-gray-700">
                        {workflowType === 'EVENT_DRIVEN' ? t('configSummary.eventTrigger') : t('configSummary.schedule')}
                    </span>
                </div>
                <div className="flex items-center gap-1">
                    <button onClick={onEdit} className="rounded p-1 hover:bg-gray-200 text-gray-400 hover:text-gray-600" title={t('configSummary.editSetup') as string}>
                        <PencilSimple size={12} />
                    </button>
                    <button title={actionName('toggle')} onClick={() => setExpanded(!expanded)} className="rounded p-1 hover:bg-gray-200 text-gray-400 hover:text-gray-600">
                        {expanded ? <CaretUp size={12} /> : <CaretDown size={12} />}
                    </button>
                </div>
            </div>

            {/* Compact summary (always visible) */}
            <div className="mt-1.5 text-xs text-gray-600">
                {workflowType === 'EVENT_DRIVEN' ? (
                    <div className="flex flex-wrap items-center gap-1">
                        <span className="font-medium">{selectedEvent?.label ?? triggerConfig.eventName}</span>
                        {triggerConfig.eventAppliedType && (
                            <span className="rounded-full bg-neutral-100 px-2 py-0.5 text-caption font-medium text-neutral-700">
                                {triggerConfig.eventAppliedType.replace(/_/g, ' ')}
                            </span>
                        )}
                        <TriggerEntitySummary
                            eventAppliedType={triggerConfig.eventAppliedType}
                            eventIds={triggerConfig.eventIds}
                            eventId={triggerConfig.eventId}
                            instituteId={instituteId}
                        />
                    </div>
                ) : (
                    <div>
                        {scheduleConfig.scheduleType === 'CRON'
                            ? <span className="font-mono">{scheduleConfig.cronExpression}</span>
                            : <span>{t('configSummary.everyMinutes', { count: scheduleConfig.intervalMinutes })}</span>
                        }
                        <span className="ms-1.5 text-neutral-500">({scheduleConfig.timezone})</span>
                    </div>
                )}
            </div>

            {/* Expanded details */}
            {expanded && (
                <div className="mt-3 space-y-2 border-t pt-2 text-xs text-gray-500">
                    {workflowType === 'EVENT_DRIVEN' && triggerConfig.description && (
                        <div>{triggerConfig.description}</div>
                    )}
                    {workflowType === 'SCHEDULED' && (
                        <>
                            {scheduleConfig.startDate && <div>{t('configSummary.starts', { date: scheduleConfig.startDate })}</div>}
                            {scheduleConfig.endDate && <div>{t('configSummary.ends', { date: scheduleConfig.endDate })}</div>}
                        </>
                    )}
                </div>
            )}
        </div>
    );
}

// ═══════════════════════════════════════════════════
// BUILDER CANVAS — Main workflow building interface
// ═══════════════════════════════════════════════════
function WorkflowBuilderCanvas({ triggerEventsCatalog, instituteId }: {
    triggerEventsCatalog: Array<{ key: string; label: string; description: string; category: string; event_applied_type?: string }>;
    instituteId: string;
}) {
    const navigate = useNavigate();
    const { t } = useTranslation('workflowBuilder');
    const {
        nodes, edges, workflowName, workflowDescription, workflowType,
        scheduleConfig, triggerConfig, isSaving, selectedNodeId, editingWorkflowId, editingWorkflowStatus,
        onNodesChange, onEdgesChange, onConnect, selectNode,
        setWorkflowName, setWorkflowDescription, setIsSaving, setSetupComplete,
    } = useWorkflowBuilderStore();

    const [testRunResult, setTestRunResult] = useState<Record<string, unknown> | null>(null);
    const [isTestRunning, setIsTestRunning] = useState(false);
    const [wizardOpen, setWizardOpen] = useState(false);
    const [validationErrors, setValidationErrors] = useState<string[]>([]);

    const queryClient = useQueryClient();
    const addNode = useWorkflowBuilderStore((s) => s.addNode);

    const onNodeClick = useCallback(
        (_: React.MouseEvent, node: { id: string }) => selectNode(node.id),
        [selectNode]
    );

    const onPaneClick = useCallback(() => selectNode(null), [selectNode]);

    const buildDTO = (status: string): WorkflowBuilderDTO => ({
        // Carry the id when editing so the backend updates in place instead of cloning.
        ...(editingWorkflowId ? { id: editingWorkflowId } : {}),
        name: workflowName,
        description: workflowDescription,
        status,
        workflow_type: workflowType,
        institute_id: instituteId,
        nodes: nodes.map((n, i) => {
            // Auto-detect end nodes: nodes with no outgoing edges
            const hasOutgoingEdge = edges.some((e) => e.source === n.id);
            // Fall back to "first node is the start" only when nothing is marked —
            // when editing a loaded workflow the real start node is already flagged,
            // and forcing index 0 would corrupt workflows whose start isn't first in
            // the array (dual-start execution or a wrong entry point on save).
            const hasExplicitStart = nodes.some((m) => m.data.isStartNode === true);
            return {
                id: n.id,
                name: n.data.name,
                node_type: n.data.nodeType,
                config: n.data.config ?? {},
                position_x: n.position.x,
                position_y: n.position.y,
                is_start_node: n.data.isStartNode === true || (!hasExplicitStart && i === 0),
                is_end_node: n.data.isEndNode ?? !hasOutgoingEdge,
            };
        }),
        edges: edges.map((e) => {
            // A CONDITION node's TRUE edge must carry the node's condition expression,
            // otherwise WorkflowBuilderService.applyEdgesAsRouting finds no conditioned
            // edge and fans out to BOTH branches (running true AND false). Propagate the
            // source CONDITION node's config.condition onto its non-"false" edge.
            const src = nodes.find((n) => n.id === e.source);
            const label = (e.label as string) ?? '';
            const condition =
                src?.data?.nodeType === 'CONDITION' && label.toLowerCase() !== 'false' && src.data.config
                    ? ((src.data.config as Record<string, unknown>).condition as string | undefined)
                    : undefined;
            return {
                id: e.id,
                source_node_id: e.source,
                target_node_id: e.target,
                label,
                ...(condition ? { condition } : {}),
            };
        }),
        ...(workflowType === 'SCHEDULED' && {
            schedule: {
                schedule_type: scheduleConfig.scheduleType,
                cron_expression: scheduleConfig.scheduleType === 'CRON' ? scheduleConfig.cronExpression : undefined,
                interval_minutes: scheduleConfig.scheduleType === 'INTERVAL' ? scheduleConfig.intervalMinutes : undefined,
                timezone: scheduleConfig.timezone,
                start_date: scheduleConfig.startDate ? normalizeToInstant(scheduleConfig.startDate) : undefined,
                end_date: scheduleConfig.endDate ? normalizeToInstant(scheduleConfig.endDate) : undefined,
            },
        }),
        ...(workflowType === 'EVENT_DRIVEN' && triggerConfig.eventName && {
            trigger: {
                trigger_event_name: triggerConfig.eventName,
                description: triggerConfig.description || undefined,
                event_applied_type: triggerConfig.eventAppliedType || undefined,
                // Send event_ids array for multi-select, event_id for backward compat
                event_ids: triggerConfig.eventIds?.length ? triggerConfig.eventIds : undefined,
                event_id: !triggerConfig.eventIds?.length ? triggerConfig.eventId : undefined,
                idempotency_generation_setting: triggerConfig.idempotencyGenerationSetting ?? undefined,
            },
        }),
    });

    const runClientValidation = (): string[] => {
        const errors: string[] = [];
        if (!workflowName.trim()) errors.push(t('validation.nameRequired'));
        if (nodes.length === 0) errors.push(t('validation.addNode'));
        if (workflowType === 'EVENT_DRIVEN' && !triggerConfig.eventName) {
            errors.push(t('validation.selectTriggerEvent'));
        }
        if (workflowType === 'SCHEDULED' && !scheduleConfig.cronExpression && scheduleConfig.scheduleType === 'CRON') {
            errors.push(t('validation.enterCron'));
        }
        if (nodes.length > 1) {
            const connectedIds = new Set<string>();
            edges.forEach((e) => { connectedIds.add(e.source); connectedIds.add(e.target); });
            const disconnected = nodes.filter((n) => !connectedIds.has(n.id));
            if (disconnected.length > 0) {
                errors.push(t('validation.nodesNotConnected', { count: disconnected.length, names: disconnected.map((n) => n.data.name).join(', ') }));
            }
        }
        return errors;
    };

    const handleSave = async (status: string) => {
        const errors = runClientValidation();
        if (errors.length > 0) {
            setValidationErrors(errors);
            return;
        }
        setValidationErrors([]);
        setIsSaving(true);
        try {
            const dto = buildDTO(status);
            if (status === 'ACTIVE') {
                try {
                    const serverErrors = await validateWorkflow(dto);
                    if (serverErrors && serverErrors.length > 0) {
                        setValidationErrors(serverErrors.map((e: { message?: string; field?: string }) =>
                            `${e.field ? e.field + ': ' : ''}${e.message ?? t('validation.genericValidationError')}`
                        ));
                        setIsSaving(false);
                        return;
                    }
                } catch { /* proceed */ }
            }
            if (editingWorkflowId) {
                await updateWorkflow(editingWorkflowId, dto, getUserId());
            } else {
                await createWorkflow(dto, getUserId());
            }
            // Invalidate caches so the new/edited workflow appears immediately.
            // refetchType: 'all' forces refetch even for inactive (suspended) queries on the
            // list page — without it, navigating back may render stale 5-min cached data.
            await queryClient.invalidateQueries({
                queryKey: ['GET_ACTIVE_WORKFLOWS_WITH_SCHEDULES'],
                refetchType: 'all',
            });
            if (editingWorkflowId) {
                // Detail-page surfaces (diagram, raw config editor, edit loader) must refetch.
                await Promise.all([
                    queryClient.invalidateQueries({ queryKey: ['GET_WORKFLOW_DIAGRAM', editingWorkflowId] }),
                    queryClient.invalidateQueries({ queryKey: ['WORKFLOW_RAW', editingWorkflowId] }),
                    queryClient.invalidateQueries({ queryKey: ['WORKFLOW_EDIT', editingWorkflowId] }),
                ]);
            }
            navigate({ to: '/workflow/list' });
        } catch (err: unknown) {
            const msg = err instanceof Error ? err.message : t('validation.unknownError');
            setValidationErrors([t('validation.saveFailed', { message: msg })]);
        } finally {
            setIsSaving(false);
        }
    };

    const handleTestRun = async () => {
        if (nodes.length === 0) {
            setValidationErrors([t('validation.addNodeBeforeTest')]);
            return;
        }
        setIsTestRunning(true);
        setTestRunResult(null);
        setValidationErrors([]);
        try {
            if (editingWorkflowId) {
                // Persist current edits in place (keeping the live status — never downgrade to
                // DRAFT), then dry-run the saved workflow.
                const dto = buildDTO(editingWorkflowStatus || 'DRAFT');
                await updateWorkflow(editingWorkflowId, dto, getUserId());
                const result = await testRunWorkflow(editingWorkflowId);
                setTestRunResult(result);
            } else {
                // New workflow: persist a DRAFT to get an id, then dry-run it.
                const dto = buildDTO('DRAFT');
                const saved = await createWorkflow(dto, getUserId());
                if (saved.id) {
                    const result = await testRunWorkflow(saved.id);
                    setTestRunResult(result);
                }
            }
        } catch (err) {
            console.error('Test run failed:', err);
            alert(t('canvas.testRunFailedAlert'));
        } finally {
            setIsTestRunning(false);
        }
    };

    return (
        <div className="flex h-[calc(100vh-64px)] flex-col">
            {/* Toolbar — clean and minimal */}
            <div className="flex items-center gap-3 border-b bg-white px-4 py-2">
                <Button title={actionName('back')} variant="ghost" size="sm" onClick={() => navigate({ to: '/workflow/list' })}>
                    <ArrowLeft size={16} />
                </Button>

                <Input
                    value={workflowName}
                    onChange={(e) => setWorkflowName(e.target.value)}
                    placeholder={t('canvas.namePlaceholder') as string}
                    className="h-8 w-64 text-sm font-medium"
                />

                {/* Type badge (non-interactive — edit via setup) */}
                <div className="flex items-center gap-1.5 text-caption text-neutral-600">
                    {workflowType === 'EVENT_DRIVEN' ? (
                        <><Lightning size={12} className="text-neutral-500" /> {t('canvas.eventDriven')}</>
                    ) : (
                        <><CalendarBlank size={12} className="text-neutral-500" /> {t('canvas.scheduled')}</>
                    )}
                </div>

                <div className="ms-auto flex items-center gap-2">
                    <Button variant="outline" size="sm" onClick={() => setWizardOpen(true)} className="gap-1.5">
                        <AiMark size={14} /> {t('canvas.wizard')}
                    </Button>
                    <TemplateGallery instituteId={instituteId} />
                    <Button variant="outline" size="sm" onClick={handleTestRun} disabled={isTestRunning || nodes.length === 0} className="gap-1.5">
                        <Play size={14} /> {isTestRunning ? t('canvas.testRunning') : t('canvas.testRun')}
                    </Button>
                    <Button variant="outline" size="sm" onClick={() => handleSave('DRAFT')} disabled={isSaving} className="gap-1.5">
                        <FloppyDisk size={14} /> {t('canvas.saveDraft')}
                    </Button>
                    <Button size="sm" onClick={() => handleSave('ACTIVE')} disabled={isSaving} className="gap-1.5">
                        <CheckCircle size={14} /> {t('canvas.publish')}
                    </Button>
                </div>
            </div>

            {/* Validation errors */}
            {validationErrors.length > 0 && (
                <div className="bg-red-50 border-b border-red-200 px-4 py-2">
                    <div className="flex items-center justify-between">
                        <div className="text-sm text-red-700">
                            {validationErrors.map((err, i) => (
                                <div key={i} className="flex items-center gap-1.5">
                                    <span className="text-red-500">&#x2022;</span> {err}
                                </div>
                            ))}
                        </div>
                        <button onClick={() => setValidationErrors([])} className="text-red-400 hover:text-red-600 text-xs">{t('canvas.dismiss')}</button>
                    </div>
                </div>
            )}

            {/* Main layout */}
            <div className="flex flex-1 overflow-hidden">
                {/* Left: Node palette */}
                <div className="w-56 border-r bg-gray-50">
                    <NodePalette />
                </div>

                {/* Center: ReactFlow canvas */}
                <div className="flex-1">
                    <ReactFlow
                        nodes={nodes}
                        edges={edges}
                        onNodesChange={onNodesChange}
                        onEdgesChange={onEdgesChange}
                        onConnect={onConnect}
                        onNodeClick={onNodeClick}
                        onPaneClick={onPaneClick}
                        nodeTypes={nodeTypes}
                        deleteKeyCode="Backspace"
                        fitView
                        className="bg-gray-100"
                    >
                        <Background gap={20} size={1} />
                        <Controls />
                        <MiniMap nodeStrokeWidth={3} zoomable pannable className="!bg-white !border !border-gray-200 !rounded-lg" />
                    </ReactFlow>
                </div>

                {/* Right: Config summary + Node config */}
                <div className="w-72 border-l bg-white flex flex-col">
                    {/* Always-visible workflow config summary */}
                    <WorkflowConfigSummary
                        triggerEventsCatalog={triggerEventsCatalog}
                        onEdit={() => setSetupComplete(false)}
                        instituteId={instituteId}
                    />

                    {/* Node config or workflow info */}
                    <div className="flex-1 overflow-y-auto">
                        {selectedNodeId ? (
                            <NodeConfigPanel />
                        ) : (
                            <div className="flex flex-col gap-4 p-4">
                                <div>
                                    <Label className="text-caption text-neutral-600">{t('canvas.descriptionLabel')}</Label>
                                    <textarea
                                        className="mt-1 w-full rounded-md border border-input bg-background px-3 py-2 text-sm"
                                        rows={2}
                                        value={workflowDescription}
                                        onChange={(e) => setWorkflowDescription(e.target.value)}
                                        placeholder={t('canvas.descriptionPlaceholder') as string}
                                    />
                                </div>
                                <div className="rounded-lg border bg-gray-50 p-3">
                                    <p className="text-xs text-gray-500">
                                        <strong>{nodes.length}</strong> {t('canvas.nodesUnit', { count: nodes.length })}, <strong>{edges.length}</strong> {t('canvas.connectionsUnit', { count: edges.length })}
                                    </p>
                                </div>
                                <div className="p-4 text-center">
                                    <GearSix size={24} className="mx-auto text-gray-300 mb-2" />
                                    <p className="text-xs text-neutral-500">
                                        {t('canvas.emptyHint')}
                                    </p>
                                </div>
                            </div>
                        )}
                    </div>
                </div>
            </div>

            {/* Node suggestions */}
            {selectedNodeId && (() => {
                const selectedNode = nodes.find((n) => n.id === selectedNodeId);
                return selectedNode ? (
                    <div className="border-t px-4 py-2">
                        <NodeSuggestions
                            currentNodeType={selectedNode.data.nodeType}
                            onAddNode={(type) => {
                                const meta = nodes.find((n) => n.id === selectedNodeId);
                                const pos = meta ? { x: meta.position.x, y: meta.position.y + 180 } : undefined;
                                const newId = addNode(type, type.replace(/_/g, ' ').replace(/\b\w/g, (c: string) => c.toUpperCase()), pos);
                                // "Next:" means after this step, so wire it up instead of leaving a loose node.
                                onConnect({ source: selectedNodeId, target: newId, sourceHandle: null, targetHandle: null });
                            }}
                        />
                    </div>
                ) : null;
            })()}

            {/* Wizard dialog */}
            <WorkflowWizard
                open={wizardOpen}
                onOpenChange={setWizardOpen}
                instituteId={instituteId}
                onApplyTemplate={(templateJson, name) => {
                    try {
                        const parsed = JSON.parse(templateJson);
                        if (parsed.nodes) {
                            const { setNodes, setEdges, setWorkflowName, setEditingWorkflowId, setEditingWorkflowStatus } = useWorkflowBuilderStore.getState();
                            // Applying a template starts a fresh workflow — drop any edit context so
                            // Save creates a new workflow instead of overwriting the one being edited.
                            setEditingWorkflowId(null);
                            setEditingWorkflowStatus(null);
                            setWorkflowName(name);
                            const rfNodes = parsed.nodes.map((n: Record<string, unknown>) => ({
                                id: n.id ?? `node-${Math.random().toString(36).slice(2)}`,
                                type: 'workflowNode',
                                position: { x: (n.position_x as number) ?? 0, y: (n.position_y as number) ?? 0 },
                                data: { name: n.name ?? n.node_type, nodeType: n.node_type, config: n.config ?? {}, isStartNode: n.is_start_node ?? false },
                            }));
                            const rfEdges = (parsed.edges ?? []).map((e: Record<string, unknown>) => ({
                                id: e.id ?? `edge-${Math.random().toString(36).slice(2)}`,
                                source: e.source_node_id, target: e.target_node_id,
                                label: e.label ?? '', type: 'smoothstep', animated: true,
                            }));
                            setNodes(rfNodes);
                            setEdges(rfEdges);
                        }
                    } catch (err) {
                        console.error('Failed to parse template:', err);
                    }
                }}
            />

            {testRunResult && (
                <div className="border-t bg-gray-50 p-4 max-h-48 overflow-y-auto">
                    <div className="flex items-center justify-between mb-2">
                        <h4 className="text-body font-semibold text-neutral-900">{t('canvas.testRunResultsHeading')}</h4>
                        <Button variant="ghost" size="sm" onClick={() => setTestRunResult(null)}>{t('canvas.dismiss')}</Button>
                    </div>
                    <pre className="text-xs bg-white rounded border p-3 overflow-x-auto">
                        {JSON.stringify(testRunResult, null, 2)}
                    </pre>
                </div>
            )}
        </div>
    );
}

// ═══════════════════════════════════════════════════
// MAIN COMPONENT — Routes between setup and builder
// ═══════════════════════════════════════════════════
function WorkflowBuilderInner() {
    const { t } = useTranslation('workflowBuilder');
    const { setNavHeading } = useNavHeadingStore();
    const { data: instituteData } = useSuspenseQuery(useInstituteQuery());
    const instituteId = instituteData?.id ?? '';
    const { data: triggerEventsCatalog = [] } = useSuspenseQuery(getTriggerEventsCatalogQuery());

    const setupComplete = useWorkflowBuilderStore((s) => s.setupComplete);
    const setSetupComplete = useWorkflowBuilderStore((s) => s.setSetupComplete);
    const reset = useWorkflowBuilderStore((s) => s.reset);
    const isDirty = useWorkflowBuilderStore((s) => s.isDirty);

    useEffect(() => {
        setNavHeading(t('setup.title'));
        return () => reset();
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, []);

    useEffect(() => {
        const handler = (e: BeforeUnloadEvent) => {
            if (isDirty) { e.preventDefault(); e.returnValue = ''; }
        };
        window.addEventListener('beforeunload', handler);
        return () => window.removeEventListener('beforeunload', handler);
    }, [isDirty]);

    if (!setupComplete) {
        return (
            <WorkflowSetupStep
                onComplete={() => setSetupComplete(true)}
                triggerEventsCatalog={triggerEventsCatalog}
                instituteId={instituteId}
            />
        );
    }

    return (
        <WorkflowBuilderCanvas
            triggerEventsCatalog={triggerEventsCatalog}
            instituteId={instituteId}
        />
    );
}

export function WorkflowBuilder() {
    return (
        <ReactFlowProvider>
            <WorkflowBuilderInner />
        </ReactFlowProvider>
    );
}
