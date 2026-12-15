/**
 * EditFormResponseDialog — edits the answers on one lead form response (the
 * Form Response card on the Lead Profile tab).
 *
 * Writes through the existing lead-profile endpoint. Only answers that changed
 * are sent. When a changed answer is the lead's own phone / email / name (its old
 * value equals the stored one — see {@link buildIdentitySync}), the same request
 * also moves the auth user and this enquiry's `parent_mobile`, and the backend
 * mirrors the auth fields onto the learner's `student` rows — so Overview, lead
 * lists, Check Lead, calls and the Students list all show the new value. Parts
 * left out of the request are untouched by the backend.
 */

import { useEffect, useMemo, useRef, useState } from 'react';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { PencilSimple, X } from '@phosphor-icons/react';
import { getCountryCallingCode, type CountryCode } from 'libphonenumber-js';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { UPDATE_LEAD_PROFILE } from '@/constants/urls';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { MyInput } from '@/components/design-system/input';
import PhoneNumberInput from '@/components/design-system/phone-number-input';
import { getPreferredPhoneCountries } from '@/services/domain-routing';
import { isBlankPhone, isValidPhoneValue } from '@/lib/phone-validation';
import { Form, FormControl, FormField, FormItem } from '@/components/ui/form';
import { invalidateLeadCaches } from '@/hooks/use-invalidate-lead-caches';
import { studentDetailsKey } from '@/services/get-student-details';
import {
    audienceLeadKey,
    fetchAudienceLeadByResponseId,
} from '@/routes/audience-manager/list/-services/get-recent-leads';
import SelectField from '@/components/design-system/select-field';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { recentLeadResponseFields } from '@/components/shared/leads/lead-view-model';
import { getCampaignById } from '../../-services/get-campaign-by-id';
import { parseCustomFieldsFromJson } from '../../-utils/lead-bulk-import-utils';
import { parseFieldOptions } from '../../-utils/parseFieldOptions';
import { isMultiSelectType } from '../../-utils/format-custom-field-value';
import { buildIdentitySync, type IdentitySync } from '../../-utils/form-response-identity';
import { useNameSplitSetting } from '@/hooks/use-name-split-setting';
import { findNameFields } from '@/lib/name-split';
import type { LeadResponseField } from './lead-form-response-card';

/** A field in the dialog: an answer, or a form field the lead left blank. */
type DialogField = LeadResponseField & {
    /** A single-choice field's options (shown as a dropdown); absent for other fields. */
    options?: string[];
};

// Answered with one choice from a list. Multi-select answers are not editable here.
const SINGLE_CHOICE_TYPES = new Set(['dropdown', 'select', 'radio']);

/** The options to offer: the field's own, plus the current answer when it is no
 *  longer one of them (so the dropdown never shows it as blank). */
const choicesFor = (options: string[], current?: string | null) => {
    const values = current && !options.includes(current) ? [current, ...options] : options;
    return values.map((value) => ({ _id: value, value, label: value }));
};

const formSchema = z.object({ answers: z.record(z.string()) });
type FormValues = z.infer<typeof formSchema>;

/** Attachments are uploads and multi-select answers are JSON arrays — a text box would corrupt both. */
export const isEditableResponseField = (field: LeadResponseField) => {
    const type = (field.type ?? '').toLowerCase();
    return type !== 'file' && !isMultiSelectType(field.type);
};

/**
 * Returns true when this form-response row holds a phone number — either by
 * field type or by a name that looks like phone/mobile. We accept the loose name
 * match because campaign authors sometimes pick a generic "text" field for the
 * phone column.
 */
export const isPhoneField = (field: LeadResponseField): boolean => {
    const fieldType = (field.type ?? '').toLowerCase().trim();
    if (fieldType === 'phone' || fieldType === 'mobile' || fieldType === 'telephone') return true;
    const n = (field.name ?? '').toLowerCase();
    return /\bphone\b|\bmobile\b|\btelephone\b/.test(n);
};

const phoneDigits = (value?: string | null) => (value ?? '').replace(/\D/g, '');

/**
 * Seeds a stored phone answer into the country-code input. The widget reads the
 * dial code from the value's own leading digits, so a bare "9876543210" would
 * show as +98 — give a bare 10-digit number the institute's default dial code.
 */
const toPhoneInputValue = (raw: string | null, defaultCountry: string): string => {
    const digits = phoneDigits(raw);
    if (digits.length !== 10 || (raw ?? '').trim().startsWith('+')) return digits;
    try {
        return `${getCountryCallingCode(defaultCountry.toUpperCase() as CountryCode)}${digits}`;
    } catch {
        return digits;
    }
};

