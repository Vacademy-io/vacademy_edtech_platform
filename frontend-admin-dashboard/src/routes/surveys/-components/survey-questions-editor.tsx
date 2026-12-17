import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ArrowDown, ArrowUp, ListPlus, Plus, Trash } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { MyDropdown } from '@/components/design-system/dropdown';
import { SurveyInput } from './survey-bits';
import { Switch } from '@/components/ui/switch';
import { Textarea } from '@/components/ui/textarea';
import {
    MAX_QUESTIONS,
    QUESTION_TYPES,
    RATING_PRESET_IDS,
    cloneQuestion,
    moveItem,
    newQuestion,
    newSection,
    optionsFromPreset,
    type DraftProblem,
    type DraftQuestion,
    type DraftSection,
    type RatingPresetId,
} from '../-utils/survey-draft';
import type { SurveyQuestionType } from '../-types/survey-types';
import { SurveyDetailsFields } from './survey-details-fields';
import { SurveyQuestionCard } from './survey-question-card';

interface Props {
    sections: DraftSection[];
    onChange: (sections: DraftSection[]) => void;
    problems: DraftProblem[];
    totalQuestions: number;
}

/** The sections of the survey and the questions inside each. */
export function SurveyQuestionsEditor({ sections, onChange, problems, totalQuestions }: Props) {
    const { t } = useTranslation('survey');
    const [bulkFor, setBulkFor] = useState<string | null>(null);
    // The registration form is its own block above the question sections.
    const details = sections.find((s) => s.kind === 'DETAILS');
    const questionSections = sections.filter((s) => s.kind !== 'DETAILS');
    const changeQuestionSections = (next: DraftSection[]) =>
        onChange(details ? [details, ...next] : next);

    const typeLabels = QUESTION_TYPES.map((type) => t(`type.${type}`));
    const typeFromLabel = (label: string): SurveyQuestionType =>
        QUESTION_TYPES.find((type) => t(`type.${type}`) === label) ?? 'SINGLE_CHOICE';

    const patchSection = (key: string, patch: Partial<DraftSection>) =>
        onChange(sections.map((s) => (s.key === key ? { ...s, ...patch } : s)));

    const setQuestions = (key: string, questions: DraftQuestion[]) =>
        patchSection(key, { questions });

    const atLimit = totalQuestions >= MAX_QUESTIONS;

    return (
        <div className="flex flex-col gap-6">
            {details ? (
                <SurveyDetailsFields
                    section={details}
                    onChange={(next) =>
                        onChange(sections.map((s) => (s.key === next.key ? next : s)))
                    }
                    problems={problems.filter((p) => p.sectionKey === details.key)}
                    atLimit={atLimit}
                />
            ) : null}

            {questionSections.map((section, si) => {
                const sectionProblems = problems.filter((p) => p.sectionKey === section.key);
                return (
                    <div key={section.key} className="flex flex-col gap-3">
                        <div className="flex flex-col gap-3 rounded-lg border border-primary-200 bg-primary-50/40 p-4">
                            <div className="flex items-center gap-2">
                                <span className="text-caption font-semibold uppercase text-primary-500">
                                    {t('section.label', {
                                        n: si + 1,
                                        total: questionSections.length,
                                    })}
                                </span>
                                <span className="flex-1" />
                                <MyButton
                                    buttonType="text"
                                    layoutVariant="icon"
                                    scale="medium"
                                    aria-label={t('section.moveUp')}
                                    disable={si === 0}
                                    onClick={() =>
                                        changeQuestionSections(moveItem(questionSections, si, -1))
                                    }
                                >
                                    <ArrowUp className="size-4" />
                                </MyButton>
                                <MyButton
                                    buttonType="text"
                                    layoutVariant="icon"
                                    scale="medium"
                                    aria-label={t('section.moveDown')}
                                    disable={si === questionSections.length - 1}
                                    onClick={() =>
                                        changeQuestionSections(moveItem(questionSections, si, 1))
                                    }
                                >
                                    <ArrowDown className="size-4" />
                                </MyButton>
                                <MyButton
                                    buttonType="text"
                                    layoutVariant="icon"
                                    scale="medium"
                                    aria-label={t('section.delete')}
                                    disable={questionSections.length <= 1}
                                    onClick={() =>
                                        onChange(sections.filter((s) => s.key !== section.key))
                                    }
                                >
                                    <Trash className="size-4 text-danger-600" />
                                </MyButton>
                            </div>
                            <SurveyInput
                                label={t('section.title')}
                                input={section.title}
                                onChangeFunction={(e) =>
                                    patchSection(section.key, { title: e.target.value })
                                }
                                error={
                                    sectionProblems.some((p) => p.code === 'sectionTitle')
                                        ? t('problems.sectionTitle')
                                        : undefined
                                }
                                required
                                className="sm:w-full"
                            />
                            <SurveyInput
                                label={t('section.description')}
                                input={section.description}
                                onChangeFunction={(e) =>
                                    patchSection(section.key, { description: e.target.value })
                                }
                                inputPlaceholder={t('section.descriptionPlaceholder')}
                                className="sm:w-full"
                            />
                        </div>

                        {section.questions.length === 0 ? (
                            <p className="rounded-md border border-dashed border-neutral-300 bg-white px-4 py-6 text-center text-body text-neutral-500">
                                {t('section.empty')}
                            </p>
                        ) : null}

                        {section.questions.map((q, qi) => (
                            <SurveyQuestionCard
                                key={q.key}
                                q={q}
                                index={qi}
                                isFirst={qi === 0}
                                isLast={qi === section.questions.length - 1}
                                problems={problems
                                    .filter((p) => p.questionKey === q.key)
                                    .map((p) => p.code)}
                                onChange={(next) =>
                                    setQuestions(
                                        section.key,
                                        section.questions.map((x) => (x.key === q.key ? next : x))
                                    )
                                }
                                onMove={(delta) =>
                                    setQuestions(
                                        section.key,
                                        moveItem(section.questions, qi, delta)
                                    )
                                }
                                onDuplicate={() =>
                                    setQuestions(section.key, [
                                        ...section.questions.slice(0, qi + 1),
                                        cloneQuestion(q),
                                        ...section.questions.slice(qi + 1),
                                    ])
                                }
                                onDelete={() =>
                                    setQuestions(
                                        section.key,
                                        section.questions.filter((x) => x.key !== q.key)
                                    )
                                }
                            />
                        ))}

                        <div className="flex flex-wrap items-center gap-4">
                            {atLimit ? (
                                <p className="text-caption text-neutral-500">
                                    {t('section.limit', { max: MAX_QUESTIONS })}
                                </p>
                            ) : (
                                <>
                                    <MyDropdown
                                        dropdownList={typeLabels}
                                        handleChange={(label) =>
                                            setQuestions(section.key, [
                                                ...section.questions,
                                                newQuestion(typeFromLabel(label)),
                                            ])
                                        }
                                    >
                                        <span className="inline-flex items-center gap-1 text-body font-semibold text-primary-500">
                                            <Plus className="size-4" />
                                            {t('section.addQuestion')}
                                        </span>
                                    </MyDropdown>
                                    <MyButton
                                        buttonType="text"
                                        scale="medium"
                                        onClick={() => setBulkFor(section.key)}
                                    >
                                        <ListPlus className="me-1 size-4" />
                                        {t('section.addStatements')}
                                    </MyButton>
                                </>
                            )}
                        </div>
                    </div>
                );
            })}

            <div>
                <MyButton
                    buttonType="secondary"
                    scale="medium"
                    onClick={() => onChange([...sections, newSection()])}
                >
                    <Plus className="me-1 size-4" />
                    {t('section.add')}
                </MyButton>
            </div>

            <BulkStatementsDialog
                open={bulkFor !== null}
                room={MAX_QUESTIONS - totalQuestions}
                onClose={() => setBulkFor(null)}
                onAdd={(questions) => {
                    if (bulkFor) {
                        const target = sections.find((s) => s.key === bulkFor);
                        if (target) setQuestions(bulkFor, [...target.questions, ...questions]);
                    }
                    setBulkFor(null);
                }}
            />
        </div>
    );
}

