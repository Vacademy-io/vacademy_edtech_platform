import { useCanEditLeadProfile } from './use-can-edit-lead-profile';
import { toDateInputValue } from './date-of-birth';
import { studentDetailsKey, useGetStudentDetails } from '@/services/get-student-details';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { MyInput } from '@/components/design-system/input';
import PhoneInputField from '@/components/design-system/phone-input-field';
import { FormControl, FormField, FormItem } from '@/components/ui/form';
import { zodResolver } from '@hookform/resolvers/zod';
import { useForm, FormProvider } from 'react-hook-form';
import { z } from 'zod';
import { useEffect, useMemo, useRef, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { UPDATE_LEAD_PROFILE } from '@/constants/urls';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { recentLeadResponseFields } from '@/components/shared/leads/lead-view-model';
import {
    audienceLeadKey,
    fetchAudienceLeadByResponseId,
} from '@/routes/audience-manager/list/-services/get-recent-leads';
import { getCampaignById } from '@/routes/audience-manager/list/-services/get-campaign-by-id';
import { parseCustomFieldsFromJson } from '@/routes/audience-manager/list/-utils/lead-bulk-import-utils';
import { parseFieldOptions } from '@/routes/audience-manager/list/-utils/parseFieldOptions';
import SelectField from '@/components/design-system/select-field';
import { useStudentSidebar } from '@/routes/manage-students/students-list/-context/selected-student-sidebar-context';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { useNameSplitSetting } from '@/hooks/use-name-split-setting';
import { composeName, withKnownLast } from '@/lib/name-split';
import { FirstLastNameInputs } from '@/components/common/name-split/FirstLastNameInputs';
import {
    MapPin,
    PencilSimple,
    UserCircle,
    Phone,
    UsersThree,
    SlidersHorizontal,
    X,
    type Icon as PhosphorIcon,
} from '@phosphor-icons/react';

// A lead is read from auth-users (name/email/mobile) + audience_response.parent_*
// (guardian) + custom field answers. This dialog edits exactly those — nothing the
// lead doesn't have (no enrollment/student fields). Branch into it from the shared
// sidebar when the selected row carries a `_response_id` (i.e. it's a lead).
//
// Additional Details lists every field on the lead's list form, answered or not, so
// an admin can fill in what the lead left blank. Answers to fields no longer on the
// form are still listed after them.

// `emailRequired`: a lead that has an email must keep one (a blank email is not sent,
// so clearing it would silently do nothing). A lead that came in with only a phone
// number (Lead Agent, phone-only forms) may stay without one.
const buildEditLeadFormSchema = (t: TFunction, emailRequired: boolean) =>
    z.object({
        full_name: z.string().min(1, t('validation.required')),
        email: emailRequired
            ? z.string().email(t('validation.invalidEmail'))
            : z.string().email(t('validation.invalidEmail')).optional().or(z.literal('')),
        contact_number: z.string().optional().or(z.literal('')),
        date_of_birth: z.string().optional(),
        gender: z.string().optional(),
        address_line: z.string().max(255).optional(),
        city: z.string().max(255).optional(),
        pin_code: z.string().max(10).optional(),
        guardian_name: z.string().optional(),
        guardian_mobile: z.string().optional(),
        guardian_email: z
            .string()
            .email(t('validation.invalidEmailShort'))
            .optional()
            .or(z.literal('')),
        custom_fields: z.record(z.string()).optional(),
    });

type EditLeadFormValues = {
    full_name: string;
    email?: string;
    contact_number?: string;
    date_of_birth?: string;
    gender?: string;
    address_line?: string;
    city?: string;
    pin_code?: string;
    guardian_name?: string;
    guardian_mobile?: string;
    guardian_email?: string;
    custom_fields?: Record<string, string>;
};

interface LeadResponseField {
    id: string;
    name: string;
    type: string;
    rawValue: string | null;
    /** A single-choice field's options (shown as a dropdown); absent for other fields. */
    options?: string[];
}

// Field types answered with one choice from a list. Multi-select answers hold several
// values, which a single dropdown can't edit, so they stay text inputs.
const SINGLE_CHOICE_TYPES = new Set(['dropdown', 'select', 'radio']);

/** The options to offer for a choice field: its own, plus the lead's current answer
 *  when it is no longer one of them (so the dropdown never shows it as blank). */
const choicesFor = (options: string[], current?: string | null) => {
    const values = current && !options.includes(current) ? [current, ...options] : options;
    return values.map((value) => ({ _id: value, value, label: value }));
};

const FormCard = ({
    icon: Icon,
    title,
    helper,
    children,
}: {
    icon: PhosphorIcon;
    title: string;
    helper?: string;
    children: React.ReactNode;
}) => (
    <section className="rounded-lg border border-neutral-200 bg-white p-5">
        <header className="mb-4 flex items-start gap-3">
            <span className="flex size-9 shrink-0 items-center justify-center rounded-md bg-primary-50 text-primary-600">
                <Icon className="size-5" weight="duotone" />
            </span>
            <div className="flex min-w-0 flex-1 flex-col">
                <h3 className="text-base font-semibold text-neutral-900">{title}</h3>
                {helper && <p className="mt-0.5 text-xs text-neutral-500">{helper}</p>}
            </div>
        </header>
        <div className="flex flex-col gap-4">{children}</div>
    </section>
);

const PHONE_INPUT_OVERRIDE_CSS = `
.elp-phone > div { display: flex; flex-direction: column; row-gap: 4px; }
.elp-phone .react-tel-input { width: 100% !important; font-size: 14px !important; }
.elp-phone .react-tel-input .form-control {
  width: 100% !important;
  height: 36px !important;
  padding: 4px 12px 4px 52px !important;
  font-size: 14px !important;
  line-height: 1.2 !important;
}
.elp-phone .react-tel-input .flag-dropdown,
.elp-phone .react-tel-input .selected-flag { height: 36px !important; }
`;

export const EditLeadDetails = ({ compact = false }: { compact?: boolean }) => {
    const canEditLeadProfile = useCanEditLeadProfile();
    const { t } = useTranslation('manageStudentsEditLeadDetails');
    const { selectedStudent, setSelectedStudent } = useStudentSidebar();
    const queryClient = useQueryClient();
    const [openDialog, setOpenDialog] = useState(false);

    const responseId = (selectedStudent as unknown as Record<string, unknown>)?._response_id as
        | string
        | null;
    const allResponseFields =
        ((selectedStudent as unknown as Record<string, unknown>)?._response_fields as
            | LeadResponseField[]
            | undefined) ?? [];

    // Lead forms usually capture Full Name / Email / Phone as custom-field answers
    // too, so those show up in _response_fields AND as the system fields we already
    // edit at the top. Drop the identity mirrors here so they aren't rendered (and
    // editable) twice — match by field type/name, then by value as a fallback.
    const digits = (s?: string | null) => (s ?? '').replace(/\D/g, '');
    const norm = (s?: string | null) => (s ?? '').trim().toLowerCase();
    // Split names: First Name / Last Name answers are edited in place of Full Name.
    const { setting: nameSplit } = useNameSplitSetting();
    const firstNameFieldId = nameSplit.enabled ? nameSplit.first_name_field_id ?? '' : '';
    const lastNameFieldId = nameSplit.enabled ? nameSplit.last_name_field_id ?? '' : '';
    const splitNameOn = !!firstNameFieldId && !!lastNameFieldId;

    const isIdentityMirror = (f: LeadResponseField): boolean => {
        if (splitNameOn && (f.id === firstNameFieldId || f.id === lastNameFieldId)) return true;
        const fieldType = (f.type ?? '').toLowerCase().trim();
        const n = (f.name ?? '').toLowerCase();
        const v = norm(f.rawValue);
        // Email
        if (fieldType === 'email' || /e-?mail/.test(n)) return true;
        if (v && v === norm(selectedStudent?.email)) return true;
        // Phone / mobile
        if (
            ['phone', 'mobile', 'telephone'].includes(fieldType) ||
            /\bphone\b|\bmobile\b|\btelephone\b/.test(n)
        )
            return true;
        if (digits(f.rawValue) && digits(f.rawValue) === digits(selectedStudent?.mobile_number))
            return true;
        // Full name. A value equal to the lead's name only counts when the field is
        // itself a name field: a Lead Agent lead named after its organisation has an
        // Organisation answer equal to its name, and that is a field of its own.
        if (/\bfull\s*name\b|^name$/.test(n)) return true;
        if (v && v === norm(selectedStudent?.full_name) && /\bname\b/.test(n)) return true;
        return false;
    };

    // The lead as stored now (its list id and current answers) and that list's form.
    // Fetched on open, so a field added to the form later still shows for old leads.
    const instituteId = getCurrentInstituteId() ?? '';
    const leadQuery = useQuery({
        queryKey: audienceLeadKey(responseId ?? ''),
        queryFn: () => fetchAudienceLeadByResponseId(responseId as string),
        enabled: openDialog && !!responseId,
        staleTime: 0,
    });
    const audienceId = leadQuery.data?.audience_id ?? '';
    const listFormQuery = useQuery({
        queryKey: ['lead-edit-list-form', instituteId, audienceId],
        queryFn: () => getCampaignById(instituteId, audienceId),
        enabled: openDialog && !!instituteId && !!audienceId,
        staleTime: 60_000,
    });
    const fieldsLoading = leadQuery.isLoading || (!!audienceId && listFormQuery.isLoading);

    // Every field on the list form in form order, with the lead's answer or blank,
    // then answers to fields no longer on the form. Until the lead and form load (or
    // if either call fails) this falls back to the answers the row already carries.
    const responseFields = useMemo<LeadResponseField[]>(() => {
        const answered = leadQuery.data
            ? recentLeadResponseFields(leadQuery.data)
            : allResponseFields;
        const formFields = parseCustomFieldsFromJson(
            listFormQuery.data?.institute_custom_fields
                ? JSON.stringify(listFormQuery.data.institute_custom_fields)
                : undefined
        );
        const answerById = new Map(answered.map((f) => [f.id, f]));
        const seen = new Set<string>();
        const fields: LeadResponseField[] = [];
        formFields.forEach((ff) => {
            if (seen.has(ff.id)) return;
            seen.add(ff.id);
            const options = SINGLE_CHOICE_TYPES.has((ff.fieldType ?? '').toLowerCase().trim())
                ? parseFieldOptions(ff.config)
                : [];
            fields.push({
                id: ff.id,
                name: ff.fieldName,
                type: ff.fieldType,
                rawValue: answerById.get(ff.id)?.rawValue ?? null,
                ...(options.length > 0 ? { options } : {}),
            });
        });
        answered.forEach((f) => {
            if (seen.has(f.id)) return;
            seen.add(f.id);
            fields.push(f);
        });
        return fields.filter((f) => !isIdentityMirror(f));
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [leadQuery.data, listFormQuery.data, selectedStudent]);

    const { instituteDetails } = useInstituteDetailsStore();
    const genderOptions = instituteDetails?.genders ?? [];
    const { data: personDetails } = useGetStudentDetails(selectedStudent?.user_id || '');
    /** The person's own record as the Overview shows it. */
    const storedPersonal = () => ({
        date_of_birth: toDateInputValue(
            personDetails?.date_of_birth || selectedStudent?.date_of_birth
        ),
        gender: personDetails?.gender || selectedStudent?.gender || '',
        address_line: personDetails?.address_line || selectedStudent?.address_line || '',
        city: personDetails?.city || selectedStudent?.city || '',
        pin_code: personDetails?.pin_code || selectedStudent?.pin_code || '',
    });
    /** Only what was changed; a date can be corrected but not blanked (the server skips it). */
    const changedPersonal = (values: EditLeadFormValues) => {
        const stored = storedPersonal();
        const keys = ['gender', 'address_line', 'city', 'pin_code'] as const;
        const changed: Partial<typeof stored> = {};
        keys.forEach((key) => {
            const value = (values[key] ?? '').trim();
            if (value !== stored[key]) changed[key] = value;
        });
        if (values.date_of_birth && values.date_of_birth !== stored.date_of_birth)
            changed.date_of_birth = values.date_of_birth;
        return changed;
    };

    const emailRequired = !!selectedStudent?.email?.trim();
    const editLeadFormSchema = useMemo(
        () => buildEditLeadFormSchema(t, emailRequired),
        [t, emailRequired]
    );

    const form = useForm<EditLeadFormValues>({
        resolver: zodResolver(editLeadFormSchema),
        defaultValues: {},
    });
    // Live answers, so each dropdown's clear button knows whether there is anything to clear.
    const customFieldAnswers = form.watch('custom_fields');

    // The answers the form opened with, so a save sends only what the admin changed
    // (an untouched blank field is not written as an empty answer).
    const seededCustomFields = useRef<Record<string, string>>({});
    // Whether this opening of the dialog has been seeded yet.
    const seededThisOpen = useRef(false);

    // Seed from the same values the sidebar reads, so the edit round-trips. Each opening
    // starts clean; when the form fields arrive afterwards, keepDirtyValues keeps
    // anything the admin has already typed.
    useEffect(() => {
        if (!openDialog) {
            seededThisOpen.current = false;
            return;
        }
        if (!selectedStudent) return;
        const customFields: Record<string, string> = {};
        responseFields.forEach((f) => {
            customFields[f.id] = f.rawValue ?? '';
        });
        const formCustomFields: Record<string, string> = { ...customFields };
        if (splitNameOn) {
            // Stored answers (to send only real changes) and the boxes' values, worked out
            // from the lead's name and its stored Last Name answer.
            const answered = leadQuery.data
                ? recentLeadResponseFields(leadQuery.data)
                : allResponseFields;
            const storedFirst =
                answered.find((f) => f.id === firstNameFieldId)?.rawValue ?? '';
            const storedLast = answered.find((f) => f.id === lastNameFieldId)?.rawValue ?? '';
            customFields[firstNameFieldId] = storedFirst;
            customFields[lastNameFieldId] = storedLast;
            const parts = withKnownLast(selectedStudent.full_name || storedFirst, storedLast);
            formCustomFields[firstNameFieldId] = parts.first;
            formCustomFields[lastNameFieldId] = parts.last;
        }
        seededCustomFields.current = customFields;
        form.reset(
            {
                full_name: selectedStudent.full_name || '',
                email: selectedStudent.email || '',
                contact_number: selectedStudent.mobile_number || '',
                ...storedPersonal(),
                guardian_name: selectedStudent.fathers_name || '',
                guardian_mobile: selectedStudent.father_mobile_number || '',
                guardian_email: selectedStudent.father_email || '',
                custom_fields: formCustomFields,
            },
            { keepDirtyValues: seededThisOpen.current }
        );
        seededThisOpen.current = true;
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [selectedStudent, openDialog, responseFields, splitNameOn, personDetails]);

    const mutation = useMutation({
        mutationFn: (values: EditLeadFormValues) => {
            const customFieldValues = Object.entries(values.custom_fields ?? {})
                .filter(
                    ([custom_field_id, value]) =>
                        (value ?? '') !== (seededCustomFields.current[custom_field_id] ?? '')
                )
                .map(([custom_field_id, value]) => ({
                    source_type: 'AUDIENCE_RESPONSE',
                    source_id: responseId,
                    custom_field_id,
                    value: value || '',
                }));
            const payload = {
                user_details: {
                    id: selectedStudent?.user_id,
                    full_name: values.full_name,
                    // Omitted when blank: the server keeps the stored email for a
                    // missing one, but would save an empty string as the email.
                    email: values.email?.trim() || undefined,
                    mobile_number: values.contact_number || '',
                    ...changedPersonal(values),
                },
                parent_name: values.guardian_name || '',
                parent_email: values.guardian_email || '',
                parent_mobile: values.guardian_mobile || '',
                custom_field_values: customFieldValues,
            };
            return authenticatedAxiosInstance.put(UPDATE_LEAD_PROFILE(responseId || ''), payload);
        },
        onSuccess: (_data, values) => {
            toast.success(t('toast.updateSuccess'));
            // Reflect the edit in the open sidebar immediately, form answers included
            // (the Lead Profile tab reads them from `_response_fields`).
            if (selectedStudent) {
                const editedAnswers = values.custom_fields ?? {};
                const answeredFields = responseFields
                    .map((f) => ({ ...f, rawValue: editedAnswers[f.id] ?? f.rawValue }))
                    .filter((f) => (f.rawValue ?? '') !== '');
                const answeredIds = new Set(answeredFields.map((f) => f.id));
                // Keep the identity mirrors (email / phone / name answers) the dialog hides.
                const untouched = allResponseFields.filter(
                    (f) => !answeredIds.has(f.id) && isIdentityMirror(f)
                );
                const updated = {
                    ...selectedStudent,
                    full_name: values.full_name,
                    email: values.email?.trim() || selectedStudent.email,
                    mobile_number: values.contact_number || '',
                    ...changedPersonal(values),
                    fathers_name: values.guardian_name || '',
                    father_mobile_number: values.guardian_mobile || '',
                    father_email: values.guardian_email || '',
                };
                (updated as unknown as Record<string, unknown>)._response_fields = [
                    ...untouched,
                    ...answeredFields,
                ];
                setSelectedStudent(updated, { openOverlay: false });
            }
            queryClient.invalidateQueries({ queryKey: ['recent-leads'] });
            if (responseId)
                queryClient.invalidateQueries({ queryKey: audienceLeadKey(responseId) });
            queryClient.invalidateQueries({ queryKey: ['leads'] });
            if (selectedStudent?.user_id)
                queryClient.invalidateQueries({
                    queryKey: studentDetailsKey(selectedStudent.user_id),
                });
            setOpenDialog(false);
        },
        onError: (error: unknown) => {
            // A lead who is a learner too: only some roles may change their email and number.
            const refusal = (error as { response?: { status?: number; data?: { ex?: string } } })
                ?.response;
            toast.error((refusal?.status === 403 && refusal.data?.ex) || t('toast.updateError'));
        },
    });

    const onSubmit = (values: EditLeadFormValues) => {
        if (splitNameOn) {
            const first = (values.custom_fields?.[firstNameFieldId] ?? '').trim();
            const last = (values.custom_fields?.[lastNameFieldId] ?? '').trim();
            if (!first || !last) {
                form.setError('full_name', {
                    message: !first ? 'First Name is required' : 'Last Name is required',
                });
                return;
            }
            values = { ...values, full_name: composeName(first, last) };
        }
        mutation.mutate(values);
    };

    if (!selectedStudent || !responseId) return null;

    const footer = (
        <div className="flex w-full items-center justify-end gap-3">
            <MyButton
                type="button"
                buttonType="secondary"
                scale="medium"
                onClick={() => setOpenDialog(false)}
            >
                {t('cancel')}
            </MyButton>
            <MyButton
                type="button"
                buttonType="primary"
                scale="medium"
                disable={mutation.isPending}
                onClick={() => form.handleSubmit(onSubmit)()}
            >
                {mutation.isPending ? t('saving') : t('saveChanges')}
            </MyButton>
        </div>
    );

    // Hidden for a role an admin switched "Allow editing lead profile" OFF for; the server refuses too.
    if (!canEditLeadProfile) return null;

    return (
        <MyDialog
            trigger={
                compact ? (
                    <button
                        type="button"
                        className="flex size-9 shrink-0 items-center justify-center rounded-md text-neutral-500 transition-colors hover:bg-primary-50 hover:text-primary-600 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-400"
                        aria-label={t('trigger')}
                        title={t('trigger')}
                    >
                        <PencilSimple className="size-5" />
                    </button>
                ) : (
                    <MyButton buttonType="secondary" scale="medium">
                        <PencilSimple className="size-4" />
                        {t('trigger')}
                    </MyButton>
                )
            }
            footer={footer}
            heading={t('dialogHeading')}
            open={openDialog}
            onOpenChange={setOpenDialog}
            dialogWidth="max-w-2xl"
        >
            <FormProvider {...form}>
                <style dangerouslySetInnerHTML={{ __html: PHONE_INPUT_OVERRIDE_CSS }} />
                <form onSubmit={form.handleSubmit(onSubmit)} className="flex flex-col gap-5">
                    {/* IDENTITY */}
                    <FormCard
                        icon={UserCircle}
                        title={t('sections.identity.title')}
                        helper={t('sections.identity.helper')}
                    >
                        {splitNameOn ? (
                            <FormField
                                control={form.control}
                                name="custom_fields"
                                render={({ field }) => {
                                    const values = field.value ?? {};
                                    const nameError = form.formState.errors.full_name?.message;
                                    return (
                                        <FormItem>
                                            <FormControl>
                                                <FirstLastNameInputs
                                                    size="medium"
                                                    first={values[firstNameFieldId] ?? ''}
                                                    last={values[lastNameFieldId] ?? ''}
                                                    firstError={
                                                        !values[firstNameFieldId] ? nameError : undefined
                                                    }
                                                    lastError={
                                                        values[firstNameFieldId] &&
                                                        !values[lastNameFieldId]
                                                            ? nameError
                                                            : undefined
                                                    }
                                                    onChange={(first, last) => {
                                                        field.onChange({
                                                            ...values,
                                                            [firstNameFieldId]: first,
                                                            [lastNameFieldId]: last,
                                                        });
                                                        form.setValue(
                                                            'full_name',
                                                            composeName(first, last),
                                                            { shouldDirty: true, shouldValidate: true }
                                                        );
                                                    }}
                                                />
                                            </FormControl>
                                        </FormItem>
                                    );
                                }}
                            />
                        ) : (
                        <FormField
                            control={form.control}
                            name="full_name"
                            render={({ field }) => (
                                <FormItem>
                                    <FormControl>
                                        <MyInput
                                            label={t('fields.fullName.label')}
                                            required
                                            inputType="text"
                                            inputPlaceholder={t('fields.fullName.placeholder')}
                                            input={field.value ?? ''}
                                            onChangeFunction={(e) => field.onChange(e.target.value)}
                                            error={form.formState.errors.full_name?.message}
                                        />
                                    </FormControl>
                                </FormItem>
                            )}
                        />
                        )}
                    </FormCard>

                    {/* CONTACT */}
                    <FormCard
                        icon={Phone}
                        title={t('sections.contact.title')}
                        helper={t('sections.contact.helper')}
                    >
                        <FormField
                            control={form.control}
                            name="email"
                            render={({ field }) => (
                                <FormItem>
                                    <FormControl>
                                        <MyInput
                                            label={t('fields.email.label')}
                                            required={emailRequired}
                                            inputType="text"
                                            inputPlaceholder={t('fields.email.placeholder')}
                                            input={field.value ?? ''}
                                            onChangeFunction={(e) => field.onChange(e.target.value)}
                                            error={form.formState.errors.email?.message}
                                        />
                                    </FormControl>
                                </FormItem>
                            )}
                        />
                        <FormField
                            control={form.control}
                            name="contact_number"
                            render={() => (
                                <FormItem>
                                    <FormControl>
                                        <div className="elp-phone w-full">
                                            <PhoneInputField
                                                label={t('fields.mobile.label')}
                                                placeholder={t('fields.mobile.placeholder')}
                                                name="contact_number"
                                                control={form.control}
                                                required={false}
                                            />
                                        </div>
                                    </FormControl>
                                </FormItem>
                            )}
                        />
                    </FormCard>

                    {/* PERSONAL + ADDRESS: the person's own record, shown on the Overview */}
                    <FormCard
                        icon={MapPin}
                        title={t('sections.personal.title', { defaultValue: 'Personal and address' })}
                        helper={t('sections.personal.helper', {
                            defaultValue: 'Date of birth, gender and where they live.',
                        })}
                    >
                        <FormField
                            control={form.control}
                            name="date_of_birth"
                            render={({ field }) => (
                                <FormItem>
                                    <FormControl>
                                        <MyInput
                                            label={t('fields.dateOfBirth.label', {
                                                defaultValue: 'Date of Birth',
                                            })}
                                            inputType="date"
                                            inputPlaceholder={t('fields.dateOfBirth.label', {
                                                defaultValue: 'Date of Birth',
                                            })}
                                            input={field.value ?? ''}
                                            onChangeFunction={(e) => field.onChange(e.target.value)}
                                        />
                                    </FormControl>
                                </FormItem>
                            )}
                        />
                        {genderOptions.length > 0 && (
                            <SelectField
                                control={form.control}
                                name="gender"
                                label={t('fields.gender.label', { defaultValue: 'Gender' })}
                                options={choicesFor(genderOptions, selectedStudent.gender)}
                                className="w-full sm:w-full"
                                labelStyle="w-full"
                            />
                        )}
                        <FormField
                            control={form.control}
                            name="address_line"
                            render={({ field }) => (
                                <FormItem>
                                    <FormControl>
                                        <MyInput
                                            label={t('fields.addressLine.label', {
                                                defaultValue: 'Address Line',
                                            })}
                                            inputType="text"
                                            inputPlaceholder={t('fields.addressLine.label', {
                                                defaultValue: 'Address Line',
                                            })}
                                            input={field.value ?? ''}
                                            onChangeFunction={(e) => field.onChange(e.target.value)}
                                        />
                                    </FormControl>
                                </FormItem>
                            )}
                        />
                        <FormField
                            control={form.control}
                            name="city"
                            render={({ field }) => (
                                <FormItem>
                                    <FormControl>
                                        <MyInput
                                            label={t('fields.city.label', {
                                                defaultValue: 'City',
                                            })}
                                            inputType="text"
                                            inputPlaceholder={t('fields.city.label', {
                                                defaultValue: 'City',
                                            })}
                                            input={field.value ?? ''}
                                            onChangeFunction={(e) => field.onChange(e.target.value)}
                                        />
                                    </FormControl>
                                </FormItem>
                            )}
                        />
                        <FormField
                            control={form.control}
                            name="pin_code"
                            render={({ field }) => (
                                <FormItem>
                                    <FormControl>
                                        <MyInput
                                            label={t('fields.pincode.label', {
                                                defaultValue: 'Pincode',
                                            })}
                                            inputType="text"
                                            inputPlaceholder={t('fields.pincode.label', {
                                                defaultValue: 'Pincode',
                                            })}
                                            input={field.value ?? ''}
                                            onChangeFunction={(e) => field.onChange(e.target.value)}
                                        />
                                    </FormControl>
                                </FormItem>
                            )}
                        />
                    </FormCard>

                    {/* GUARDIAN */}
                    <FormCard
                        icon={UsersThree}
                        title={t('sections.guardian.title')}
                        helper={t('sections.guardian.helper')}
                    >
                        <FormField
                            control={form.control}
                            name="guardian_name"
                            render={({ field }) => (
                                <FormItem>
                                    <FormControl>
                                        <MyInput
                                            label={t('fields.guardianName.label')}
                                            inputType="text"
                                            inputPlaceholder={t('fields.guardianName.placeholder')}
                                            input={field.value ?? ''}
                                            onChangeFunction={(e) => field.onChange(e.target.value)}
                                        />
                                    </FormControl>
                                </FormItem>
                            )}
                        />
                        <div className="elp-phone w-full">
                            <PhoneInputField
                                label={t('fields.guardianMobile.label')}
                                placeholder={t('fields.guardianMobile.placeholder')}
                                name="guardian_mobile"
                                control={form.control}
                                required={false}
                            />
                        </div>
                        <FormField
                            control={form.control}
                            name="guardian_email"
                            render={({ field }) => (
                                <FormItem>
                                    <FormControl>
                                        <MyInput
                                            label={t('fields.guardianEmail.label')}
                                            inputType="text"
                                            inputPlaceholder={t('fields.guardianEmail.placeholder')}
                                            input={field.value ?? ''}
                                            onChangeFunction={(e) => field.onChange(e.target.value)}
                                            error={form.formState.errors.guardian_email?.message}
                                        />
                                    </FormControl>
                                </FormItem>
                            )}
                        />
                    </FormCard>

                    {/* CUSTOM FIELDS (every field on the lead's list form, answered or blank) */}
                    {(responseFields.length > 0 || fieldsLoading) && (
                        <FormCard
                            icon={SlidersHorizontal}
                            title={t('sections.additional.title')}
                            helper={t('sections.additional.helper')}
                        >
                            {fieldsLoading && (
                                <p className="text-sm text-neutral-500">
                                    {t('sections.additional.loading')}
                                </p>
                            )}
                            {responseFields.map((f) =>
                                f.options ? (
                                    // The clear button sets the answer back to blank, which
                                    // the dropdown itself can't do once a value is picked.
                                    <div key={f.id} className="flex items-end gap-2">
                                        <SelectField
                                            control={form.control}
                                            name={`custom_fields.${f.id}`}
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
                                            aria-label={t('clearField', { field: f.name })}
                                            title={t('clearField', { field: f.name })}
                                            disable={!customFieldAnswers?.[f.id]}
                                            onClick={() =>
                                                form.setValue(`custom_fields.${f.id}`, '', {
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
                                        name={`custom_fields.${f.id}` as const}
                                        render={({ field }) => (
                                            <FormItem>
                                                <FormControl>
                                                    <MyInput
                                                        label={f.name}
                                                        inputType="text"
                                                        inputPlaceholder={f.name}
                                                        input={field.value ?? ''}
                                                        onChangeFunction={(e) =>
                                                            field.onChange(e.target.value)
                                                        }
                                                    />
                                                </FormControl>
                                            </FormItem>
                                        )}
                                    />
                                )
                            )}
                        </FormCard>
                    )}
                </form>
            </FormProvider>
        </MyDialog>
    );
};
