/** Settings of task, exam, interview, offer and enrolment steps, and who looks after a step of any kind. */
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { Plus, Trash } from '@phosphor-icons/react';
import { AsyncSearchableSelect } from '@/components/design-system/async-searchable-select';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { SearchableSelect } from '@/components/design-system/searchable-select';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { Label } from '@/components/ui/label';
import { Switch } from '@/components/ui/switch';
import { Textarea } from '@/components/ui/textarea';
import { GET_ASSESSMENT_LISTS } from '@/constants/urls';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { fetchEligibleOrgUsers } from '@/routes/manage-institute/teams/-services/institute-users-service';
import { fetchBookingPages } from '@/routes/meetings/-services/meetings-services';
import type { OnboardingOwnerRule, OnboardingStepType } from '../-services/onboarding-service';
import { newKey } from '../-services/step-types';
import type {
    EnrolStepConfig,
    ExamStepConfig,
    InterviewStepConfig,
    SelectionStepConfig,
    TaskStepConfig,
} from '../-services/step-work-types';
import { Field } from './step-type-editors';

const NS = 'audienceManagerOnboardingStepTypes';

function NoteField({
    id,
    label,
    value,
    onChange,
}: {
    id: string;
    label: string;
    value: string;
    onChange: (value: string) => void;
}) {
    return (
        <Field id={id} label={label}>
            <Textarea
                id={id}
                value={value}
                onChange={(e) => onChange(e.target.value)}
                rows={2}
                maxLength={1000}
            />
        </Field>
    );
}

export function SelectionStepEditor({
    value,
    onChange,
}: {
    value: SelectionStepConfig;
    onChange: (value: SelectionStepConfig) => void;
}) {
    const { t } = useTranslation(NS);
    return (
        <div className="flex flex-col gap-4">
            <Field id="offer-days" label={t('selection.days')} hint={t('selection.daysHint')}>
                <MyInput
                    id="offer-days"
                    inputType="text"
                    inputMode="numeric"
                    inputPlaceholder="7"
                    input={value.offer_valid_days}
                    onChangeFunction={(e) =>
                        onChange({ ...value, offer_valid_days: e.target.value })
                    }
                    className="sm:w-40"
                />
            </Field>
            <NoteField
                id="offer-message"
                label={t('selection.message')}
                value={value.offer_message}
                onChange={(offer_message) => onChange({ ...value, offer_message })}
            />
        </div>
    );
}

export function EnrolStepEditor({
    value,
    onChange,
}: {
    value: EnrolStepConfig;
    onChange: (value: EnrolStepConfig) => void;
}) {
    const { t } = useTranslation(NS);
    return (
        <div className="flex items-center justify-between gap-4">
            <div className="min-w-0">
                <Label htmlFor="enrol-auto" className="cursor-pointer text-body">
                    {t('enrol.auto')}
                </Label>
                <p className="text-caption text-neutral-500">{t('enrol.autoHint')}</p>
            </div>
            <Switch
                id="enrol-auto"
                checked={value.auto}
                onCheckedChange={(auto) => onChange({ auto })}
            />
        </div>
    );
}

export function TaskStepEditor({
    value,
    onChange,
}: {
    value: TaskStepConfig;
    onChange: (value: TaskStepConfig) => void;
}) {
    const { t } = useTranslation(NS);
    return (
        <div className="flex flex-col gap-4">
            <NoteField
                id="task-note"
                label={t('task.instructions')}
                value={value.instructions}
                onChange={(instructions) => onChange({ ...value, instructions })}
            />
            <div className="flex flex-col gap-2">
                <p className="text-caption text-neutral-500">{t('task.checklistHint')}</p>
                {value.checklist.map((item, index) => (
                    <div key={item.key} className="flex items-center gap-2">
                        <div className="min-w-0 flex-1">
                            <MyInput
                                inputType="text"
                                aria-label={t('task.item')}
                                inputPlaceholder={t('task.itemPlaceholder')}
                                input={item.label}
                                onChangeFunction={(e) =>
                                    onChange({
                                        ...value,
                                        checklist: value.checklist.map((x, i) =>
                                            i === index ? { ...x, label: e.target.value } : x
                                        ),
                                    })
                                }
                                className="sm:w-full"
                                maxLength={200}
                            />
                        </div>
                        <MyButton
                            type="button"
                            buttonType="text"
                            scale="small"
                            layoutVariant="icon"
                            aria-label={t('documents.remove', { name: item.label })}
                            onClick={() =>
                                onChange({
                                    ...value,
                                    checklist: value.checklist.filter((_, i) => i !== index),
                                })
                            }
                        >
                            <Trash size={16} />
                        </MyButton>
                    </div>
                ))}
                <div>
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="small"
                        disable={value.checklist.length >= 30}
                        onClick={() =>
                            onChange({
                                ...value,
                                checklist: [...value.checklist, { key: newKey(), label: '' }],
                            })
                        }
                    >
                        <Plus size={14} /> {t('task.addItem')}
                    </MyButton>
                </div>
            </div>
        </div>
    );
}

