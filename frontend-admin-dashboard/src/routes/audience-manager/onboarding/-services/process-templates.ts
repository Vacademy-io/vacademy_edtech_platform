/**
 * Ready-made processes an institute can start from. Only a starting point: what is created is an
 * ordinary process whose steps can be renamed, changed, reordered or removed like any other.
 */
import type { TFunction } from 'i18next';
import {
    createOnboardingFlow,
    createOnboardingStep,
    defaultRoleAccess,
    fetchInstituteCustomFieldCatalog,
    updateOnboardingFlow,
    type CreateOrUpdateStepPayload,
    type OnboardingFlowDTO,
    type OnboardingStepFieldConfig,
    type OnboardingStepType,
} from './onboarding-service';
import { DOCUMENT_SUGGESTIONS, familyRoleAccess, newKey } from './step-types';
import { updateIntake, type Intake } from '@/components/shared/intakes/intakes';

export type TemplateId = 'school' | 'college' | 'coaching';

export interface TemplateStep {
    /** Also the translation key of the step's name. */
    key: string;
    type: OnboardingStepType;
    /** Ticked when the template opens. */
    on: boolean;
    fields?: { key: string; type: 'text' | 'date' | 'phone' | 'textarea' }[];
    /** Ids from DOCUMENT_SUGGESTIONS. */
    documents?: string[];
    checklist?: string[];
}

const FORM_FIELDS: TemplateStep['fields'] = [
    { key: 'dateOfBirth', type: 'date' },
    { key: 'parentName', type: 'text' },
    { key: 'parentPhone', type: 'phone' },
    { key: 'address', type: 'textarea' },
    { key: 'previousSchool', type: 'text' },
    { key: 'previousResult', type: 'text' },
];

export const PROCESS_TEMPLATES: { id: TemplateId; steps: TemplateStep[] }[] = [
    {
        id: 'school',
        steps: [
            { key: 'applicationForm', type: 'FORM', on: true, fields: FORM_FIELDS },
            { key: 'registrationFee', type: 'PAYMENT', on: true },
            {
                key: 'documents',
                type: 'DOCUMENTS',
                on: true,
                documents: ['birthCertificate', 'photo', 'marksheet', 'addressProof'],
            },
            { key: 'entranceTest', type: 'EXAM', on: false },
            { key: 'parentMeeting', type: 'INTERVIEW', on: true },
            { key: 'offer', type: 'SELECTION', on: true },
            { key: 'admissionFee', type: 'PAYMENT', on: true },
            { key: 'enrolment', type: 'ENROL', on: true },
            {
                key: 'welcome',
                type: 'TASK',
                on: true,
                checklist: ['idCard', 'uniformBooks', 'transport'],
            },
        ],
    },
    {
        id: 'college',
        steps: [
            { key: 'applicationForm', type: 'FORM', on: true, fields: FORM_FIELDS },
            { key: 'applicationFee', type: 'PAYMENT', on: true },
            {
                key: 'documents',
                type: 'DOCUMENTS',
                on: true,
                documents: ['photoId', 'marksheet', 'transferCertificate', 'photo'],
            },
            { key: 'entranceTest', type: 'EXAM', on: true },
            { key: 'interview', type: 'INTERVIEW', on: false },
            { key: 'offer', type: 'SELECTION', on: true },
            { key: 'firstFee', type: 'PAYMENT', on: true },
            { key: 'enrolment', type: 'ENROL', on: true },
            {
                key: 'welcome',
                type: 'TASK',
                on: true,
                checklist: ['originals', 'idCard', 'hostel'],
            },
        ],
    },
    {
        id: 'coaching',
        steps: [
            { key: 'enquiryDetails', type: 'FORM', on: true, fields: FORM_FIELDS },
            { key: 'scholarshipTest', type: 'EXAM', on: true },
            { key: 'counselling', type: 'INTERVIEW', on: true },
            { key: 'firstFee', type: 'PAYMENT', on: true },
            { key: 'enrolment', type: 'ENROL', on: true },
            {
                key: 'welcome',
                type: 'TASK',
                on: true,
                checklist: ['material', 'timetable', 'appLogin'],
            },
        ],
    },
];

export interface TemplateChoice {
    template: TemplateId;
    name: string;
    /** Step keys to create, a subset of the template's. */
    steps: string[];
    /** Amount per fee step key. */
    amounts: Record<string, string>;
    /** Intake that starts taking applications on this process, if any. */
    intake: Intake | null;
}

const isAmount = (value: string | undefined) =>
    !!value && /^\d+(\.\d{1,2})?$/.test(value.trim()) && Number(value) > 0;

/** Fee steps that are ticked but have no usable amount yet. */
export function feesMissingAmount(choice: Pick<TemplateChoice, 'template' | 'steps' | 'amounts'>) {
    const template = PROCESS_TEMPLATES.find((t) => t.id === choice.template);
    return (template?.steps ?? [])
        .filter((s) => s.type === 'PAYMENT' && choice.steps.includes(s.key))
        .filter((s) => !isAmount(choice.amounts[s.key]))
        .map((s) => s.key);
}

/**
 * The step as the server takes it. tTemplates names the step and its parts in the language the
 * admin is using; tTypes names papers the same way the documents editor does.
 */
