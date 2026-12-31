/** The parts of the step dialog that differ by kind of step. */
import { useTranslation } from 'react-i18next';
import {
    CalendarCheck,
    CheckSquare,
    CreditCard,
    Exam,
    Files,
    GraduationCap,
    ListChecks,
    Medal,
    Plus,
    Trash,
    type Icon,
} from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { Label } from '@/components/ui/label';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { Switch } from '@/components/ui/switch';
import { Textarea } from '@/components/ui/textarea';
import { cn } from '@/lib/utils';
import type { OnboardingStepType } from '../-services/onboarding-service';
import {
    COMPARE_WITH,
    DOCUMENT_SUGGESTIONS,
    ONBOARDING_STEP_TYPES,
    newKey,
    type CompareWith,
    type DocumentConfig,
    type DocumentDetailConfig,
    type DocumentsStepConfig,
    type PaymentStepConfig,
} from '../-services/step-types';

export const STEP_TYPE_ICON: Record<OnboardingStepType, Icon> = {
    FORM: ListChecks,
    DOCUMENTS: Files,
    PAYMENT: CreditCard,
    EXAM: Exam,
    INTERVIEW: CalendarCheck,
    SELECTION: Medal,
    ENROL: GraduationCap,
    TASK: CheckSquare,
};

const NS = 'audienceManagerOnboardingStepTypes';

export function StepTypePicker({
    value,
    onChange,
}: {
    value: OnboardingStepType;
    onChange: (type: OnboardingStepType) => void;
}) {
    const { t } = useTranslation(NS);
    return (
        <div role="radiogroup" aria-label={t('picker.label')} className="grid gap-2 sm:grid-cols-3">
            {ONBOARDING_STEP_TYPES.map((type) => {
                const TypeIcon = STEP_TYPE_ICON[type];
                const active = type === value;
                return (
                    <button
                        key={type}
                        type="button"
                        role="radio"
                        aria-checked={active}
                        onClick={() => onChange(type)}
                        className={cn(
                            'flex flex-col gap-1 rounded-lg border p-3 text-start transition-colors',
                            active
                                ? 'border-primary-300 bg-primary-50'
                                : 'border-neutral-200 bg-white hover:bg-neutral-50'
                        )}
                    >
                        <TypeIcon
                            size={20}
                            className={active ? 'text-primary-500' : 'text-neutral-500'}
                        />
                        <span className="text-body font-semibold text-neutral-900">
                            {t(`types.${type}.name`)}
                        </span>
                        <span className="text-caption text-neutral-500">
                            {t(`types.${type}.hint`)}
                        </span>
                    </button>
                );
            })}
        </div>
    );
}

export function Field({
    id,
    label,
    hint,
    children,
}: {
    id: string;
    label: string;
    hint?: string;
    children: React.ReactNode;
}) {
    return (
        <div className="flex min-w-0 flex-1 flex-col gap-1.5">
            <Label htmlFor={id}>{label}</Label>
            {children}
            {hint && <p className="text-caption text-neutral-500">{hint}</p>}
        </div>
    );
}

export function PaymentStepEditor({
    value,
    onChange,
}: {
    value: PaymentStepConfig;
    onChange: (value: PaymentStepConfig) => void;
}) {
    const { t } = useTranslation(NS);
    const set = (patch: Partial<PaymentStepConfig>) => onChange({ ...value, ...patch });
    return (
        <div className="flex flex-col gap-4">
            <div className="flex flex-col gap-4 sm:flex-row">
                <Field
                    id="payment-amount"
                    label={t('payment.amount')}
                    hint={t('payment.amountHint')}
                >
                    <MyInput
                        id="payment-amount"
                        inputType="text"
                        inputMode="decimal"
                        inputPlaceholder="1500"
                        input={value.amount}
                        onChangeFunction={(e) => set({ amount: e.target.value })}
                        className="sm:w-full"
                    />
                </Field>
                <Field
                    id="payment-days"
                    label={t('payment.dueInDays')}
                    hint={t('payment.dueInDaysHint')}
                >
                    <MyInput
                        id="payment-days"
                        inputType="text"
                        inputMode="numeric"
                        inputPlaceholder="7"
                        input={value.due_in_days}
                        onChangeFunction={(e) => set({ due_in_days: e.target.value })}
                        className="sm:w-full"
                    />
                </Field>
            </div>
            <Field id="payment-title" label={t('payment.title')} hint={t('payment.titleHint')}>
                <MyInput
                    id="payment-title"
                    inputType="text"
                    inputPlaceholder={t('payment.titlePlaceholder')}
                    input={value.title}
                    onChangeFunction={(e) => set({ title: e.target.value })}
                    className="sm:w-full"
                    maxLength={200}
                />
            </Field>
            <Field id="payment-note" label={t('common.instructions')}>
                <Textarea
                    id="payment-note"
                    value={value.instructions}
                    onChange={(e) => set({ instructions: e.target.value })}
                    rows={2}
                    maxLength={1000}
                />
            </Field>
        </div>
    );
}

