/** Every open step somebody has to do, across everyone's onboarding, the most overdue first. */
import { useMemo, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import type { ColumnDef } from '@tanstack/react-table';
import { useTranslation } from 'react-i18next';
import { CheckCircle } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyPagination } from '@/components/design-system/pagination';
import { MyTable } from '@/components/design-system/table';
import { QuickViews, type QuickView } from '@/components/shared/crm-enhance';
import { formatDate } from '@/lib/formatters';
import { OnboardingFormStepDialog } from '@/routes/manage-students/students-list/-components/students-list/student-side-view/student-onboarding/student-onboarding-profile';
import {
    OnboardingStepDialog,
    OnboardingStepMenu,
} from '@/routes/manage-students/students-list/-components/students-list/student-side-view/student-onboarding/onboarding-step-dialog';
import {
    fetchOnboardingSteps,
    onboardingStepsKey,
    type OnboardingStepType,
} from '../-services/onboarding-service';
import {
    ONBOARDING_TODO_KEY,
    fetchOnboardingTodo,
    fetchOnboardingTodoCounts,
    type OnboardingTodo,
    type TodoScope,
} from '../-services/step-work-types';
import { STEP_TYPE_ICON } from './step-type-editors';

export function OnboardingTodoPage({ instituteId }: { instituteId: string }) {
    const { t } = useTranslation('audienceManagerOnboardingStepTypes');
    const queryClient = useQueryClient();
    const [scope, setScope] = useState<TodoScope>('ALL');
    const [page, setPage] = useState(0);
    const [working, setWorking] = useState<OnboardingTodo | null>(null);

    const list = useQuery({
        queryKey: [ONBOARDING_TODO_KEY, instituteId, scope, page],
        queryFn: () => fetchOnboardingTodo({ instituteId, scope, pageNo: page }),
        enabled: !!instituteId,
        staleTime: 15 * 1000,
    });
    const { data: counts } = useQuery({
        queryKey: [ONBOARDING_TODO_KEY, instituteId, 'counts'],
        queryFn: () => fetchOnboardingTodoCounts(instituteId),
        enabled: !!instituteId,
        staleTime: 15 * 1000,
    });
    // Only a form that enrols someone needs it, and somebody handed a single step may not see the flow.
    const steps = useQuery({
        queryKey: onboardingStepsKey(working?.flow_id ?? ''),
        queryFn: () => fetchOnboardingSteps(working!.flow_id),
        enabled: working?.step_type === 'FORM',
        retry: false,
        staleTime: 60 * 1000,
    });

    const refresh = () => {
        queryClient.invalidateQueries({ queryKey: [ONBOARDING_TODO_KEY] });
        queryClient.invalidateQueries({ queryKey: ['onboarding-side-view'] });
    };
    const views: QuickView[] = (
        [
            ['ALL', counts?.all, 'neutral'],
            ['MINE', counts?.mine, 'info'],
            ['NO_OWNER', counts?.no_owner, 'warning'],
            ['OVERDUE', counts?.overdue, 'danger'],
        ] as [TodoScope, number | undefined, QuickView['tone']][]
    ).map(([key, count, tone]) => ({
        key,
        label: t(`todo.scope.${key}`),
        count,
        tone,
        active: scope === key,
        onSelect: () => {
            setScope(key);
            setPage(0);
        },
    }));

    const columns = useMemo<ColumnDef<OnboardingTodo>[]>(
        () => [
            {
                id: 'person',
                header: t('todo.columns.person'),
                size: 220,
                cell: ({ row }) => (
                    <div className="flex min-w-0 flex-col">
                        <span className="truncate text-body font-medium text-neutral-800">
                            {row.original.person_name ?? '—'}
                        </span>
                        <span className="truncate text-caption text-neutral-500">
                            {row.original.flow_name}
                        </span>
                    </div>
                ),
            },
            {
                id: 'step',
                header: t('todo.columns.step'),
                size: 240,
                cell: ({ row }) => {
                    const StepIcon = STEP_TYPE_ICON[row.original.step_type as OnboardingStepType];
                    return (
                        <span className="flex min-w-0 items-center gap-2 text-body text-neutral-800">
                            {StepIcon && (
                                <StepIcon
                                    size={18}
                                    weight="duotone"
                                    className="shrink-0 text-primary-500"
                                />
                            )}
                            <span className="truncate">{row.original.step_name}</span>
                        </span>
                    );
                },
            },
            {
                id: 'waiting',
                header: t('todo.columns.waitingOn'),
                size: 150,
                cell: ({ row }) => (
                    <span className="text-body text-neutral-600">
                        {t(`todo.waitingOn.${row.original.waiting_on}`)}
                    </span>
                ),
            },
            {
                id: 'owner',
                header: t('todo.columns.owner'),
                size: 170,
                cell: ({ row }) => (
                    <span
                        className={
                            row.original.owner_user_id
                                ? 'text-body text-neutral-700'
                                : 'text-body text-neutral-400'
                        }
                    >
                        {row.original.owner_user_id
                            ? row.original.owner_name ?? '—'
                            : t('todo.noOwner')}
                    </span>
                ),
            },
            {
                id: 'due',
                header: t('todo.columns.due'),
                size: 140,
                cell: ({ row }) => (
                    <span
                        className={
                            row.original.overdue
                                ? 'text-body font-medium text-danger-600'
                                : 'text-body text-neutral-600'
                        }
                    >
                        {row.original.due_at ? formatDate(row.original.due_at) : '—'}
                    </span>
                ),
            },
            {
                id: 'actions',
                header: '',
                size: 150,
                cell: ({ row }) => (
                    <div className="flex items-center justify-end gap-1">
                        <MyButton
                            buttonType="secondary"
                            scale="small"
                            onClick={() => setWorking(row.original)}
                        >
                            {t('todo.open')}
                        </MyButton>
                        {row.original.can_edit && (
                            <OnboardingStepMenu
                                instituteId={instituteId}
                                step={{ ...row.original, id: row.original.step_instance_id }}
                                onChanged={refresh}
                            />
                        )}
                    </div>
                ),
            },
        ],
        // eslint-disable-next-line react-hooks/exhaustive-deps
        [t, instituteId]
    );

    return (
        <div className="flex flex-col gap-4 p-2">
            <div className="flex flex-col gap-1">
                <h1 className="text-h1 font-medium text-neutral-900">{t('todo.title')}</h1>
                <p className="text-subtitle text-neutral-500">{t('todo.subtitle')}</p>
            </div>
            <QuickViews views={views} />
            {list.isError ? (
                <p className="rounded-lg border border-danger-200 bg-danger-50 p-8 text-center text-body text-danger-700">
                    {t('common.loadFailed')}
                </p>
            ) : list.data?.content.length === 0 ? (
                <div className="flex flex-col items-center gap-3 rounded-lg border border-neutral-200 bg-white py-16 text-center">
                    <CheckCircle size={40} weight="duotone" className="text-success-500" />
                    <p className="text-body text-neutral-600">{t('todo.empty')}</p>
                </div>
            ) : (
                <>
                    <div className="overflow-hidden rounded-lg border border-neutral-200 bg-white shadow-sm">
                        <MyTable<OnboardingTodo>
                            data={list.data}
                            columns={columns}
                            isLoading={list.isLoading}
                            error={list.error}
                            currentPage={page}
                            fillContainer
                        />
                    </div>
                    {(list.data?.total_pages ?? 0) > 1 && (
                        <MyPagination
                            currentPage={page}
                            totalPages={list.data?.total_pages ?? 0}
                            onPageChange={setPage}
                        />
                    )}
                </>
            )}

            {working && working.step_type !== 'FORM' && (
                <OnboardingStepDialog
                    stepType={working.step_type}
                    stepInstanceId={working.step_instance_id}
                    stepName={`${working.person_name ?? ''} · ${working.step_name}`}
                    onClose={() => setWorking(null)}
                    onChanged={refresh}
                />
            )}
            {working?.step_type === 'FORM' && !steps.isLoading && (
                <OnboardingFormStepDialog
                    instituteId={instituteId}
                    stepInstance={{
                        ...working,
                        id: working.step_instance_id,
                        status: 'IN_PROGRESS',
                    }}
                    stepDef={steps.data?.find((s) => s.id === working.step_id)}
                    subjectFullName={working.person_name}
                    onClose={() => setWorking(null)}
                    onChanged={refresh}
                />
            )}
        </div>
    );
}
