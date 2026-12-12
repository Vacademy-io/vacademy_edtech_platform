/** Put one person in a batch: the batches of the course they took first, then the rest of the intake. */
import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { CheckCircle } from '@phosphor-icons/react';
import { AsyncSearchableSelect } from '@/components/design-system/async-searchable-select';
import { MyButton } from '@/components/design-system/button';
import { SearchableSelect } from '@/components/design-system/searchable-select';
import { courseName, refreshApplications } from '@/components/shared/applications/applications';
import { instituteTerms } from '@/components/shared/crm-enhance/institute-terms';
import { Checkbox } from '@/components/ui/checkbox';
import { ElectiveChoiceFields } from '@/components/shared/electives/elective-choice-fields';
import {
    electivesOf,
    unfinishedGroup,
    useBatchElectives,
} from '@/components/shared/electives/electives';
import { Label } from '@/components/ui/label';
import { formatCurrency } from '@/lib/formatters';
import { fallbackCurrency } from '@/utils/institute-currency';
import {
    completeStepInstance,
    searchPackageSessions,
} from '@/routes/audience-manager/onboarding/-services/onboarding-service';
import { serverMessage } from '@/routes/audience-manager/onboarding/-services/step-types';
import {
    enrolFeePlansKey,
    feePlanToUse,
    feeTotal,
    fetchEnrolFeePlans,
    fetchOnboardingEnrol,
    onboardingEnrolKey,
    type OnboardingEnrol,
} from '@/routes/audience-manager/onboarding/-services/step-work-types';
import { StepDialogShell, type StepDialogProps } from './onboarding-step-dialog-parts';

/** The only batch of the course they took is picked already; otherwise staff choose. */
export function startingBatch(enrol: OnboardingEnrol | undefined): string {
    const batches = (enrol?.programmes ?? []).filter((p) => p.chosen).flatMap((p) => p.batches);
    return batches.length === 1 ? batches[0]!.id : '';
}

