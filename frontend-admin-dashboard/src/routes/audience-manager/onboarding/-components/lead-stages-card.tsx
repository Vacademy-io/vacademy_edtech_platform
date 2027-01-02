/**
 * "Lead stage" of one process: where the lead goes when the family reaches a step, is offered a place or is
 * closed. Saves staff moving every lead by hand; a place left alone changes nothing.
 */
import { useEffect, useMemo, useState, type ReactNode } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { Path } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { statusPathLabel, useLeadStatuses } from '@/hooks/use-lead-statuses';
import { SectionCard } from '@/routes/study-library/live-session/-components/dashboard/dashboard-charts';
import {
    draftOf,
    fetchStageRules,
    isChanged,
    placesOf,
    rulesOf,
    saveStageRules,
    stagesKey,
    suggest,
    type StageDraft,
} from '../-services/lead-stages';
import type { OnboardingStepDTO } from '../-services/onboarding-service';
import { serverMessage } from '../-services/step-types';

const LEAVE = 'leave';

export function LeadStagesCard({ flowId, steps }: { flowId: string; steps: OnboardingStepDTO[] }) {
    const { t } = useTranslation('admissionStages');
    const queryClient = useQueryClient();
    const { statuses, isLoading } = useLeadStatuses();
    const rules = useQuery({
        queryKey: stagesKey(flowId),
        queryFn: () => fetchStageRules(flowId),
        retry: 1,
        refetchOnWindowFocus: false,
    });
    const saved = useMemo(() => (rules.data ? draftOf(rules.data) : null), [rules.data]);
    const places = useMemo(() => placesOf(steps), [steps]);
    const [draft, setDraft] = useState<StageDraft | null>(null);
    useEffect(() => setDraft(saved), [saved]);

    const save = useMutation({
        mutationFn: (next: StageDraft) => saveStageRules(flowId, rulesOf(next, places)),
        onSuccess: (fresh) => {
            queryClient.setQueryData(stagesKey(flowId), fresh);
            toast.success(t('saved'));
        },
        onError: (error) => toast.error(serverMessage(error, t('saveFailed'))),
    });

    const card = (children: ReactNode, right?: ReactNode) => (
        <SectionCard icon={Path} title={t('title')} subtitle={t('subtitle')} right={right}>
            {children}
        </SectionCard>
    );
    if (rules.isError) {
        return card(
            <div className="flex items-center justify-between gap-2">
                <p className="text-body text-danger-600">{t('loadFailed')}</p>
                <MyButton buttonType="secondary" scale="small" onClick={() => rules.refetch()}>
                    {t('retry')}
                </MyButton>
            </div>
        );
    }
    if (!saved || !draft || isLoading) {
        return card(<div className="h-24 animate-pulse rounded-lg bg-neutral-100" />);
    }

    const suggestion = suggest(places, statuses, draft);
    const changed = isChanged(draft, saved, places);
    return card(
        <div className="flex flex-col gap-4">
            <div className="flex flex-col divide-y divide-neutral-100 rounded-lg border border-neutral-200">
                {places.map(({ key, moment, step }) => {
                    const label = step
                        ? t('when.STEP', { step: step.step_name })
                        : t(`when.${moment}`);
                    return (
                        <div
                            key={key}
                            className="flex flex-wrap items-center justify-between gap-2 px-3 py-2.5"
                        >
                            <span className="min-w-0 flex-1 basis-52 break-words text-body text-neutral-900">
                                {label}
                            </span>
                            <Select
                                value={draft[key] || LEAVE}
                                onValueChange={(v) =>
                                    setDraft({ ...draft, [key]: v === LEAVE ? '' : v })
                                }
                            >
                                <SelectTrigger className="w-full sm:w-64" aria-label={label}>
                                    <SelectValue />
                                </SelectTrigger>
                                <SelectContent>
                                    <SelectItem value={LEAVE}>{t('leave')}</SelectItem>
                                    {statuses.map((s) => (
                                        <SelectItem key={s.id} value={s.id}>
                                            {statusPathLabel(s, statuses)}
                                        </SelectItem>
                                    ))}
                                </SelectContent>
                            </Select>
                        </div>
                    );
                })}
            </div>
            <p className="text-caption text-neutral-500">{t('rules')}</p>
            {changed && (
                <div className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-primary-200 bg-primary-50 px-4 py-3">
                    <p className="text-body text-neutral-800">{t('unsaved')}</p>
                    <div className="flex items-center gap-2">
                        <MyButton
                            buttonType="secondary"
                            scale="medium"
                            disable={save.isPending}
                            onClick={() => setDraft(saved)}
                        >
                            {t('discard')}
                        </MyButton>
                        <MyButton
                            buttonType="primary"
                            scale="medium"
                            disable={save.isPending}
                            onClick={() => save.mutate(draft)}
                        >
                            {t(save.isPending ? 'saving' : 'save')}
                        </MyButton>
                    </div>
                </div>
            )}
        </div>,
        isChanged(suggestion, draft, places) && (
            <MyButton buttonType="text" scale="small" onClick={() => setDraft(suggestion)}>
                {t('suggest')}
            </MyButton>
        )
    );
}