/** One page of the institute's published assessments, for the search box. */
async function loadAssessments(instituteId: string, search: string, page: number) {
    const { data } = await authenticatedAxiosInstance.post(
        GET_ASSESSMENT_LISTS,
        {
            name: search,
            // The server reads each of these lists, so none may be left out.
            batch_ids: [],
            subjects_ids: [],
            tag_ids: [],
            evaluation_types: [],
            institute_ids: [instituteId],
            assessment_modes: [],
            access_statuses: [],
            sort_columns: {},
            assessment_statuses: ['PUBLISHED'],
            assessment_types: ['ASSESSMENT'],
        },
        { params: { instituteId, pageNo: page, pageSize: 20 } }
    );
    const rows: { assessment_id: string; name: string }[] = data?.content ?? [];
    return {
        options: rows.map((a) => ({ value: a.assessment_id, label: a.name })),
        hasMore: page + 1 < (data?.total_pages ?? 0),
    };
}

export function ExamStepEditor({
    instituteId,
    value,
    onChange,
}: {
    instituteId: string;
    value: ExamStepConfig;
    onChange: (value: ExamStepConfig) => void;
}) {
    const { t } = useTranslation(NS);
    const set = (patch: Partial<ExamStepConfig>) => onChange({ ...value, ...patch });
    const online = value.mode === 'ONLINE';
    return (
        <div className="flex flex-col gap-4">
            <div className="flex flex-col gap-4 sm:flex-row">
                <Field id="exam-mode" label={t('exam.mode')}>
                    <Select
                        value={value.mode}
                        onValueChange={(mode) => set({ mode: mode as ExamStepConfig['mode'] })}
                    >
                        <SelectTrigger id="exam-mode">
                            <SelectValue />
                        </SelectTrigger>
                        <SelectContent>
                            <SelectItem value="ONLINE">{t('exam.modes.ONLINE')}</SelectItem>
                            <SelectItem value="IN_PERSON">{t('exam.modes.IN_PERSON')}</SelectItem>
                        </SelectContent>
                    </Select>
                </Field>
                <Field id="exam-pass" label={t('exam.pass')} hint={t('exam.passHint')}>
                    <MyInput
                        id="exam-pass"
                        inputType="text"
                        inputMode="decimal"
                        inputPlaceholder="40"
                        input={value.pass_percent}
                        onChangeFunction={(e) => set({ pass_percent: e.target.value })}
                        className="sm:w-full"
                    />
                </Field>
            </div>
            {online ? (
                <Field
                    id="exam-assessment"
                    label={t('exam.assessment')}
                    hint={t('exam.assessmentHint')}
                >
                    <AsyncSearchableSelect
                        value={value.assessment_id}
                        selectedLabel={value.assessment_name}
                        loadOptions={(search, page) => loadAssessments(instituteId, search, page)}
                        onChange={(id, option) =>
                            set({ assessment_id: id, assessment_name: option?.label ?? '' })
                        }
                        placeholder={t('exam.choose')}
                        searchPlaceholder={t('common.search')}
                        emptyText={t('exam.none')}
                    />
                </Field>
            ) : (
                <Field id="exam-max" label={t('exam.maxMarks')} hint={t('exam.maxMarksHint')}>
                    <MyInput
                        id="exam-max"
                        inputType="text"
                        inputMode="decimal"
                        inputPlaceholder="100"
                        input={value.max_marks}
                        onChangeFunction={(e) => set({ max_marks: e.target.value })}
                        className="sm:w-full"
                    />
                </Field>
            )}
            <NoteField
                id="exam-note"
                label={t('common.instructions')}
                value={value.instructions}
                onChange={(instructions) => set({ instructions })}
            />
        </div>
    );
}

const BY_HAND = '__by_hand__';

