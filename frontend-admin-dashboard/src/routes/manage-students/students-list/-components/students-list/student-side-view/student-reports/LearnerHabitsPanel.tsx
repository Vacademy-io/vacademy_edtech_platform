import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { format } from 'date-fns';
import { toast } from 'sonner';
import { CaretDown, CaretRight, Sparkle, X } from '@phosphor-icons/react';
import {
    dismissLearnerProfileSignal,
    getLearnerHabits,
    type LearnerHabit,
    type LearnerHabitLevel,
} from '@/services/learner-profile';
import { ProfileSectionCard } from '../profile-ui';

const LEVEL_STEPS: Record<LearnerHabitLevel, number> = {
    NOT_ENOUGH: 0,
    EMERGING: 1,
    DEVELOPING: 2,
    STRONG: 3,
};

// Kept out of cn(): tailwind-merge reads the custom text-caption size and a
// text-<colour> class as one group and would drop the size.
const LEVEL_TONE: Record<LearnerHabitLevel, string> = {
    STRONG: 'bg-success-50 text-success-700',
    DEVELOPING: 'bg-info-50 text-info-700',
    EMERGING: 'bg-warning-50 text-warning-700',
    NOT_ENOUGH: 'bg-neutral-100 text-neutral-500',
};

const STEP_FILL: Record<LearnerHabitLevel, string> = {
    STRONG: 'bg-success-500',
    DEVELOPING: 'bg-info-500',
    EMERGING: 'bg-warning-500',
    NOT_ENOUGH: 'bg-neutral-200',
};

const LevelMeter = ({ level }: { level: LearnerHabitLevel }) => (
    <span className="flex gap-0.5" aria-hidden>
        {[1, 2, 3].map((step) => (
            <span
                key={step}
                className={`h-1.5 w-4 rounded-full ${
                    step <= LEVEL_STEPS[level] ? STEP_FILL[level] : 'bg-neutral-200'
                }`}
            />
        ))}
    </span>
);

/**
 * Learning habits and learning emotions the Student AI saw in this learner's chats
 * (pilot, staff only). Each habit gets a level only after enough separate moments;
 * staff open a habit to read the moments and remove a wrong one. Renders nothing
 * while the institute is not in the pilot or nothing has been seen yet.
 */