export function templateStepPayload(
    step: TemplateStep,
    order: number,
    amount: string | undefined,
    existingFields: Map<string, string>,
    tTemplates: TFunction,
    tTypes: TFunction
): CreateOrUpdateStepPayload {
    const base = {
        step_order: order,
        step_name: tTemplates(`steps.${step.key}`),
        step_type: step.type,
        is_optional: false,
        grants_student_role: false,
        sends_login_credentials: false,
        owner_rule: 'NONE' as const,
    };
    if (step.type === 'FORM') {
        const fields: OnboardingStepFieldConfig[] = (step.fields ?? []).map((field, index) => {
            const name = tTemplates(`fields.${field.key}`);
            const existing = existingFields.get(name.trim().toLowerCase());
            return {
                ...(existing
                    ? { institute_custom_field_id: existing }
                    : { new_field: { field_name: name, field_type: field.type } }),
                field_order: index + 1,
                is_mandatory: false,
                is_hidden: false,
            };
        });
        return {
            ...base,
            step_type_config: { create_student: 'false' },
            fields,
            role_access: familyRoleAccess(),
        };
    }
    if (step.type === 'DOCUMENTS') {
        const documents = (step.documents ?? []).flatMap((id) => {
            const suggestion = DOCUMENT_SUGGESTIONS.find((s) => s.id === id);
            if (!suggestion) return [];
            return [
                {
                    key: newKey(),
                    name: tTypes(`suggestions.${id}`),
                    description: '',
                    required: true,
                    details: suggestion.details.map(({ id: detail, ...rest }) => ({
                        key: newKey(),
                        label: tTypes(`suggestedDetails.${detail}`),
                        ...rest,
                    })),
                },
            ];
        });
        return {
            ...base,
            step_type_config: { instructions: '', review_required: true, documents },
            role_access: familyRoleAccess(),
        };
    }
    if (step.type === 'PAYMENT') {
        return {
            ...base,
            step_type_config: { amount: Number(amount), title: '', due_in_days: 7 },
            role_access: familyRoleAccess(),
        };
    }
    if (step.type === 'EXAM') {
        return {
            ...base,
            step_type_config: { mode: 'IN_PERSON', pass_percent: null, max_marks: 100 },
            role_access: familyRoleAccess(),
        };
    }
    if (step.type === 'INTERVIEW') {
        return {
            ...base,
            step_type_config: { booking_page_id: null, place: '', max_score: 10 },
            role_access: familyRoleAccess(),
        };
    }
    if (step.type === 'SELECTION') {
        return {
            ...base,
            step_type_config: { offer_valid_days: 7, offer_message: '' },
            role_access: familyRoleAccess(),
        };
    }
    if (step.type === 'ENROL') {
        return { ...base, step_type_config: { auto: true }, role_access: defaultRoleAccess() };
    }
    return {
        ...base,
        step_type_config: {
            instructions: '',
            checklist: (step.checklist ?? []).map((id) => ({
                key: newKey(),
                label: tTemplates(`checklist.${id}`),
            })),
        },
        role_access: defaultRoleAccess(),
    };
}

/**
 * Creates the process and its steps, then, when an intake was chosen, makes the process live and
 * points the intake at it. Steps go in one at a time so their order is the template's.
 */
export async function createFromTemplate(
    instituteId: string,
    choice: TemplateChoice,
    tTemplates: TFunction,
    tTypes: TFunction
): Promise<OnboardingFlowDTO> {
    const template = PROCESS_TEMPLATES.find((t) => t.id === choice.template);
    if (!template) throw new Error('Unknown template');
    const catalog = await fetchInstituteCustomFieldCatalog(instituteId).catch(() => []);
    const existingFields = new Map<string, string>();
    for (const row of catalog) {
        const name = row.custom_field?.fieldName?.trim().toLowerCase();
        if (name && !existingFields.has(name)) existingFields.set(name, row.id);
    }

    const flow = await createOnboardingFlow(instituteId, {
        name: choice.name.trim(),
        description: tTemplates(`templates.${choice.template}.text`),
    });
    let order = 1;
    for (const step of template.steps) {
        if (!choice.steps.includes(step.key)) continue;
        await createOnboardingStep(
            instituteId,
            flow.id,
            templateStepPayload(
                step,
                order++,
                choice.amounts[step.key],
                existingFields,
                tTemplates,
                tTypes
            )
        );
    }
    if (choice.intake) {
        const intake = choice.intake;
        await updateOnboardingFlow(flow.id, { status: 'ACTIVE' });
        await updateIntake(intake.id, {
            name: intake.name,
            session_id: intake.session_id,
            sub_org_id: intake.sub_org_id,
            opens_on: intake.opens_on,
            closes_on: intake.closes_on,
            status: intake.status,
            programmes: intake.programmes.map((p) => ({
                package_id: p.package_id,
                level_id: p.level_id,
                seats: p.seats,
            })),
            applications: {
                flow_id: flow.id,
                max_choices: intake.applications?.max_choices ?? 1,
                fill_online: intake.applications?.fill_online ?? false,
            },
        });
    }
    return flow;
}