/**
 * Paste a list of statements, one per line, and get one rating question for
 * each, all on the same scale so they are drawn as a single grid.
 */
function BulkStatementsDialog({
    open,
    room,
    onClose,
    onAdd,
}: {
    open: boolean;
    room: number;
    onClose: () => void;
    onAdd: (questions: DraftQuestion[]) => void;
}) {
    const { t } = useTranslation('survey');
    const [text, setText] = useState('');
    const [preset, setPreset] = useState<RatingPresetId>('agree5');
    const [required, setRequired] = useState(true);

    const lines = text
        .split('\n')
        .map((l) => l.trim())
        .filter(Boolean);
    const tooMany = lines.length > room;

    const presetLabels = RATING_PRESET_IDS.map((id) => t(`preset.${id}`));
    const presetFromLabel = (label: string): RatingPresetId =>
        RATING_PRESET_IDS.find((id) => t(`preset.${id}`) === label) ?? 'agree5';

    const reset = () => {
        setText('');
        setPreset('agree5');
        setRequired(true);
    };

    const add = () => {
        onAdd(
            lines.map((title) => ({
                ...newQuestion('RATING'),
                title,
                required,
                options: optionsFromPreset(preset),
            }))
        );
        reset();
    };

    return (
        <MyDialog
            heading={t('bulk.title')}
            open={open}
            onOpenChange={(o) => {
                if (!o) {
                    reset();
                    onClose();
                }
            }}
            dialogWidth="max-w-xl"
            footer={
                <div className="flex justify-end gap-3">
                    <MyButton
                        buttonType="secondary"
                        scale="medium"
                        onClick={() => {
                            reset();
                            onClose();
                        }}
                    >
                        {t('common.cancel')}
                    </MyButton>
                    <MyButton
                        buttonType="primary"
                        scale="medium"
                        disable={lines.length === 0 || tooMany}
                        onClick={add}
                    >
                        {t('bulk.add', { count: lines.length })}
                    </MyButton>
                </div>
            }
        >
            <div className="flex flex-col gap-4">
                <p className="text-body text-neutral-500">{t('bulk.help')}</p>
                <Textarea
                    value={text}
                    onChange={(e) => setText(e.target.value)}
                    rows={8}
                    aria-label={t('bulk.title')}
                    placeholder={t('bulk.placeholder')}
                />
                {tooMany ? (
                    <p className="text-caption text-danger-600">{t('bulk.tooMany', { room })}</p>
                ) : null}
                <div className="flex flex-col gap-1">
                    <span className="text-subtitle text-neutral-900">{t('question.scale')}</span>
                    <MyDropdown
                        currentValue={t(`preset.${preset}`)}
                        dropdownList={presetLabels}
                        handleChange={(label) => setPreset(presetFromLabel(label))}
                        className="min-w-60"
                    />
                </div>
                <label className="flex items-center justify-between gap-4 text-body text-neutral-900">
                    {t('question.required')}
                    <Switch
                        checked={required}
                        onCheckedChange={setRequired}
                        aria-label={t('question.required')}
                    />
                </label>
            </div>
        </MyDialog>
    );
}
