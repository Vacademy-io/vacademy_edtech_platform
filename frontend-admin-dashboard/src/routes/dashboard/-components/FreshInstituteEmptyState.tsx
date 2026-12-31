import { useNavigate } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { Check } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { useEntitlement } from '@/lib/capabilities/use-entitlement';
import { Meter } from '@/components/design-system/meter';
import { SectionCard } from '@/components/design-system/section-card';
import { cn } from '@/lib/utils';

interface FreshInstituteEmptyStateProps {
    studentCount: number;
    batchCount: number;
    courseCount: number;
    levelCount: number;
    profileCompletionPercentage: number;
    onEditProfile?: () => void;
}

interface ChecklistItem {
    /** Catalogue `setup_steps` id (level/course/batch/learner); profile is ungoverned. */
    id: 'profile' | 'level' | 'course' | 'batch' | 'learner';
    label: string;
    description: string;
    done: boolean;
    cta: { label: string; to?: string; onClick?: () => void };
}

export default function FreshInstituteEmptyState({
    studentCount,
    batchCount,
    courseCount,
    levelCount,
    profileCompletionPercentage,
    onEditProfile,
}: FreshInstituteEmptyStateProps) {
    const navigate = useNavigate();
    const { t } = useTranslation('dashboardFreshInstituteEmptyState');
    const entitlement = useEntitlement();

    const allItems: ChecklistItem[] = [
        {
            id: 'profile',
            label: t('items.profile.label'),
            description: t('items.profile.description'),
            done: profileCompletionPercentage >= 100,
            cta: { label: t('items.profile.cta'), onClick: onEditProfile },
        },
        {
            id: 'level',
            label: t('items.level.label'),
            description: t('items.level.description'),
            done: levelCount > 0,
            cta: { label: t('items.level.cta'), to: '/manage-institute' },
        },
        {
            id: 'course',
            label: t('items.course.label'),
            description: t('items.course.description'),
            done: courseCount > 0,
            cta: { label: t('items.course.cta'), to: '/study-library/courses' },
        },
        {
            id: 'batch',
            label: t('items.batch.label'),
            description: t('items.batch.description'),
            done: batchCount > 0,
            cta: { label: t('items.batch.cta'), to: '/manage-institute' },
        },
        {
            id: 'learner',
            label: t('items.learner.label'),
            description: t('items.learner.description'),
            done: studentCount > 0,
            cta: { label: t('items.learner.cta'), to: '/manage-students' },
        },
    ];
    // Steps outside the institute's plan are left out (MANAGED only).
    const items = allItems.filter(
        (item) => item.id === 'profile' || entitlement.isSetupStepEntitled(item.id)
    );

    const completed = items.filter((i) => i.done).length;
    const total = items.length;

    // The next thing to do carries the page's one filled button.
    const nextId = items.find((item) => !item.done)?.id;

    return (
        <SectionCard
            title={t('header.title')}
            description={t('header.subtitle')}
            actions={
                <span className="text-body tabular-nums text-neutral-600">
                    {t('progress', { completed, total })}
                </span>
            }
            bodyClassName="flex flex-col gap-3"
        >
            <Meter value={completed} max={total} />
            <ol className="-mb-2 flex flex-col divide-y divide-neutral-100">
                {items.map((item, i) => (
                    <li key={item.id} className="flex items-center gap-3 py-3">
                        <span className="flex w-5 shrink-0 text-body font-medium tabular-nums text-neutral-500">
                            {item.done ? (
                                <Check size={16} className="text-success-600" />
                            ) : (
                                i + 1
                            )}
                        </span>
                        <div className="flex min-w-0 flex-1 flex-col">
                            <span
                                className={cn(
                                    'text-body font-medium',
                                    item.done ? 'text-neutral-500' : 'text-neutral-900'
                                )}
                            >
                                {item.label}
                            </span>
                            {!item.done && (
                                <span className="text-caption text-neutral-600">
                                    {item.description}
                                </span>
                            )}
                        </div>
                        {!item.done && (
                            <MyButton
                                type="button"
                                scale="small"
                                buttonType={item.id === nextId ? 'primary' : 'secondary'}
                                onClick={() => {
                                    if (item.cta.onClick) item.cta.onClick();
                                    else if (item.cta.to) navigate({ to: item.cta.to });
                                }}
                                className="shrink-0"
                            >
                                {item.cta.label}
                            </MyButton>
                        )}
                    </li>
                ))}
            </ol>
        </SectionCard>
    );
}