export function InterviewStepEditor({
    instituteId,
    value,
    onChange,
}: {
    instituteId: string;
    value: InterviewStepConfig;
    onChange: (value: InterviewStepConfig) => void;
}) {
    const { t } = useTranslation(NS);
    const set = (patch: Partial<InterviewStepConfig>) => onChange({ ...value, ...patch });
    const pages = useQuery({
        queryKey: ['onboarding-booking-pages', instituteId],
        queryFn: () => fetchBookingPages({ instituteId }),
        enabled: !!instituteId,
        staleTime: 60 * 1000,
    });
    const active = (pages.data ?? []).filter((p) => p.id && (p.status ?? 'ACTIVE') === 'ACTIVE');
    const missing =
        !!value.booking_page_id &&
        pages.isSuccess &&
        !active.some((p) => p.id === value.booking_page_id);

    return (
        <div className="flex flex-col gap-4">
            <Field
                id="interview-page"
                label={t('interview.page')}
                hint={missing ? t('interview.pageGone') : t('interview.pageHint')}
            >
                <Select
                    value={missing ? '' : value.booking_page_id || BY_HAND}
                    onValueChange={(id) => set({ booking_page_id: id === BY_HAND ? '' : id })}
                >
                    <SelectTrigger aria-label={t('interview.choose')} id="interview-page">
                        <SelectValue placeholder={t('interview.choose')} />
                    </SelectTrigger>
                    <SelectContent>
                        <SelectItem value={BY_HAND}>{t('interview.byHand')}</SelectItem>
                        {active.map((p) => (
                            <SelectItem key={p.id} value={p.id!}>
                                {p.title}
                            </SelectItem>
                        ))}
                    </SelectContent>
                </Select>
            </Field>
            <div className="flex flex-col gap-4 sm:flex-row">
                <Field id="interview-place" label={t('interview.place')}>
                    <MyInput
                        id="interview-place"
                        inputType="text"
                        inputPlaceholder={t('interview.placePlaceholder')}
                        input={value.place}
                        onChangeFunction={(e) => set({ place: e.target.value })}
                        className="sm:w-full"
                        maxLength={300}
                    />
                </Field>
                <Field
                    id="interview-score"
                    label={t('interview.maxScore')}
                    hint={t('interview.maxScoreHint')}
                >
                    <MyInput
                        id="interview-score"
                        inputType="text"
                        inputMode="decimal"
                        inputPlaceholder="10"
                        input={value.max_score}
                        onChangeFunction={(e) => set({ max_score: e.target.value })}
                        className="sm:w-full"
                    />
                </Field>
            </div>
            <NoteField
                id="interview-note"
                label={t('common.instructions')}
                value={value.instructions}
                onChange={(instructions) => set({ instructions })}
            />
        </div>
    );
}

/** Anyone on the institute's team; students are left out. */
export function StaffSelect({
    instituteId,
    value,
    onChange,
}: {
    instituteId: string;
    value: string;
    onChange: (userId: string) => void;
}) {
    const { t } = useTranslation(NS);
    const staff = useQuery({
        queryKey: ['onboarding-staff', instituteId],
        queryFn: () => fetchEligibleOrgUsers(instituteId),
        enabled: !!instituteId,
        staleTime: 5 * 60 * 1000,
    });
    return (
        <SearchableSelect
            modal
            options={(staff.data ?? []).map((u) => ({
                value: u.id,
                label: u.full_name || u.email || u.username || u.id,
                description: u.email ?? undefined,
            }))}
            value={value}
            onChange={onChange}
            placeholder={t('owner.choosePerson')}
            searchPlaceholder={t('common.search')}
            emptyText={t('owner.nobody')}
        />
    );
}

export interface StepOwnerValue {
    rule: OnboardingOwnerRule;
    userId: string;
    days: string;
}

export const ownerProblem = (value: StepOwnerValue): string | null => {
    if (value.rule === 'PERSON' && !value.userId) return 'owner.problems.person';
    const days = value.days.trim();
    return days && (!/^\d+$/.test(days) || Number(days) > 365) ? 'owner.problems.days' : null;
};

export function StepOwnerEditor({
    instituteId,
    stepType,
    value,
    onChange,
}: {
    instituteId: string;
    stepType: OnboardingStepType;
    value: StepOwnerValue;
    onChange: (value: StepOwnerValue) => void;
}) {
    const { t } = useTranslation(NS);
    return (
        <div className="flex flex-col gap-4">
            <div className="flex flex-col gap-4 sm:flex-row">
                <Field
                    id="owner-rule"
                    label={t('owner.who')}
                    hint={
                        value.rule === 'NONE'
                            ? t(stepType === 'INTERVIEW' ? 'owner.hostHint' : 'owner.noneHint')
                            : undefined
                    }
                >
                    <Select
                        value={value.rule}
                        onValueChange={(rule) =>
                            onChange({ ...value, rule: rule as OnboardingOwnerRule })
                        }
                    >
                        <SelectTrigger id="owner-rule">
                            <SelectValue />
                        </SelectTrigger>
                        <SelectContent>
                            <SelectItem value="NONE">{t('owner.rules.NONE')}</SelectItem>
                            <SelectItem value="COUNSELLOR">
                                {t('owner.rules.COUNSELLOR')}
                            </SelectItem>
                            <SelectItem value="PERSON">{t('owner.rules.PERSON')}</SelectItem>
                        </SelectContent>
                    </Select>
                </Field>
                {/* A fee already has its own days to pay. */}
                {stepType !== 'PAYMENT' && (
                    <Field id="owner-days" label={t('owner.days')} hint={t('owner.daysHint')}>
                        <MyInput
                            id="owner-days"
                            inputType="text"
                            inputMode="numeric"
                            inputPlaceholder="3"
                            input={value.days}
                            onChangeFunction={(e) => onChange({ ...value, days: e.target.value })}
                            className="sm:w-full"
                        />
                    </Field>
                )}
            </div>
            {value.rule === 'PERSON' && (
                <StaffSelect
                    instituteId={instituteId}
                    value={value.userId}
                    onChange={(userId) => onChange({ ...value, userId })}
                />
            )}
        </div>
    );
}
