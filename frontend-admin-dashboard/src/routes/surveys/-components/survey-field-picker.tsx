import { useEffect, useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { Checkbox } from '@/components/ui/checkbox';
import { Skeleton } from '@/components/ui/skeleton';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { fetchInstituteDefaultFields } from '@/services/custom-field-mappings';
import type { DraftQuestion } from '../-utils/survey-draft';
import { isUnsupportedCustomField, questionFromCustomField } from '../-utils/survey-fields';

interface Props {
    open: boolean;
    /** Titles already in the survey, so a field is not added twice by accident. */
    existingTitles: string[];
    room: number;
    onClose: () => void;
    onAdd: (questions: DraftQuestion[]) => void;
}

/**
 * The institute's own custom fields (Settings), the same set the live-session registration
 * form picks from. Chosen fields are copied into the survey as questions.
 */
export function SurveyFieldPicker({ open, existingTitles, room, onClose, onAdd }: Props) {
    const { t } = useTranslation('survey');
    const instituteId = getCurrentInstituteId() || '';
    const [picked, setPicked] = useState<string[]>([]);

    const { data, isLoading, isError, refetch } = useQuery({
        queryKey: ['survey-institute-fields', instituteId],
        queryFn: () => fetchInstituteDefaultFields(instituteId),
        enabled: open && !!instituteId,
        staleTime: 60 * 1000,
    });

    useEffect(() => {
        if (!open) setPicked([]);
    }, [open]);

    const fields = useMemo(
        () =>
            (data ?? [])
                .filter((f) => f.status === 'ACTIVE' && f.custom_field && !f.custom_field.isHidden)
                .sort(
                    (a, b) =>
                        (a.individual_order ?? a.custom_field.formOrder ?? 0) -
                        (b.individual_order ?? b.custom_field.formOrder ?? 0)
                ),
        [data]
    );

    const have = useMemo(
        () => new Set(existingTitles.map((x) => x.trim().toLowerCase())),
        [existingTitles]
    );
    const tooMany = picked.length > room;

    const toggle = (id: string, on: boolean) =>
        setPicked((prev) => (on ? [...prev, id] : prev.filter((x) => x !== id)));

    const add = () => {
        const questions: DraftQuestion[] = [];
        for (const f of fields) {
            if (!picked.includes(f.id)) continue;
            const q = questionFromCustomField({
                fieldName: f.custom_field.fieldName,
                fieldType: f.custom_field.fieldType,
                config: f.custom_field.config,
                required: f.is_mandatory ?? f.custom_field.isMandatory,
            });
            if (q) questions.push(q);
        }
        onAdd(questions);
    };

    return (
        <MyDialog
            heading={t('fields.pickerTitle')}
            open={open}
            onOpenChange={(o) => {
                if (!o) onClose();
            }}
            dialogWidth="max-w-xl"
            footer={
                <div className="flex justify-end gap-3">
                    <MyButton buttonType="secondary" scale="medium" onClick={onClose}>
                        {t('common.cancel')}
                    </MyButton>
                    <MyButton
                        buttonType="primary"
                        scale="medium"
                        disable={picked.length === 0 || tooMany}
                        onClick={add}
                    >
                        {t('fields.pickerAdd', { count: picked.length })}
                    </MyButton>
                </div>
            }
        >
            <div className="flex flex-col gap-4">
                <p className="text-body text-neutral-500">{t('fields.pickerHelp')}</p>

                {isLoading ? (
                    <div className="flex flex-col gap-2">
                        <Skeleton className="h-12 w-full" />
                        <Skeleton className="h-12 w-full" />
                        <Skeleton className="h-12 w-full" />
                    </div>
                ) : isError ? (
                    <div className="flex flex-col items-start gap-2">
                        <p className="text-body text-danger-600">{t('fields.pickerError')}</p>
                        <MyButton buttonType="secondary" scale="small" onClick={() => void refetch()}>
                            {t('common.retry')}
                        </MyButton>
                    </div>
                ) : fields.length === 0 ? (
                    <p className="rounded-md border border-dashed border-neutral-300 px-4 py-6 text-center text-body text-neutral-500">
                        {t('fields.pickerEmpty')}
                    </p>
                ) : (
                    <ul className="flex max-h-80 flex-col divide-y divide-neutral-100 overflow-y-auto rounded-md border border-neutral-200">
                        {fields.map((f) => {
                            const name = f.custom_field.fieldName;
                            const unsupported = isUnsupportedCustomField(f.custom_field.fieldType);
                            const added = have.has(name.trim().toLowerCase());
                            const disabled = unsupported || added;
                            const required = f.is_mandatory ?? f.custom_field.isMandatory;
                            return (
                                <li key={f.id}>
                                    <label
                                        className={`flex items-center gap-3 px-4 py-3 ${
                                            disabled ? 'opacity-60' : 'cursor-pointer hover:bg-neutral-50'
                                        }`}
                                    >
                                        <Checkbox
                                            checked={picked.includes(f.id)}
                                            disabled={disabled}
                                            onCheckedChange={(v) => toggle(f.id, v === true)}
                                            aria-label={name}
                                        />
                                        <span className="min-w-0 flex-1">
                                            <span className="block truncate text-body text-neutral-900">
                                                {name}
                                            </span>
                                            <span className="block text-caption text-neutral-500">
                                                {unsupported
                                                    ? t('fields.pickerUnavailable')
                                                    : added
                                                      ? t('fields.pickerAlreadyAdded')
                                                      : f.custom_field.fieldType}
                                            </span>
                                        </span>
                                        {required && !disabled ? (
                                            <span className="text-caption text-neutral-500">
                                                {t('fields.pickerRequired')}
                                            </span>
                                        ) : null}
                                    </label>
                                </li>
                            );
                        })}
                    </ul>
                )}
                {tooMany ? (
                    <p className="text-caption text-danger-600">{t('bulk.tooMany', { room })}</p>
                ) : null}
            </div>
        </MyDialog>
    );
}
