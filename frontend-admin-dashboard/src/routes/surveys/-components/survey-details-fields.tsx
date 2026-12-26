import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { DotsSixVertical, Plus } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { Sortable, SortableDragHandle, SortableItem } from '@/components/ui/sortable';
import { AddCustomFieldDialog } from '@/components/common/custom-fields/AddCustomFieldDialog';
import { FormFieldRow, FormFieldRowHeader } from '@/components/common/custom-fields/FormFieldRow';
import type { CustomFieldType } from '@/services/custom-field-settings';
import {
    CHOICE_TYPES,
    cloneQuestion,
    moveItem,
    type DraftProblem,
    type DraftQuestion,
    type DraftSection,
} from '../-utils/survey-draft';
import { fieldTypeOf, questionFromDialog } from '../-utils/survey-fields';

/** Everything the dialog offers except file upload, which a survey cannot collect. */
const SUPPORTED_TYPES: CustomFieldType[] = [
    'text',
    'textarea',
    'number',
    'email',
    'url',
    'date',
    'phone',
    'dropdown',
    'radio',
    'multi_select',
    'checkbox',
];

interface Props {
    section: DraftSection;
    onChange: (section: DraftSection) => void;
    problems: DraftProblem[];
    atLimit: boolean;
}

/**
 * Who the person is: the same registration-form builder the live-class and assessment forms
 * use (field rows, Required switch, drag to reorder, "Add Custom Field").
 */
export function SurveyDetailsFields({ section, onChange, problems, atLimit }: Props) {
    const { t } = useTranslation('survey');
    const [editingKey, setEditingKey] = useState<string | null>(null);
    const fields = section.questions;
    const editing = fields.find((q) => q.key === editingKey);

    const setFields = (questions: DraftQuestion[]) => onChange({ ...section, questions });
    const replace = (next: DraftQuestion) =>
        setFields(fields.map((q) => (q.key === next.key ? next : q)));
    const names = fields.map((q) => q.title);

    return (
        <div className="flex flex-col gap-3 rounded-lg border border-neutral-200 bg-white p-4">
            <div className="flex flex-col">
                <h2 className="text-subtitle font-semibold text-neutral-800">
                    {t('details.title')}
                </h2>
                <p className="text-caption text-neutral-500">{t('details.subtitle')}</p>
            </div>

            {fields.length > 0 ? <FormFieldRowHeader /> : null}
            <Sortable
                value={fields.map((q) => ({ id: q.key }))}
                onMove={({ activeIndex, overIndex }) =>
                    setFields(moveItem(fields, activeIndex, overIndex - activeIndex))
                }
            >
                <div className="flex flex-col gap-3">
                    {fields.map((q, index) => {
                        const problem = problems.find((p) => p.questionKey === q.key);
                        return (
                            <SortableItem key={q.key} value={q.key} asChild>
                                <div className="flex flex-col gap-1">
                                    <FormFieldRow
                                        position={index + 1}
                                        name={q.title}
                                        type={fieldTypeOf(q)}
                                        isRequired={q.required}
                                        isEditing={editingKey === q.key}
                                        onToggleRequired={() =>
                                            replace({ ...q, required: !q.required })
                                        }
                                        onEdit={() => setEditingKey(q.key)}
                                        onDuplicate={
                                            atLimit
                                                ? undefined
                                                : () =>
                                                      setFields([
                                                          ...fields.slice(0, index + 1),
                                                          {
                                                              ...cloneQuestion(q),
                                                              title: t('details.copyOf', {
                                                                  name: q.title,
                                                              }),
                                                          },
                                                          ...fields.slice(index + 1),
                                                      ])
                                        }
                                        onDelete={() =>
                                            setFields(fields.filter((x) => x.key !== q.key))
                                        }
                                        dragHandle={
                                            <SortableDragHandle
                                                variant="ghost"
                                                size="icon"
                                                className="cursor-grab"
                                            >
                                                <DotsSixVertical size={18} />
                                            </SortableDragHandle>
                                        }
                                    />
                                    {problem ? (
                                        <p className="px-3 text-caption text-danger-600">
                                            {t(`problems.${problem.code}`)}
                                        </p>
                                    ) : null}
                                </div>
                            </SortableItem>
                        );
                    })}
                </div>
            </Sortable>

            {atLimit ? null : (
                <div>
                    <AddCustomFieldDialog
                        answerOnly
                        supportedTypes={SUPPORTED_TYPES}
                        existingFieldNames={names}
                        trigger={
                            <MyButton type="button" buttonType="secondary" scale="medium">
                                <Plus className="me-1 size-4" />
                                {t('details.add')}
                            </MyButton>
                        }
                        onAddField={(type, name, _oldKey, options, config) => {
                            const added = questionFromDialog(type, name, options, config);
                            if (added) setFields([...fields, added]);
                        }}
                    />
                </div>
            )}

            {/* Editing reuses the add dialog, prefilled; keyed so another field re-fills it. */}
            {editing ? (
                <AddCustomFieldDialog
                    key={editing.key}
                    mode="edit"
                    open
                    answerOnly
                    supportedTypes={SUPPORTED_TYPES}
                    onOpenChange={(open) => {
                        if (!open) setEditingKey(null);
                    }}
                    existingFieldNames={names}
                    initialField={{
                        type: fieldTypeOf(editing),
                        name: editing.title,
                        options: CHOICE_TYPES.includes(editing.type)
                            ? editing.options.map((o) => o.label)
                            : [],
                        isRequired: editing.required,
                        config: editing.helpText ? { helpText: editing.helpText } : {},
                    }}
                    onAddField={(type, name, _oldKey, options, config) => {
                        const next = questionFromDialog(type, name, options, config, editing);
                        if (next) replace(next);
                        setEditingKey(null);
                    }}
                />
            ) : null}
        </div>
    );
}