export interface FormResponseSaved {
    /** Every answer that changed (custom field id → new value). */
    changed: Record<string, string>;
    /** The identity copies that followed the edit. */
    sync: IdentitySync;
    /** Form fields the lead had left blank that now have an answer, so the card can
     *  list them (it only knew the answered fields). */
    added?: LeadResponseField[];
}

interface EditFormResponseDialogProps {
    responseId: string;
    /** The lead's user id — scopes the Overview / lead cache refresh. */
    leadUserId: string | null;
    fields: LeadResponseField[];
    onSaved?: (saved: FormResponseSaved) => void;
}

export const EditFormResponseDialog = ({
    responseId,
    leadUserId,
    fields,
    onSaved,
}: EditFormResponseDialogProps) => {
    const { t } = useTranslation('audienceManagerLeadFormResponseCard');
    const queryClient = useQueryClient();
    const [open, setOpen] = useState(false);
    const [checking, setChecking] = useState(false);

    // On open, load the lead (for its list) and that list's form, so every field on the
    // form is offered, not only the ones the lead answered.
    const instituteId = getCurrentInstituteId() ?? '';
    const leadQuery = useQuery({
        queryKey: audienceLeadKey(responseId),
        queryFn: () => fetchAudienceLeadByResponseId(responseId),
        enabled: open && !!responseId,
        staleTime: 0,
    });
    const audienceId = leadQuery.data?.audience_id ?? '';
    const listFormQuery = useQuery({
        queryKey: ['lead-edit-list-form', instituteId, audienceId],
        queryFn: () => getCampaignById(instituteId, audienceId),
        enabled: open && !!instituteId && !!audienceId,
        staleTime: 60_000,
    });
    const fieldsLoading =
        open && (leadQuery.isLoading || (!!audienceId && listFormQuery.isLoading));

    // The form's fields in form order, each with its answer (or blank), then answers to
    // fields no longer on the form. Until the form loads (or if it can't), just `fields`.
    const allFields = useMemo<DialogField[]>(() => {
        const formFields = parseCustomFieldsFromJson(
            listFormQuery.data?.institute_custom_fields
                ? JSON.stringify(listFormQuery.data.institute_custom_fields)
                : undefined
        );
        if (formFields.length === 0) return fields;
        const answerById = new Map(fields.map((f) => [f.id, f]));
        const freshAnswers = leadQuery.data ? recentLeadResponseFields(leadQuery.data) : [];
        const freshById = new Map(freshAnswers.map((f) => [f.id, f]));
        const seen = new Set<string>();
        const result: DialogField[] = [];
        formFields.forEach((ff) => {
            if (seen.has(ff.id)) return;
            seen.add(ff.id);
            const answer = answerById.get(ff.id);
            const type = answer?.type ?? ff.fieldType;
            const options = SINGLE_CHOICE_TYPES.has((ff.fieldType ?? '').toLowerCase().trim())
                ? parseFieldOptions(ff.config)
                : [];
            result.push({
                id: ff.id,
                name: answer?.name ?? ff.fieldName,
                type,
                rawValue: answer?.rawValue ?? freshById.get(ff.id)?.rawValue ?? null,
                ...(options.length > 0 ? { options } : {}),
            });
        });
        fields.forEach((f) => {
            if (seen.has(f.id)) return;
            seen.add(f.id);
            result.push(f);
        });
        return result;
    }, [fields, leadQuery.data, listFormQuery.data]);

    const editable = allFields.filter(isEditableResponseField);
    // Split names: editing First / Last Name renames the lead to "First Last".
    const { setting: nameSplit } = useNameSplitSetting();
    const nameFieldIds = useMemo(() => {
        if (!nameSplit.enabled) return undefined;
        const { first, last } = findNameFields(editable, nameSplit);
        return first && last ? { firstId: first.id, lastId: last.id } : undefined;
    }, [editable, nameSplit]);
    // What each box opened with — a phone box shows its number with a dial code.
    const seeded = useRef<Record<string, string>>({});
    // Whether this opening has been seeded yet (later seeds keep what was typed).
    const seededThisOpen = useRef(false);
    const hasReadOnly = editable.length < allFields.length;

    const form = useForm<FormValues>({
        resolver: zodResolver(formSchema),
        defaultValues: { answers: {} },
    });
    // Live answers, so a dropdown's clear button knows whether there is anything to clear.
    const liveAnswers = form.watch('answers');

    // Re-seed on every open so a cancelled edit never lingers. Runs again when the
    // form's fields arrive; keepDirtyValues keeps anything already typed.
    useEffect(() => {
        if (!open) {
            seededThisOpen.current = false;
            return;
        }
        const { defaultCountry } = getPreferredPhoneCountries();
        const answers: Record<string, string> = {};
        editable.forEach((f) => {
            answers[f.id] = isPhoneField(f)
                ? toPhoneInputValue(f.rawValue, defaultCountry)
                : f.rawValue ?? '';
        });
        seeded.current = answers;
        form.reset({ answers }, { keepDirtyValues: seededThisOpen.current });
        seededThisOpen.current = true;
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [open, allFields]);

    const mutation = useMutation({
        mutationFn: ({ changed, sync }: FormResponseSaved) =>
            authenticatedAxiosInstance.put(UPDATE_LEAD_PROFILE(responseId), {
                // Omitted parts are left alone by the backend — never send an empty
                // user_details, or it rewrites the auth user for nothing.
                ...(Object.keys(sync.userDetails).length > 0 && {
                    user_details: sync.userDetails,
                }),
                ...(sync.parentMobile && { parent_mobile: sync.parentMobile }),
                custom_field_values: Object.entries(changed).map(([custom_field_id, value]) => ({
                    source_type: 'AUDIENCE_RESPONSE',
                    source_id: responseId,
                    custom_field_id,
                    value,
                })),
            }),
        onSuccess: (_data, saved) => {
            toast.success(t('editDialog.updateSuccess'));
            onSaved?.(saved);
            queryClient.invalidateQueries({ queryKey: audienceLeadKey(responseId) });
            queryClient.invalidateQueries({ queryKey: ['leads'] });
            if (leadUserId) {
                // Lists, contacts, Check Lead, Overview and the Students list.
                invalidateLeadCaches(queryClient, leadUserId);
                queryClient.invalidateQueries({ queryKey: studentDetailsKey(leadUserId) });
                queryClient.invalidateQueries({ queryKey: ['students'] });
            }
            setOpen(false);
        },
        onError: (error: unknown) =>
            // A new phone/email that another lead already owns comes back as a 409.
            toast.error(
                (error as { response?: { data?: { ex?: string } } })?.response?.data?.ex ??
                    t('editDialog.updateError')
            ),
    });

    const onSubmit = async (values: FormValues) => {
        const changed: Record<string, string> = {};
        const badPhones: string[] = [];
        editable.forEach((f) => {
            const value = (values.answers[f.id] ?? '').trim();
            if (!isPhoneField(f)) {
                if (value !== (f.rawValue ?? '')) changed[f.id] = value;
                return;
            }
            // Saved as dial code + number ("919876543210"), the stored format.
            // A box left with only the dial code is an empty answer.
            const next = isBlankPhone(value) ? '' : phoneDigits(value);
            if (next === phoneDigits(seeded.current[f.id])) return;
            if (next && !isValidPhoneValue(next)) badPhones.push(f.id);
            changed[f.id] = next;
        });
        if (badPhones.length > 0) {
            badPhones.forEach((fieldId) =>
                form.setError(`answers.${fieldId}` as const, {
                    message: t('editDialog.invalid.phoneFormat'),
                })
            );
            return;
        }
        if (Object.keys(changed).length === 0) {
            setOpen(false);
            return;
        }

        // Compare against the stored identity as it is now, not the row the list
        // loaded earlier.
        setChecking(true);
        let sync: IdentitySync;
        try {
            const lead = await queryClient.fetchQuery({
                queryKey: audienceLeadKey(responseId),
                queryFn: () => fetchAudienceLeadByResponseId(responseId),
                staleTime: 0,
            });
            sync = buildIdentitySync(editable, changed, {
                fullName: lead.user?.full_name,
                email: lead.user?.email,
                mobile: lead.user?.mobile_number,
                parentMobile: lead.parent_mobile,
            }, nameFieldIds);
        } catch {
            toast.error(t('editDialog.updateError'));
            return;
        } finally {
            setChecking(false);
        }

        if (sync.invalid.length > 0) {
            sync.invalid.forEach(({ fieldId, kind }) =>
                form.setError(`answers.${fieldId}` as const, {
                    message: t(`editDialog.invalid.${kind}`),
                })
            );
            return;
        }
        // Blank form fields that got an answer, so the card can show them too.
        const knownIds = new Set(fields.map((f) => f.id));
        const added = editable
            .filter((f) => !knownIds.has(f.id) && (changed[f.id] ?? '') !== '')
            .map(({ id, name, type }) => ({ id, name, type, rawValue: changed[id] ?? '' }));
        mutation.mutate({ changed, sync, added });
    };

    if (editable.length === 0) return null;

    const footer = (
        <div className="flex w-full items-center justify-end gap-3">
            <MyButton
                type="button"
                buttonType="secondary"
                scale="medium"
                onClick={() => setOpen(false)}
            >
                {t('editDialog.cancel')}
            </MyButton>
            <MyButton
                type="button"
                buttonType="primary"
                scale="medium"
                disable={mutation.isPending || checking}
                onClick={() => form.handleSubmit(onSubmit)()}
            >
                {mutation.isPending || checking ? t('editDialog.saving') : t('editDialog.save')}
            </MyButton>
        </div>
    );

    return (
        <MyDialog
            trigger={
                <MyButton type="button" buttonType="text" scale="small">
                    <PencilSimple className="size-3.5" />
                    {t('editDialog.edit')}
                </MyButton>
            }
            heading={t('editDialog.dialogHeading')}
            open={open}
            onOpenChange={setOpen}
            footer={footer}
            dialogWidth="max-w-lg"
        >
            <Form {...form}>
                <form onSubmit={form.handleSubmit(onSubmit)} className="flex flex-col gap-4">
                    <p className="text-caption text-neutral-500">{t('editDialog.helper')}</p>
                    {fieldsLoading && (
                        <p className="text-caption text-neutral-500">
                            {t('editDialog.loadingFields')}
                        </p>
                    )}
                    {editable.map((f) =>
                        f.options && !isPhoneField(f) ? (
                            // The clear button sets the answer back to blank, which the
                            // dropdown itself can't do once a value is picked.
                            <div key={f.id} className="flex items-end gap-2">
                                <SelectField
                                    control={form.control}
                                    name={`answers.${f.id}`}
                                    label={f.name}
                                    options={choicesFor(f.options, f.rawValue)}
                                    className="w-full min-w-0 flex-1 sm:w-full"
                                    labelStyle="w-full"
                                />
                                <MyButton
                                    type="button"
                                    buttonType="secondary"
                                    scale="medium"
                                    layoutVariant="icon"
                                    className="shrink-0"
                                    aria-label={t('editDialog.clearField', { field: f.name })}
                                    title={t('editDialog.clearField', { field: f.name })}
                                    disable={!liveAnswers?.[f.id]}
                                    onClick={() =>
                                        form.setValue(`answers.${f.id}` as const, '', {
                                            shouldDirty: true,
                                        })
                                    }
                                >
                                    <X className="size-4" />
                                </MyButton>
                            </div>
                        ) : (
                            <FormField
                                key={f.id}
                                control={form.control}
                                name={`answers.${f.id}` as const}
                                render={({ field }) => (
                                    <FormItem>
                                        <FormControl>
                                            {isPhoneField(f) ? (
                                                <PhoneNumberInput
                                                    name={f.id}
                                                    label={f.name}
                                                    placeholder={f.name}
                                                    value={field.value ?? ''}
                                                    onChange={(_name, phone) => {
                                                        form.clearErrors(
                                                            `answers.${f.id}` as const
                                                        );
                                                        field.onChange(phone);
                                                    }}
                                                    error={
                                                        form.formState.errors.answers?.[f.id]
                                                            ?.message
                                                    }
                                                    // Checked on save, against changed answers only —
                                                    // an untouched legacy number must not block saving.
                                                    validate={false}
                                                />
                                            ) : (
                                                <MyInput
                                                    label={f.name}
                                                    inputType="text"
                                                    inputPlaceholder={f.name}
                                                    input={field.value ?? ''}
                                                    onChangeFunction={(e) =>
                                                        field.onChange(e.target.value)
                                                    }
                                                    error={
                                                        form.formState.errors.answers?.[f.id]
                                                            ?.message
                                                    }
                                                    size="large"
                                                    className="w-full"
                                                />
                                            )}
                                        </FormControl>
                                    </FormItem>
                                )}
                            />
                        )
                    )}
                    {hasReadOnly && (
                        <p className="text-caption text-neutral-400">{t('editDialog.readOnly')}</p>
                    )}
                </form>
            </Form>
        </MyDialog>
    );
};

export default EditFormResponseDialog;