export function DocumentsStepEditor({
    value,
    onChange,
}: {
    value: DocumentsStepConfig;
    onChange: (value: DocumentsStepConfig) => void;
}) {
    const { t } = useTranslation(NS);
    const setDocument = (index: number, patch: Partial<DocumentConfig>) =>
        onChange({
            ...value,
            documents: value.documents.map((d, i) => (i === index ? { ...d, ...patch } : d)),
        });
    const add = (document: Omit<DocumentConfig, 'key'>) =>
        onChange({ ...value, documents: [...value.documents, { key: newKey(), ...document }] });

    const used = new Set(value.documents.map((d) => d.name.trim().toLowerCase()));
    const suggestions = DOCUMENT_SUGGESTIONS.map((s) => ({
        ...s,
        name: t(`suggestions.${s.id}`),
    })).filter((s) => !used.has(s.name.toLowerCase()));

    return (
        <div className="flex flex-col gap-4">
            {value.documents.map((document, index) => (
                <DocumentEditor
                    key={document.key}
                    value={document}
                    onChange={(patch) => setDocument(index, patch)}
                    onRemove={() =>
                        onChange({
                            ...value,
                            documents: value.documents.filter((_, i) => i !== index),
                        })
                    }
                />
            ))}

            <div className="flex flex-col gap-2">
                <p className="text-caption text-neutral-500">{t('documents.addHint')}</p>
                <div className="flex flex-wrap gap-2">
                    {suggestions.map((s) => (
                        <MyButton
                            key={s.id}
                            type="button"
                            buttonType="secondary"
                            scale="small"
                            onClick={() =>
                                add({
                                    name: s.name,
                                    description: '',
                                    required: true,
                                    details: s.details.map(({ id, ...rest }) => ({
                                        key: newKey(),
                                        label: t(`suggestedDetails.${id}`),
                                        ...rest,
                                    })),
                                })
                            }
                        >
                            <Plus size={14} /> {s.name}
                        </MyButton>
                    ))}
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="small"
                        onClick={() =>
                            add({ name: '', description: '', required: true, details: [] })
                        }
                    >
                        <Plus size={14} /> {t('documents.addOther')}
                    </MyButton>
                </div>
            </div>

            <div className="flex items-center justify-between gap-4 border-t border-neutral-100 pt-3">
                <div className="min-w-0">
                    <Label htmlFor="documents-review" className="cursor-pointer text-body">
                        {t('documents.review')}
                    </Label>
                    <p className="text-caption text-neutral-500">
                        {value.review_required
                            ? t('documents.reviewOnHint')
                            : t('documents.reviewOffHint')}
                    </p>
                </div>
                <Switch
                    id="documents-review"
                    checked={value.review_required}
                    onCheckedChange={(v) => onChange({ ...value, review_required: v })}
                />
            </div>

            <Field id="documents-note" label={t('common.instructions')}>
                <Textarea
                    id="documents-note"
                    value={value.instructions}
                    onChange={(e) => onChange({ ...value, instructions: e.target.value })}
                    rows={2}
                    maxLength={1000}
                />
            </Field>
        </div>
    );
}

