/** Lead profile: what this person asked about, one entry per lead, and a way to change it. */
import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { PencilSimple, Plus } from '@phosphor-icons/react';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import {
    fetchPersonInterests,
    intakesKey,
    programmeName,
    setLeadInterest,
    useIntakes,
    type InterestChoice,
} from './intakes';
import { IntakeChoiceFields } from './intake-choice-fields';

export function LeadInterestCard({
    userId,
    responseId,
}: {
    userId: string;
    /** The lead that is open, for adding a first interest. */
    responseId?: string | null;
}) {
    const { t } = useTranslation('intakes');
    const queryClient = useQueryClient();
    const instituteId = useInstituteDetailsStore((s) => s.instituteDetails?.id) ?? '';
    const { intakes, active } = useIntakes(instituteId);
    const key = ['lead-interests', instituteId, userId];
    const { data: interests = [] } = useQuery({
        queryKey: key,
        queryFn: () => fetchPersonInterests(instituteId, userId),
        enabled: !!instituteId && !!userId && intakes.length > 0,
        staleTime: 60 * 1000,
    });
    const [editing, setEditing] = useState<string | null>(null);
    const [choice, setChoice] = useState<InterestChoice>({ intakeId: '', programmeIds: [] });

    const { mutate: save, isPending } = useMutation({
        mutationFn: () => setLeadInterest(instituteId, [editing ?? ''], choice),
        onSuccess: () => {
            toast.success(t('interest.saved'));
            setEditing(null);
            void queryClient.invalidateQueries({ queryKey: key });
            void queryClient.invalidateQueries({ queryKey: intakesKey(instituteId) });
            void queryClient.invalidateQueries({ queryKey: ['recent-leads'] });
            void queryClient.invalidateQueries({ queryKey: ['campaignUsers'] });
        },
        onError: () => toast.error(t('interest.saveError')),
    });

    if (intakes.length === 0) return null;

    const open = (lead: string) => {
        const current = interests.find((i) => i.response_id === lead);
        const intake = intakes.find((i) => i.id === current?.intake_id);
        const offered = new Set((intake?.programmes ?? []).map((p) => p.id));
        setChoice({
            intakeId: intake?.id ?? '',
            programmeIds: (current?.programmes ?? [])
                .map((p) => p.id)
                .filter((id) => offered.has(id)),
        });
        setEditing(lead);
    };
    const canAdd = !!responseId && !interests.some((i) => i.response_id === responseId);
    // An archived intake stays pickable for a lead that is already in it.
    const pickable = intakes.filter((i) => active.includes(i) || i.id === choice.intakeId);

    return (
        <div className="flex flex-col gap-2 rounded-xl border border-neutral-100 p-3">
            <div className="flex items-center justify-between gap-2">
                <p className="text-caption text-neutral-500">{t('interest.title')}</p>
                {canAdd && (
                    <MyButton buttonType="text" scale="small" onClick={() => open(responseId)}>
                        <Plus size={14} /> {t('interest.add')}
                    </MyButton>
                )}
            </div>
            {interests.length === 0 && (
                <p className="text-body text-neutral-500">{t('interest.none')}</p>
            )}
            {interests.map((i) => (
                <div key={i.response_id} className="flex items-start justify-between gap-2">
                    <div className="min-w-0">
                        <p className="text-caption font-medium text-neutral-600">{i.intake_name}</p>
                        {i.programmes.length === 0 ? (
                            <p className="text-body text-neutral-500">{t('undecided')}</p>
                        ) : (
                            <ol className="text-body text-neutral-800">
                                {i.programmes.map((p, n) => (
                                    <li key={p.id}>
                                        {i.programmes.length > 1 ? `${n + 1}. ` : ''}
                                        {programmeName(p)}
                                    </li>
                                ))}
                            </ol>
                        )}
                    </div>
                    <button
                        type="button"
                        onClick={() => open(i.response_id)}
                        aria-label={t('interest.change')}
                        title={t('interest.change')}
                        className="rounded p-1 text-neutral-400 hover:bg-neutral-50 hover:text-primary-500"
                    >
                        <PencilSimple size={16} />
                    </button>
                </div>
            ))}
            <MyDialog
                heading={t('interest.title')}
                open={editing !== null}
                onOpenChange={(next) => !next && setEditing(null)}
                dialogWidth="w-full max-w-md"
                footer={
                    <div className="flex w-full justify-end gap-2">
                        <MyButton
                            buttonType="secondary"
                            scale="medium"
                            onClick={() => setEditing(null)}
                        >
                            {t('cancel')}
                        </MyButton>
                        <MyButton
                            buttonType="primary"
                            scale="medium"
                            disable={isPending}
                            onClick={() => save()}
                        >
                            {t('save')}
                        </MyButton>
                    </div>
                }
            >
                <div className="flex flex-col gap-4 p-6">
                    <IntakeChoiceFields
                        intakes={pickable}
                        value={choice}
                        onChange={setChoice}
                        disabled={isPending}
                        noneLabel={t('choice.noIntake')}
                        inDialog
                    />
                </div>
            </MyDialog>
        </div>
    );
}
