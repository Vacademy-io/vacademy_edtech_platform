import { useEffect, useMemo, useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import {
    Buildings,
    ChalkboardTeacher,
    GraduationCap,
    PencilSimpleLine,
} from '@phosphor-icons/react';
import type { Icon } from '@phosphor-icons/react';
import { MyDialog } from '@/components/design-system/dialog';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { Checkbox } from '@/components/ui/checkbox';
import { Label } from '@/components/ui/label';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { fallbackCurrency } from '@/utils/institute-currency';
import { intakesKey, useIntakes } from '@/components/shared/intakes/intakes';
import { onboardingFlowsKey, type OnboardingFlowDTO } from '../-services/onboarding-service';
import {
    PROCESS_TEMPLATES,
    createFromTemplate,
    feesMissingAmount,
    type TemplateId,
} from '../-services/process-templates';
import { STEP_TYPE_ICON } from './step-type-editors';

const TEMPLATE_ICON: Record<TemplateId, Icon> = {
    school: Buildings,
    college: GraduationCap,
    coaching: ChalkboardTeacher,
};

const NO_INTAKE = 'none';

interface ProcessTemplateDialogProps {
    instituteId: string;
    open: boolean;
    onOpenChange: (open: boolean) => void;
    /** They would rather add every step themselves. */
    onStartEmpty: () => void;
    onCreated: (flow: OnboardingFlowDTO) => void;
    /** Opens on this template instead of the picker. */
    initialTemplate?: TemplateId;
}

/** New process: pick a ready-made one, untick what the institute does not do, and it is built. */
export function ProcessTemplateDialog({
    instituteId,
    open,
    onOpenChange,
    onStartEmpty,
    onCreated,
    initialTemplate,
}: ProcessTemplateDialogProps) {
    const { t } = useTranslation('audienceManagerProcessTemplates');
    const { t: tTypes } = useTranslation('audienceManagerOnboardingStepTypes');
    const queryClient = useQueryClient();
    const intakes = useIntakes(open ? instituteId : undefined);

    const [templateId, setTemplateId] = useState<TemplateId | null>(null);
    const [name, setName] = useState('');
    const [steps, setSteps] = useState<string[]>([]);
    const [amounts, setAmounts] = useState<Record<string, string>>({});
    const [intakeId, setIntakeId] = useState(NO_INTAKE);

    const template = PROCESS_TEMPLATES.find((item) => item.id === templateId);
    // An intake already taking applications keeps the process it has.
    const freeIntakes = useMemo(
        () =>
            (intakes.data ?? []).filter(
                (intake) => intake.status === 'ACTIVE' && !intake.applications?.flow_id
            ),
        [intakes.data]
    );

    const choose = (id: TemplateId) => {
        const chosen = PROCESS_TEMPLATES.find((item) => item.id === id);
        setTemplateId(id);
        setName(t(`templates.${id}.name`));
        setSteps((chosen?.steps ?? []).filter((step) => step.on).map((step) => step.key));
        setAmounts({});
        setIntakeId(NO_INTAKE);
    };

    // Each opening starts afresh: on the picker, or on the template the caller asked for.
    useEffect(() => {
        if (!open) return;
        if (initialTemplate) choose(initialTemplate);
        else setTemplateId(null);
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [open, initialTemplate]);

    const missing = templateId ? feesMissingAmount({ template: templateId, steps, amounts }) : [];
    const ready = !!template && name.trim().length > 0 && steps.length > 0 && missing.length === 0;

    const { mutate: create, isPending } = useMutation({
        mutationFn: () =>
            createFromTemplate(
                instituteId,
                {
                    template: templateId as TemplateId,
                    name,
                    steps,
                    amounts,
                    intake: freeIntakes.find((intake) => intake.id === intakeId) ?? null,
                },
                t,
                tTypes
            ),
        onSuccess: (flow) => {
            toast.success(t('created'));
            onOpenChange(false);
            onCreated(flow);
        },
        // Whatever was made before the failure is an ordinary draft they can finish or delete.
        onError: () => toast.error(t('failed')),
        onSettled: () => {
            void queryClient.invalidateQueries({ queryKey: onboardingFlowsKey(instituteId) });
            void queryClient.invalidateQueries({ queryKey: intakesKey(instituteId) });
        },
    });

    const footer = template ? (
        <div className="flex w-full items-center justify-between gap-2">
            <MyButton
                type="button"
                buttonType="secondary"
                scale="medium"
                disable={isPending}
                onClick={() => setTemplateId(null)}
            >
                {t('back')}
            </MyButton>
            <MyButton
                type="button"
                buttonType="primary"
                scale="medium"
                disable={!ready || isPending}
                onClick={() => create()}
            >
                {isPending ? t('creating') : t('create')}
            </MyButton>
        </div>
    ) : undefined;

    return (
        <MyDialog
            open={open}
            onOpenChange={(next) => !isPending && onOpenChange(next)}
            heading={template ? t(`templates.${template.id}.name`) : t('title')}
            footer={footer}
            dialogWidth="max-w-xl"
        >
            {!template ? (
                <div className="flex flex-col gap-3 p-6">
                    <p className="text-body text-neutral-600">{t('pick')}</p>
                    {PROCESS_TEMPLATES.map((item) => {
                        const TemplateIcon = TEMPLATE_ICON[item.id];
                        return (
                            <button
                                key={item.id}
                                type="button"
                                onClick={() => choose(item.id)}
                                className="flex items-start gap-3 rounded-lg border border-neutral-200 p-4 text-start transition-colors hover:border-primary-300 hover:bg-primary-50"
                            >
                                <span className="flex size-10 shrink-0 items-center justify-center rounded-lg bg-primary-50 text-primary-500">
                                    <TemplateIcon size={22} weight="duotone" />
                                </span>
                                <span className="min-w-0">
                                    <span className="block text-body font-medium text-neutral-900">
                                        {t(`templates.${item.id}.name`)}
                                    </span>
                                    <span className="block text-caption text-neutral-500">
                                        {t(`templates.${item.id}.text`)}
                                    </span>
                                </span>
                            </button>
                        );
                    })}
                    <button
                        type="button"
                        onClick={() => {
                            onOpenChange(false);
                            onStartEmpty();
                        }}
                        className="flex items-start gap-3 rounded-lg border border-dashed border-neutral-300 p-4 text-start transition-colors hover:border-primary-300 hover:bg-primary-50"
                    >
                        <span className="flex size-10 shrink-0 items-center justify-center rounded-lg bg-neutral-100 text-neutral-500">
                            <PencilSimpleLine size={22} />
                        </span>
                        <span className="min-w-0">
                            <span className="block text-body font-medium text-neutral-900">
                                {t('blank.name')}
                            </span>
                            <span className="block text-caption text-neutral-500">
                                {t('blank.text')}
                            </span>
                        </span>
                    </button>
                </div>
            ) : (
                <div className="flex flex-col gap-5 p-6">
                    <div className="flex flex-col gap-1.5">
                        <Label htmlFor="template-name">{t('name')}</Label>
                        <MyInput
                            id="template-name"
                            inputType="text"
                            input={name}
                            onChangeFunction={(event) => setName(event.target.value)}
                            className="w-full"
                        />
                    </div>

                    <div className="flex flex-col gap-2">
                        <div>
                            <p className="text-body font-medium text-neutral-900">
                                {t('stepsTitle')}
                            </p>
                            <p className="text-caption text-neutral-500">{t('stepsHint')}</p>
                        </div>
                        <ul className="flex flex-col divide-y divide-neutral-100 rounded-lg border border-neutral-200">
                            {template.steps.map((step) => {
                                const StepIcon = STEP_TYPE_ICON[step.type];
                                const ticked = steps.includes(step.key);
                                const id = `template-step-${step.key}`;
                                return (
                                    <li
                                        key={step.key}
                                        className="flex flex-wrap items-center gap-3 px-3 py-2.5"
                                    >
                                        <Checkbox
                                            id={id}
                                            checked={ticked}
                                            onCheckedChange={(next) =>
                                                setSteps((current) =>
                                                    next
                                                        ? [...current, step.key]
                                                        : current.filter((key) => key !== step.key)
                                                )
                                            }
                                        />
                                        <StepIcon size={18} className="shrink-0 text-neutral-500" />
                                        <Label
                                            htmlFor={id}
                                            className="min-w-0 flex-1 cursor-pointer text-body"
                                        >
                                            {t(`steps.${step.key}`)}
                                            <span className="ms-2 text-caption text-neutral-500">
                                                {tTypes(`types.${step.type}.name`)}
                                            </span>
                                        </Label>
                                        {step.type === 'PAYMENT' && ticked && (
                                            <MyInput
                                                inputType="number"
                                                inputPlaceholder={t('amount', {
                                                    currency: fallbackCurrency(),
                                                })}
                                                aria-label={t('amountFor', {
                                                    step: t(`steps.${step.key}`),
                                                    currency: fallbackCurrency(),
                                                })}
                                                input={amounts[step.key] ?? ''}
                                                onChangeFunction={(event) =>
                                                    setAmounts((current) => ({
                                                        ...current,
                                                        [step.key]: event.target.value,
                                                    }))
                                                }
                                                className="w-36"
                                            />
                                        )}
                                    </li>
                                );
                            })}
                        </ul>
                        {missing.length > 0 && (
                            <p className="text-caption text-warning-700">{t('amountNeeded')}</p>
                        )}
                    </div>

                    <div className="flex flex-col gap-1.5">
                        <Label htmlFor="template-intake">{t('useFor')}</Label>
                        {freeIntakes.length === 0 ? (
                            <p className="text-caption text-neutral-500">{t('noIntakes')}</p>
                        ) : (
                            <>
                                <Select value={intakeId} onValueChange={setIntakeId}>
                                    <SelectTrigger id="template-intake">
                                        <SelectValue />
                                    </SelectTrigger>
                                    <SelectContent>
                                        <SelectItem value={NO_INTAKE}>{t('notNow')}</SelectItem>
                                        {freeIntakes.map((intake) => (
                                            <SelectItem key={intake.id} value={intake.id}>
                                                {intake.name}
                                            </SelectItem>
                                        ))}
                                    </SelectContent>
                                </Select>
                                <p className="text-caption text-neutral-500">{t('useForHint')}</p>
                            </>
                        )}
                    </div>
                </div>
            )}
        </MyDialog>
    );
}
