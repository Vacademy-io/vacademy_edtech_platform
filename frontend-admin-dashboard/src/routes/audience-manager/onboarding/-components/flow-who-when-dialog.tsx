/** Edit who a flow is for and what starts it. */
import { useEffect, useState } from 'react';
import { useMutation } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { MultiSelectFilter } from '@/components/shared/leads/multi-select-filter';
import { instituteTerms } from '@/components/shared/crm-enhance/institute-terms';
import { Label } from '@/components/ui/label';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import {
    AUDIENCE_LIST_KEYS,
    ONBOARDING_START_EVENTS,
    audienceListTerm,
    type FlowRuleOptions,
    type OnboardingAudienceRule,
    type OnboardingStartEvent,
    type OnboardingStartRule,
} from '../-services/flow-rules';
import { updateOnboardingFlow, type OnboardingFlowDTO } from '../-services/onboarding-service';

type StartChoice = 'MANUAL' | OnboardingStartEvent;
type LearnerChoice = 'ANY' | 'NEW' | 'RETURNING';

export function FlowWhoWhenDialog({
    flow,
    options,
    open,
    onOpenChange,
    onSaved,
}: {
    flow: OnboardingFlowDTO;
    options: FlowRuleOptions;
    open: boolean;
    onOpenChange: (open: boolean) => void;
    onSaved: () => void;
}) {
    const { t } = useTranslation('audienceManagerOnboardingRules');
    const terms = instituteTerms();
    const [audience, setAudience] = useState<OnboardingAudienceRule>({});
    const [start, setStart] = useState<OnboardingStartRule>({});

    useEffect(() => {
        if (!open) return;
        setAudience(flow.audience_rule ?? {});
        setStart(flow.start_rule ?? {});
    }, [open, flow]);

    const { mutate: save, isPending } = useMutation({
        // An empty object clears a rule; leaving the key out would keep the old one.
        mutationFn: () =>
            updateOnboardingFlow(flow.id, { audience_rule: audience, start_rule: start }),
        onSuccess: () => {
            toast.success(t('toasts.saved'));
            onOpenChange(false);
            onSaved();
        },
        onError: () => toast.error(t('toasts.saveError')),
    });

    const needsStatus =
        start.on === 'LEAD_STATUS_CHANGED' && (start.lead_status_keys ?? []).length === 0;
    const startChoices: StartChoice[] = ['MANUAL', ...ONBOARDING_START_EVENTS];
    const learnerChoices: LearnerChoice[] = ['ANY', 'NEW', 'RETURNING'];
    // A list with nothing to pick (no branches, no lead lists) is only noise, unless a saved
    // rule still uses it and the admin needs to see and clear that.
    const shownLists = AUDIENCE_LIST_KEYS.filter(
        (key) => options.lists[key].length > 0 || (audience[key] ?? []).length > 0
    );

    return (
        <MyDialog
            open={open}
            onOpenChange={onOpenChange}
            heading={t('dialog.heading')}
            dialogWidth="max-w-2xl"
            footer={
                <div className="flex w-full items-center justify-end gap-2">
                    <MyButton
                        buttonType="secondary"
                        scale="medium"
                        onClick={() => onOpenChange(false)}
                        disable={isPending}
                    >
                        {t('dialog.cancel')}
                    </MyButton>
                    <MyButton
                        buttonType="primary"
                        scale="medium"
                        onClick={() => save()}
                        disable={isPending || needsStatus}
                    >
                        {isPending ? t('dialog.saving') : t('dialog.save')}
                    </MyButton>
                </div>
            }
        >
            <div className="flex flex-col gap-8 p-6">
                <section className="flex flex-col gap-4">
                    <div>
                        <h3 className="text-subtitle font-semibold text-neutral-900">
                            {t('who.title')}
                        </h3>
                        <p className="text-caption text-neutral-500">{t('who.help')}</p>
                    </div>
                    <RadioGroup
                        value={audience.learner_type ?? 'ANY'}
                        onValueChange={(v) =>
                            setAudience((a) => ({
                                ...a,
                                learner_type: v === 'ANY' ? undefined : (v as 'NEW' | 'RETURNING'),
                            }))
                        }
                        className="flex flex-wrap gap-x-6 gap-y-2"
                        aria-label={t('who.title')}
                    >
                        {learnerChoices.map((choice) => (
                            <div key={choice} className="flex items-center gap-2">
                                <RadioGroupItem value={choice} id={`onb-learner-${choice}`} />
                                <Label
                                    htmlFor={`onb-learner-${choice}`}
                                    className="text-body font-regular text-neutral-700"
                                >
                                    {t(`who.learnerType.${choice}`)}
                                </Label>
                            </div>
                        ))}
                    </RadioGroup>
                    <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
                        {shownLists.map((key) => (
                            <div key={key} className="flex min-w-0 flex-col gap-1.5">
                                <Label className="text-caption text-neutral-600">
                                    {audienceListTerm(key) ?? t('who.leadList')}
                                </Label>
                                <MultiSelectFilter
                                    label={t('who.any')}
                                    options={options.lists[key]}
                                    selected={audience[key] ?? []}
                                    onChange={(values) =>
                                        setAudience((a) => ({ ...a, [key]: values }))
                                    }
                                    widthClass="w-full"
                                    showSelectedLabel
                                    placeholder={t('who.search')}
                                />
                            </div>
                        ))}
                    </div>
                </section>

                <section className="flex flex-col gap-4">
                    <div>
                        <h3 className="text-subtitle font-semibold text-neutral-900">
                            {t('when.title')}
                        </h3>
                        <p className="text-caption text-neutral-500">{t('when.help')}</p>
                    </div>
                    <RadioGroup
                        value={start.on ?? 'MANUAL'}
                        onValueChange={(v) =>
                            setStart(v === 'MANUAL' ? {} : { on: v as OnboardingStartEvent })
                        }
                        aria-label={t('when.title')}
                    >
                        {startChoices.map((choice) => (
                            <div key={choice} className="flex items-center gap-2">
                                <RadioGroupItem value={choice} id={`onb-start-${choice}`} />
                                <Label
                                    htmlFor={`onb-start-${choice}`}
                                    className="text-body font-regular text-neutral-700"
                                >
                                    {choice === 'MANUAL'
                                        ? t('when.manual')
                                        : t(`when.events.${choice}`, {
                                              batch: terms.batch.toLowerCase(),
                                          })}
                                </Label>
                            </div>
                        ))}
                    </RadioGroup>
                    {start.on === 'LEAD_STATUS_CHANGED' && (
                        <div className="flex flex-col gap-1.5 sm:max-w-xs">
                            <Label className="text-caption text-neutral-600">
                                {t('when.statusLabel')}
                            </Label>
                            <MultiSelectFilter
                                label={t('when.pickStatus')}
                                options={options.statuses}
                                selected={start.lead_status_keys ?? []}
                                onChange={(values) =>
                                    setStart((s) => ({ ...s, lead_status_keys: values }))
                                }
                                widthClass="w-full"
                                showSelectedLabel
                                placeholder={t('who.search')}
                            />
                        </div>
                    )}
                    {start.on && (
                        <p className="rounded-lg bg-neutral-50 p-3 text-caption text-neutral-600">
                            {t('when.autoNote')}
                        </p>
                    )}
                </section>
            </div>
        </MyDialog>
    );
}
