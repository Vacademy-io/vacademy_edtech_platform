import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ArrowDown, ArrowUp, Copy, Plus, Trash, X } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyDropdown } from '@/components/design-system/dropdown';
import { SurveyInput } from './survey-bits';
import { Switch } from '@/components/ui/switch';
import {
    BREAKDOWN_TYPES,
    CHOICE_TYPES,
    MAX_OPTIONS,
    QUESTION_TYPES,
    RATING_PRESET_IDS,
    newOption,
    optionsFromPreset,
    retypeQuestion,
    type DraftProblemCode,
    type DraftQuestion,
    type RatingPresetId,
} from '../-utils/survey-draft';
import type { SurveyQuestionType } from '../-types/survey-types';

interface Props {
    q: DraftQuestion;
    index: number;
    isFirst: boolean;
    isLast: boolean;
    problems: DraftProblemCode[];
    onChange: (next: DraftQuestion) => void;
    onMove: (delta: number) => void;
    onDuplicate: () => void;
    onDelete: () => void;
}

const toInt = (text: string): number | null => {
    if (!text.trim()) return null;
    const n = Math.floor(Number(text));
    return Number.isFinite(n) ? n : null;
};

/** One question as the admin edits it. The fields shown follow the question's type. */
export function SurveyQuestionCard({
    q,
    index,
    isFirst,
    isLast,
    problems,
    onChange,
    onMove,
    onDuplicate,
    onDelete,
}: Props) {
    const { t } = useTranslation('survey');
    const [scaleOpen, setScaleOpen] = useState(false);
    const set = (patch: Partial<DraftQuestion>) => onChange({ ...q, ...patch });
    const has = (code: DraftProblemCode) => problems.includes(code);

    // MyDropdown shows the current value as text, so the list is the labels themselves.
    const typeLabels = QUESTION_TYPES.map((type) => t(`type.${type}`));
    const typeFromLabel = (label: string): SurveyQuestionType =>
        QUESTION_TYPES.find((type) => t(`type.${type}`) === label) ?? q.type;

    const presetLabels = RATING_PRESET_IDS.map((id) => t(`preset.${id}`));
    const presetFromLabel = (label: string): RatingPresetId =>
        RATING_PRESET_IDS.find((id) => t(`preset.${id}`) === label) ?? 'agree5';

    const isChoice = CHOICE_TYPES.includes(q.type);
    // A problem inside the scale must not stay hidden behind the collapsed summary.
    const scaleVisible = scaleOpen || has('optionLabel') || has('needOption');
    const isRating = q.type === 'RATING';
    const minOptions = isRating ? 1 : 2;

    const setOption = (key: string, patch: Partial<DraftQuestion['options'][number]>) =>
        set({ options: q.options.map((o) => (o.key === key ? { ...o, ...patch } : o)) });

    return (
        <div className="flex flex-col gap-4 rounded-lg border border-neutral-200 bg-white p-4">
            <div className="flex flex-wrap items-center gap-3">
                <span className="grid size-7 place-items-center rounded-full bg-primary-50 text-caption font-semibold text-primary-500">
                    {index + 1}
                </span>
                <MyDropdown
                    currentValue={t(`type.${q.type}`)}
                    dropdownList={typeLabels}
                    handleChange={(label) => onChange(retypeQuestion(q, typeFromLabel(label)))}
                    className="min-w-48"
                />
                <span className="flex-1" />
                <label className="flex items-center gap-2 text-body text-neutral-700">
                    {t('question.required')}
                    <Switch
                        checked={q.required}
                        onCheckedChange={(v) => set({ required: v })}
                        aria-label={t('question.required')}
                    />
                </label>
                <div className="flex items-center gap-1">
                    <MyButton
                        buttonType="text"
                        layoutVariant="icon"
                        scale="medium"
                        aria-label={t('question.moveUp')}
                        disable={isFirst}
                        onClick={() => onMove(-1)}
                    >
                        <ArrowUp className="size-4" />
                    </MyButton>
                    <MyButton
                        buttonType="text"
                        layoutVariant="icon"
                        scale="medium"
                        aria-label={t('question.moveDown')}
                        disable={isLast}
                        onClick={() => onMove(1)}
                    >
                        <ArrowDown className="size-4" />
                    </MyButton>
                    <MyButton
                        buttonType="text"
                        layoutVariant="icon"
                        scale="medium"
                        aria-label={t('question.duplicate')}
                        onClick={onDuplicate}
                    >
                        <Copy className="size-4" />
                    </MyButton>
                    <MyButton
                        buttonType="text"
                        layoutVariant="icon"
                        scale="medium"
                        aria-label={t('question.delete')}
                        onClick={onDelete}
                    >
                        <Trash className="size-4 text-danger-600" />
                    </MyButton>
                </div>
            </div>

            <SurveyInput
                label={t('question.text')}
                input={q.title}
                onChangeFunction={(e) => set({ title: e.target.value })}
                error={has('questionTitle') ? t('problems.questionTitle') : undefined}
                required
                className="sm:w-full"
            />
            <SurveyInput
                label={t('question.help')}
                input={q.helpText}
                onChangeFunction={(e) => set({ helpText: e.target.value })}
                inputPlaceholder={t('question.helpPlaceholder')}
                className="sm:w-full"
            />

            {isRating ? (
                <div className="flex flex-col gap-2 rounded-md bg-neutral-50 p-3">
                    <div className="flex flex-wrap items-center justify-between gap-2">
                        <div className="min-w-0">
                            <span className="block text-subtitle text-neutral-900">
                                {t('question.scale')}
                            </span>
                            <span className="block truncate text-caption text-neutral-500">
                                {t('question.scaleSummary', {
                                    count: q.options.length,
                                    first: q.options[0]?.label ?? '',
                                    last: q.options[q.options.length - 1]?.label ?? '',
                                })}
                            </span>
                        </div>
                        <MyButton
                            buttonType="text"
                            scale="small"
                            onClick={() => setScaleOpen((o) => !o)}
                        >
                            {scaleVisible ? t('question.hideScale') : t('question.editScale')}
                        </MyButton>
                    </div>
                    {scaleVisible ? (
                        <div className="flex flex-col gap-1">
                            <MyDropdown
                                currentValue={t('question.usePreset')}
                                dropdownList={presetLabels}
                                handleChange={(label) =>
                                    set({ options: optionsFromPreset(presetFromLabel(label)) })
                                }
                                className="min-w-60"
                            />
                            <p className="text-caption text-neutral-500">{t('question.gridHint')}</p>
                        </div>
                    ) : null}
                </div>
            ) : null}

            {isChoice && (!isRating || scaleVisible) ? (
                <div className="flex flex-col gap-2">
                    <div className="flex items-center justify-between">
                        <span className="text-subtitle text-neutral-900">{t('question.options')}</span>
                        {isRating ? (
                            <span className="w-24 text-caption text-neutral-500">
                                {t('question.score')}
                            </span>
                        ) : null}
                    </div>
                    {q.options.map((o, i) => (
                        <div key={o.key} className="flex items-center gap-2">
                            <div className="min-w-0 flex-1">
                                <SurveyInput
                                    input={o.label}
                                    onChangeFunction={(e) =>
                                        setOption(o.key, { label: e.target.value })
                                    }
                                    inputPlaceholder={t('question.optionPlaceholder', { n: i + 1 })}
                                    className="sm:w-full"
                                />
                            </div>
                            {isRating ? (
                                <SurveyInput
                                    inputType="number"
                                    input={o.score === null ? '' : String(o.score)}
                                    onChangeFunction={(e) =>
                                        setOption(o.key, { score: toInt(e.target.value) })
                                    }
                                    inputPlaceholder={t('question.notCounted')}
                                    className="sm:w-24"
                                />
                            ) : null}
                            <MyButton
                                buttonType="text"
                                layoutVariant="icon"
                                scale="medium"
                                aria-label={t('question.removeOption')}
                                disable={q.options.length <= minOptions}
                                onClick={() =>
                                    set({ options: q.options.filter((x) => x.key !== o.key) })
                                }
                            >
                                <X className="size-4" />
                            </MyButton>
                        </div>
                    ))}
                    {has('needTwoOptions') || has('needOption') ? (
                        <p className="text-caption text-danger-600">
                            {has('needTwoOptions') ? t('problems.needTwoOptions') : t('problems.needOption')}
                        </p>
                    ) : null}
                    {has('optionLabel') ? (
                        <p className="text-caption text-danger-600">{t('problems.optionLabel')}</p>
                    ) : null}
                    {has('tooManyOptions') ? (
                        <p className="text-caption text-danger-600">
                            {t('problems.tooManyOptions', { max: MAX_OPTIONS })}
                        </p>
                    ) : null}
                    <div>
                        <MyButton
                            buttonType="text"
                            scale="small"
                            disable={q.options.length >= MAX_OPTIONS}
                            onClick={() => set({ options: [...q.options, newOption()] })}
                        >
                            <Plus className="me-1 size-3" />
                            {t('question.addOption')}
                        </MyButton>
                    </div>
                </div>
            ) : null}

            {q.type === 'MULTI_CHOICE' ? (
                <div className="grid gap-3 md:grid-cols-2">
                    <SurveyInput
                        label={t('question.minSelect')}
                        inputType="number"
                        input={q.minSelect === null ? '' : String(q.minSelect)}
                        onChangeFunction={(e) => set({ minSelect: toInt(e.target.value) })}
                        className="sm:w-full"
                        min={0}
                    />
                    <SurveyInput
                        label={t('question.maxSelect')}
                        inputType="number"
                        input={q.maxSelect === null ? '' : String(q.maxSelect)}
                        onChangeFunction={(e) => set({ maxSelect: toInt(e.target.value) })}
                        error={has('maxSelect') ? t('problems.maxSelect') : undefined}
                        className="sm:w-full"
                        min={1}
                    />
                </div>
            ) : null}

            {q.type === 'SCALE' ? (
                <div className="flex flex-col gap-3">
                    <div className="grid gap-3 md:grid-cols-2">
                        <SurveyInput
                            label={t('question.scaleMin')}
                            inputType="number"
                            input={String(q.scaleMin)}
                            onChangeFunction={(e) => set({ scaleMin: toInt(e.target.value) ?? 0 })}
                            className="sm:w-full"
                            min={0}
                            max={20}
                        />
                        <SurveyInput
                            label={t('question.scaleMax')}
                            inputType="number"
                            input={String(q.scaleMax)}
                            onChangeFunction={(e) => set({ scaleMax: toInt(e.target.value) ?? 0 })}
                            className="sm:w-full"
                            min={0}
                            max={20}
                        />
                        <SurveyInput
                            label={t('question.scaleMinLabel')}
                            input={q.scaleMinLabel}
                            onChangeFunction={(e) => set({ scaleMinLabel: e.target.value })}
                            className="sm:w-full"
                        />
                        <SurveyInput
                            label={t('question.scaleMaxLabel')}
                            input={q.scaleMaxLabel}
                            onChangeFunction={(e) => set({ scaleMaxLabel: e.target.value })}
                            className="sm:w-full"
                        />
                    </div>
                    {has('scaleRange') ? (
                        <p className="text-caption text-danger-600">{t('problems.scaleRange')}</p>
                    ) : null}
                </div>
            ) : null}

            {isRating ? (
                <label className="flex items-start justify-between gap-4">
                    <span className="min-w-0 flex-1">
                        <span className="block text-body text-neutral-900">{t('question.reverse')}</span>
                        <span className="block text-caption text-neutral-500">
                            {t('question.reverseHelp')}
                        </span>
                    </span>
                    <Switch
                        checked={q.reverseScored}
                        onCheckedChange={(v) => set({ reverseScored: v })}
                        aria-label={t('question.reverse')}
                    />
                </label>
            ) : null}

            {BREAKDOWN_TYPES.includes(q.type) ? (
                <label className="flex items-start justify-between gap-4">
                    <span className="min-w-0 flex-1">
                        <span className="block text-body text-neutral-900">{t('question.breakdown')}</span>
                        <span className="block text-caption text-neutral-500">
                            {t('question.breakdownHelp')}
                        </span>
                    </span>
                    <Switch
                        checked={q.breakdown}
                        onCheckedChange={(v) => set({ breakdown: v })}
                        aria-label={t('question.breakdown')}
                    />
                </label>
            ) : null}
        </div>
    );
}