function DocumentEditor({
    value,
    onChange,
    onRemove,
}: {
    value: DocumentConfig;
    onChange: (patch: Partial<DocumentConfig>) => void;
    onRemove: () => void;
}) {
    const { t } = useTranslation(NS);
    const id = `document-${value.key}`;
    const setDetail = (index: number, patch: Partial<DocumentDetailConfig>) =>
        onChange({ details: value.details.map((d, i) => (i === index ? { ...d, ...patch } : d)) });

    return (
        <div className="flex flex-col gap-3 rounded-lg border border-neutral-200 p-3">
            <div className="flex items-center gap-2">
                <div className="min-w-0 flex-1">
                    <MyInput
                        inputType="text"
                        aria-label={t('documents.name')}
                        inputPlaceholder={t('documents.namePlaceholder')}
                        input={value.name}
                        onChangeFunction={(e) => onChange({ name: e.target.value })}
                        className="sm:w-full"
                        maxLength={200}
                    />
                </div>
                <div className="flex shrink-0 items-center gap-2">
                    <Switch
                        aria-label={t('documents.required')}
                        id={`${id}-required`}
                        checked={value.required}
                        onCheckedChange={(required) => onChange({ required })}
                    />
                    <Label htmlFor={`${id}-required`} className="cursor-pointer text-caption">
                        {t('documents.required')}
                    </Label>
                </div>
                <MyButton
                    type="button"
                    buttonType="text"
                    scale="small"
                    layoutVariant="icon"
                    aria-label={t('documents.remove', { name: value.name })}
                    onClick={onRemove}
                >
                    <Trash size={16} />
                </MyButton>
            </div>
            <MyInput
                inputType="text"
                aria-label={t('documents.hint')}
                inputPlaceholder={t('documents.hintPlaceholder')}
                input={value.description}
                onChangeFunction={(e) => onChange({ description: e.target.value })}
                className="sm:w-full"
                maxLength={500}
            />

            <div className="flex flex-col gap-2 rounded-md bg-neutral-50 p-3">
                <div>
                    <p className="text-caption font-semibold text-neutral-700">
                        {t('documents.readTitle')}
                    </p>
                    <p className="text-caption text-neutral-500">
                        {value.details.length > 0
                            ? t('documents.readHint')
                            : t('documents.readEmpty')}
                    </p>
                </div>
                {value.details.map((detail, index) => (
                    <div key={detail.key} className="flex flex-wrap items-center gap-2">
                        <div className="min-w-40 flex-1">
                            <MyInput
                                inputType="text"
                                aria-label={t('documents.detailName')}
                                inputPlaceholder={t('documents.detailPlaceholder')}
                                input={detail.label}
                                onChangeFunction={(e) =>
                                    setDetail(index, { label: e.target.value })
                                }
                                className="sm:w-full"
                                maxLength={200}
                            />
                        </div>
                        <Select
                            value={
                                detail.last_four_only ? 'LAST_FOUR' : detail.compare_with ?? 'NONE'
                            }
                            onValueChange={(choice) =>
                                setDetail(index, {
                                    last_four_only: choice === 'LAST_FOUR',
                                    compare_with: (COMPARE_WITH as string[]).includes(choice)
                                        ? (choice as CompareWith)
                                        : null,
                                })
                            }
                        >
                            <SelectTrigger
                                className="h-9 w-64"
                                aria-label={t('documents.detailUse', { name: detail.label })}
                            >
                                <SelectValue />
                            </SelectTrigger>
                            <SelectContent>
                                <SelectItem value="NONE">{t('documents.use.NONE')}</SelectItem>
                                {COMPARE_WITH.map((c) => (
                                    <SelectItem key={c} value={c}>
                                        {t(`documents.use.${c}`)}
                                    </SelectItem>
                                ))}
                                <SelectItem value="LAST_FOUR">
                                    {t('documents.use.LAST_FOUR')}
                                </SelectItem>
                            </SelectContent>
                        </Select>
                        <MyButton
                            type="button"
                            buttonType="text"
                            scale="small"
                            layoutVariant="icon"
                            aria-label={t('documents.remove', { name: detail.label })}
                            onClick={() =>
                                onChange({ details: value.details.filter((_, i) => i !== index) })
                            }
                        >
                            <Trash size={16} />
                        </MyButton>
                    </div>
                ))}
                <div>
                    <MyButton
                        type="button"
                        buttonType="text"
                        scale="small"
                        disable={value.details.length >= 15}
                        onClick={() =>
                            onChange({ details: [...value.details, { key: newKey(), label: '' }] })
                        }
                    >
                        <Plus size={14} /> {t('documents.addDetail')}
                    </MyButton>
                </div>
            </div>
        </div>
    );
}