export const LearnerHabitsPanel = ({ userId }: { userId: string }) => {
    const { t } = useTranslation('manageStudentsReports');
    const queryClient = useQueryClient();
    const queryKey = ['learner-profile-habits', userId];
    const [open, setOpen] = useState<string | null>(null);

    const { data } = useQuery({
        queryKey,
        queryFn: () => getLearnerHabits(userId),
        enabled: !!userId,
        staleTime: 60_000,
        retry: false,
    });

    const dismiss = useMutation({
        mutationFn: (signalId: number) => dismissLearnerProfileSignal(signalId),
        onSuccess: () => {
            toast.success(t('habits.dismissed'));
            queryClient.invalidateQueries({ queryKey });
        },
        onError: () => toast.error(t('habits.dismissFailed')),
    });

    const habits = data?.visible ? data.habits : [];
    if (!habits.some((h) => h.moments > 0)) return null;

    const groups: { key: LearnerHabit['group']; habits: LearnerHabit[] }[] = [
        { key: 'THINKING', habits: habits.filter((h) => h.group === 'THINKING') },
        { key: 'EMOTION', habits: habits.filter((h) => h.group === 'EMOTION') },
    ];

    return (
        <ProfileSectionCard icon={Sparkle} heading={t('habits.heading')}>
            <p className="mb-2 text-caption text-neutral-500">
                {t('habits.subtitle', {
                    moments: data?.minMoments ?? 3,
                    chats: data?.minChats ?? 2,
                })}
            </p>
            {groups.map((group) => (
                <section key={group.key} className="mb-2 last:mb-0">
                    <h4 className="mb-1 text-caption font-semibold uppercase tracking-wide text-neutral-500">
                        {t(`habits.group.${group.key}`)}
                    </h4>
                    <ul className="flex flex-col divide-y divide-border">
                        {group.habits.map((habit) => {
                            const isOpen = open === habit.dimension;
                            const canOpen = habit.moments > 0;
                            return (
                                <li key={habit.dimension} className="py-1.5">
                                    <button
                                        type="button"
                                        disabled={!canOpen}
                                        aria-expanded={isOpen}
                                        onClick={() => setOpen(isOpen ? null : habit.dimension)}
                                        className="flex w-full items-center gap-2 rounded text-left enabled:hover:bg-neutral-50"
                                    >
                                        {canOpen ? (
                                            isOpen ? (
                                                <CaretDown className="size-3 shrink-0 text-neutral-400" />
                                            ) : (
                                                <CaretRight className="size-3 shrink-0 text-neutral-400" />
                                            )
                                        ) : (
                                            <span className="size-3 shrink-0" />
                                        )}
                                        <span className="min-w-0 flex-1">
                                            <span className="block text-body font-medium text-card-foreground">
                                                {t(`habits.dimension.${habit.dimension}.name`)}
                                            </span>
                                            <span className="block text-caption text-neutral-400">
                                                {habit.moments === 0
                                                    ? t('habits.noMoments')
                                                    : t('habits.basedOn', {
                                                          count: habit.moments,
                                                          chats: habit.chats,
                                                      })}
                                            </span>
                                        </span>
                                        <LevelMeter level={habit.level} />
                                        <span
                                            className={`w-24 shrink-0 rounded px-1.5 py-0.5 text-center text-caption font-medium ${LEVEL_TONE[habit.level]}`}
                                        >
                                            {t(`habits.level.${habit.level}`)}
                                        </span>
                                    </button>
                                    {isOpen && (
                                        <div className="ml-5 mt-1">
                                            <p className="mb-1 text-caption text-neutral-500">
                                                {t(`habits.dimension.${habit.dimension}.about`)}
                                            </p>
                                            <ul className="flex flex-col gap-1.5">
                                                {habit.examples.map((m) => (
                                                    <li
                                                        key={m.id}
                                                        className="flex items-start gap-2"
                                                    >
                                                        <span
                                                            className={`mt-0.5 shrink-0 rounded px-1 text-caption font-semibold ${
                                                                m.polarity > 0
                                                                    ? 'bg-success-50 text-success-700'
                                                                    : 'bg-warning-50 text-warning-700'
                                                            }`}
                                                            title={
                                                                m.polarity > 0
                                                                    ? t('habits.for')
                                                                    : t('habits.against')
                                                            }
                                                        >
                                                            {m.polarity > 0 ? '+' : '−'}
                                                        </span>
                                                        <div className="min-w-0 flex-1">
                                                            <p className="text-caption text-neutral-600">
                                                                {m.detail}
                                                            </p>
                                                            {m.evidenceQuote && (
                                                                <p className="line-clamp-2 text-caption italic text-neutral-400">
                                                                    “{m.evidenceQuote}”
                                                                </p>
                                                            )}
                                                            {m.observedAt && (
                                                                <p className="text-caption text-neutral-400">
                                                                    {format(
                                                                        new Date(m.observedAt),
                                                                        'd MMM yyyy'
                                                                    )}
                                                                </p>
                                                            )}
                                                        </div>
                                                        <button
                                                            type="button"
                                                            aria-label={t('habits.dismiss')}
                                                            title={t('habits.dismiss')}
                                                            disabled={dismiss.isPending}
                                                            onClick={() => dismiss.mutate(m.id)}
                                                            className="shrink-0 rounded p-1 text-neutral-400 hover:bg-neutral-100 hover:text-neutral-600 disabled:opacity-50"
                                                        >
                                                            <X className="size-3.5" />
                                                        </button>
                                                    </li>
                                                ))}
                                            </ul>
                                            {habit.moments > habit.examples.length && (
                                                <p className="mt-1 text-caption text-neutral-400">
                                                    {t('habits.latestOnly', {
                                                        shown: habit.examples.length,
                                                        count: habit.moments,
                                                    })}
                                                </p>
                                            )}
                                        </div>
                                    )}
                                </li>
                            );
                        })}
                    </ul>
                </section>
            ))}
            <p className="mt-2 text-caption text-neutral-400">{t('habits.footnote')}</p>
        </ProfileSectionCard>
    );
};