export function OnboardingEnrolDialog({
    stepInstanceId,
    stepName,
    stepStatus,
    onClose,
    onChanged,
}: StepDialogProps) {
    const { t } = useTranslation('audienceManagerOnboardingStepTypes');
    const terms = instituteTerms();
    const queryClient = useQueryClient();
    const { data: enrol, ...query } = useQuery({
        queryKey: onboardingEnrolKey(stepInstanceId),
        queryFn: () => fetchOnboardingEnrol(stepInstanceId),
        refetchOnWindowFocus: false,
    });
    const [picked, setPicked] = useState<{ id: string; label?: string } | null>(null);
    const batchId = picked?.id ?? startingBatch(enrol);
    const [pickedPlan, setPickedPlan] = useState('');
    const plans = useQuery({
        queryKey: enrolFeePlansKey(stepInstanceId, batchId),
        queryFn: () => fetchEnrolFeePlans(stepInstanceId, batchId),
        enabled: !!batchId,
        refetchOnWindowFocus: false,
    });
    const planId = feePlanToUse(plans.data, pickedPlan);
    const needsPlan = (plans.data?.length ?? 0) > 1 && !planId;
    const plan = plans.data?.find((item) => item.id === planId);
    const [extras, setExtras] = useState<string[]>([]);
    // Ticks made for another plan mean nothing on this one.
    const taken = extras.filter((id) => (plan?.options ?? []).some((option) => option.id === id));
    const electives = useBatchElectives(batchId || undefined);
    const groups = electives.data?.groups ?? [];
    const [pickedSubjects, setPickedSubjects] = useState<string[]>([]);
    const subjectIds = electivesOf(groups, pickedSubjects);
    const unfinished = unfinishedGroup(groups, subjectIds);
    const money = (amount: number | null) => formatCurrency(amount ?? 0, fallbackCurrency());
    const planLabel = (plan: { name: string; total: number | null }) =>
        plan.total ? `${plan.name} · ${formatCurrency(plan.total, fallbackCurrency())}` : plan.name;

    const save = useMutation({
        mutationFn: () =>
            completeStepInstance(stepInstanceId, {
                package_session_id: batchId,
                ...(planId ? { fee_plan_id: planId, fee_option_ids: taken } : {}),
                ...(subjectIds.length > 0 ? { elective_subject_ids: subjectIds } : {}),
            }),
        onSuccess: () => {
            toast.success(t('staffEnrol.enrolled'));
            void queryClient.invalidateQueries({ queryKey: onboardingEnrolKey(stepInstanceId) });
            refreshApplications(queryClient);
            onChanged();
            onClose();
        },
        onError: (error) => toast.error(serverMessage(error, t('common.failed'))),
    });

    const options = (enrol?.programmes ?? []).flatMap((p) =>
        p.batches.map((b) => ({
            value: b.id,
            label: [courseName(p), b.name].filter(Boolean).join(' · '),
            description: p.chosen ? t('staffEnrol.theirChoice') : undefined,
        }))
    );
    const done = stepStatus === 'COMPLETED' || !!enrol?.enrolled_batch_name;

    return (
        <StepDialogShell heading={stepName} onClose={onClose} query={query} loaded={!!enrol}>
            {done ? (
                <p className="flex items-center gap-2 text-body text-neutral-800">
                    <CheckCircle size={20} weight="fill" className="shrink-0 text-success-500" />
                    {enrol?.enrolled_batch_name
                        ? t('staffEnrol.joined', { batch: enrol.enrolled_batch_name })
                        : t('staffEnrol.enrolled')}
                </p>
            ) : (
                <>
                    <div className="flex min-w-0 flex-col gap-1.5">
                        <Label>{terms.batch}</Label>
                        {enrol?.has_application ? (
                            <SearchableSelect
                                modal
                                options={options}
                                value={batchId}
                                onChange={(id) => setPicked({ id })}
                                placeholder={t('staffEnrol.choose', {
                                    batch: terms.batch.toLowerCase(),
                                })}
                                searchPlaceholder={t('common.search')}
                                emptyText={t('staffEnrol.none', {
                                    batches: terms.batches.toLowerCase(),
                                })}
                            />
                        ) : (
                            <AsyncSearchableSelect
                                value={batchId}
                                selectedLabel={picked?.label}
                                onChange={(id, option) => setPicked({ id, label: option?.label })}
                                loadOptions={async (search, page) => {
                                    const found = await searchPackageSessions(search, page);
                                    return {
                                        hasMore: found.hasMore,
                                        options: found.options.map((o) => ({
                                            value: o.package_session_id,
                                            label: o.label,
                                        })),
                                    };
                                }}
                                placeholder={t('staffEnrol.choose', {
                                    batch: terms.batch.toLowerCase(),
                                })}
                                searchPlaceholder={t('common.search')}
                                emptyText={t('staffEnrol.none', {
                                    batches: terms.batches.toLowerCase(),
                                })}
                            />
                        )}
                        {enrol?.has_application && options.length === 0 && (
                            <p className="text-caption text-warning-700">
                                {t('staffEnrol.noBatches', {
                                    batches: terms.batches.toLowerCase(),
                                })}
                            </p>
                        )}
                    </div>
                    {batchId && plans.data && (
                        <div className="flex min-w-0 flex-col gap-1.5">
                            <Label>{t('staffEnrol.feePlan')}</Label>
                            {plans.data.length === 0 ? (
                                <p className="text-caption text-warning-700">
                                    {t('staffEnrol.noFeePlan', {
                                        batch: terms.batch.toLowerCase(),
                                    })}
                                </p>
                            ) : plans.data.length === 1 ? (
                                <p className="text-body text-neutral-800">
                                    {planLabel(plans.data[0]!)}
                                </p>
                            ) : (
                                <SearchableSelect
                                    modal
                                    options={plans.data.map((plan) => ({
                                        value: plan.id,
                                        label: planLabel(plan),
                                    }))}
                                    value={planId ?? ''}
                                    onChange={setPickedPlan}
                                    placeholder={t('staffEnrol.chooseFeePlan')}
                                    searchPlaceholder={t('common.search')}
                                    emptyText={t('staffEnrol.chooseFeePlan')}
                                />
                            )}
                            {plan && (plan.options ?? []).length > 0 && (
                                <div className="flex flex-col gap-2 rounded-lg border border-neutral-200 p-3">
                                    <p className="text-caption font-medium text-neutral-700">
                                        {t('staffEnrol.extras')}
                                    </p>
                                    {(plan.options ?? []).map((option) => {
                                        const id = `enrol-extra-${option.id}`;
                                        return (
                                            <div
                                                key={option.id}
                                                className="flex items-center gap-2"
                                            >
                                                <Checkbox
                                                    id={id}
                                                    checked={taken.includes(option.id)}
                                                    onCheckedChange={(next) =>
                                                        setExtras((current) =>
                                                            next
                                                                ? [...current, option.id]
                                                                : current.filter(
                                                                      (x) => x !== option.id
                                                                  )
                                                        )
                                                    }
                                                />
                                                <Label
                                                    htmlFor={id}
                                                    className="min-w-0 flex-1 cursor-pointer text-body"
                                                >
                                                    {option.name}
                                                </Label>
                                                <span className="text-body text-neutral-700">
                                                    {money(option.total)}
                                                </span>
                                            </div>
                                        );
                                    })}
                                    <p className="border-t border-neutral-100 pt-2 text-body font-medium text-neutral-900">
                                        {t('staffEnrol.total', {
                                            amount: money(feeTotal(plan, taken)),
                                        })}
                                    </p>
                                </div>
                            )}
                            {plans.data.length > 0 && (
                                <p className="text-caption text-neutral-500">
                                    {t('staffEnrol.billsHint')}
                                </p>
                            )}
                        </div>
                    )}
                    {batchId && groups.length > 0 && (
                        <div className="flex min-w-0 flex-col gap-2 rounded-lg border border-neutral-200 p-3">
                            <Label>{t('staffEnrol.electives')}</Label>
                            <ElectiveChoiceFields
                                groups={groups}
                                subjects={electives.data?.subjects ?? []}
                                chosen={subjectIds}
                                onChange={setPickedSubjects}
                                idPrefix="enrol"
                            />
                            <p className="text-caption text-neutral-500">
                                {t('staffEnrol.electivesHint')}
                            </p>
                        </div>
                    )}
                    <div className="flex justify-end gap-2">
                        <MyButton buttonType="secondary" scale="medium" onClick={onClose}>
                            {t('common.cancel')}
                        </MyButton>
                        <MyButton
                            buttonType="primary"
                            scale="medium"
                            disable={
                                !batchId ||
                                plans.isLoading ||
                                needsPlan ||
                                !!unfinished ||
                                save.isPending
                            }
                            onClick={() => save.mutate()}
                        >
                            {t('staffEnrol.enrol')}
                        </MyButton>
                    </div>
                </>
            )}
        </StepDialogShell>
    );
}
