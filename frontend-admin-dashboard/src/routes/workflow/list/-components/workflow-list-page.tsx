import { useQuery, useSuspenseQuery } from '@tanstack/react-query';
import { AutomationRunsStrip } from '@/components/shared/crm-enhance/group-summary-strips';
import { useEffect, useState } from 'react';
import {
    getWorkflowsByStatusQuery,
    WORKFLOW_STATUSES,
    type WorkflowStatus,
} from '@/services/workflow-service';
import { useInstituteQuery } from '@/services/student-list-section/getInstituteDetails';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import { WorkflowRow } from './workflow-card';
import { Workflow } from '@/types/workflow/workflow-types';
import { Plus } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { EmptyState, ErrorState } from '@/components/design-system/empty-state';
import { FilterSelect } from '@/components/design-system/filter-select';
import { Segmented } from '@/components/design-system/segmented';
import { codeToWords } from '@/lib/formatters';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { PageHeader } from '@/components/design-system/page-header';
import { SearchField } from '@/components/design-system/search-field';

/** `null` = no status filter, i.e. show every lifecycle status. */
type StatusFilter = WorkflowStatus | null;

/**
 * created_at as epoch ms for sorting. The API may send a space instead of the ISO `T`, which
 * Safari refuses to parse, so normalise it; anything unparseable sorts last.
 */
function createdAtMs(value: string | null | undefined): number {
    if (!value) return 0;
    const ms = Date.parse(value.replace(' ', 'T'));
    return Number.isNaN(ms) ? 0 : ms;
}

function buildStatusLabels(t: TFunction): Record<WorkflowStatus, string> {
    return {
        ACTIVE: t('statusLabels.active'),
        DRAFT: t('statusLabels.draft'),
        INACTIVE: t('statusLabels.inactive'),
    };
}

export function WorkflowListPage() {
    const { t } = useTranslation('workflowListPage');
    const STATUS_LABELS = buildStatusLabels(t);
    const { setNavHeading } = useNavHeadingStore();
    const { data: instituteDetails } = useSuspenseQuery(useInstituteQuery());

    const [searchTerm, setSearchTerm] = useState('');
    const [selectedType, setSelectedType] = useState<string | null>(null);
    // Opens on Active (the ones actually running); Draft / Inactive / All are one click away.
    const [selectedStatus, setSelectedStatus] = useState<StatusFilter>('ACTIVE');

    // Status is filtered server-side (the list endpoint only returns workflows whose status is
    // in the payload), so this drives the request rather than a client-side .filter().
    const {
        data: workflows,
        isLoading,
        isFetching,
        error,
        refetch,
    } = useQuery(
        getWorkflowsByStatusQuery(
            instituteDetails?.id || '',
            selectedStatus ? [selectedStatus] : WORKFLOW_STATUSES
        )
    );

    // A count on each status button. Same request as the "All"
    // view (shared cache), so it costs at most one call and only when switched on.
    const allWorkflows = useQuery({
        ...getWorkflowsByStatusQuery(instituteDetails?.id || '', WORKFLOW_STATUSES),
        enabled: !!instituteDetails?.id,
    });
    const statusCount = (status: StatusFilter) => {
        if (!allWorkflows.data) return null;
        const list = allWorkflows.data as Workflow[];
        return status ? list.filter((w) => w.status === status).length : list.length;
    };

    useEffect(() => {
        setNavHeading(t('heading'));
    }, [setNavHeading, t]);

    // Only take over the whole page on the first load — switching the status filter refetches,
    // and swapping the filter chips out for a full-page loader would make them jump.
    if (isLoading && !workflows) {
        return <DashboardLoader />;
    }

    if (error) {
        return (
            <ErrorState
                title={t('loadFailed.title')}
                message={t('loadFailed.hint')}
                onRetry={() => void refetch()}
                retrying={isFetching}
            />
        );
    }

    // Filter workflows based on search term and selected type, newest created first.
    const filteredWorkflows = workflows
        ?.filter((workflow: Workflow) => {
            // description is nullable on the wire (drafts often have none) — guard both.
            const matchesSearch =
                (workflow.name ?? '').toLowerCase().includes(searchTerm.toLowerCase()) ||
                (workflow.description ?? '').toLowerCase().includes(searchTerm.toLowerCase());
            const matchesType = !selectedType || workflow.workflow_type === selectedType;
            return matchesSearch && matchesType;
        })
        .sort((a: Workflow, b: Workflow) => createdAtMs(b.created_at) - createdAtMs(a.created_at));

    // The Active default is a filter too, but an institute with no workflows at all should
    // still get the "create your first workflow" empty state, not "nothing matches".
    const hasNoWorkflowsAtAll = Array.isArray(allWorkflows.data) && allWorkflows.data.length === 0;
    const isFiltered = !!searchTerm || !!selectedType || (!!selectedStatus && !hasNoWorkflowsAtAll);

    // Get unique workflow types for filter
    const workflowTypes = Array.from(
        new Set(workflows?.map((w: Workflow) => w.workflow_type) || [])
    );

    return (
        <div className="flex flex-col gap-5">
            <PageHeader
                title={t('heading')}
                description={t('description')}
                actions={
                    <MyButton asChild buttonType="primary" scale="medium">
                        <Link to="/workflow/create">
                            <Plus className="size-4" />
                            {t('createWorkflow')}
                        </Link>
                    </MyButton>
                }
            />
            {/* Admins: last 30 days of runs, from the Automation Dashboard. */}
            <AutomationRunsStrip />

            {!hasNoWorkflowsAtAll && (
                <div className="flex flex-wrap items-center gap-2">
                    <SearchField
                        placeholder={t('searchPlaceholder')}
                        value={searchTerm}
                        onChange={(e) => setSearchTerm(e.target.value)}
                    />
                    <Segmented
                        label={t('status')}
                        options={[
                            ...WORKFLOW_STATUSES.map((status) => ({
                                value: status as string,
                                label: STATUS_LABELS[status],
                                count: statusCount(status),
                            })),
                            { value: '', label: t('all'), count: statusCount(null) },
                        ]}
                        value={selectedStatus ?? ''}
                        onChange={(value) => setSelectedStatus((value || null) as StatusFilter)}
                    />
                    {(workflowTypes.length > 1 || selectedType) && (
                        <FilterSelect
                            label={t('typeLabel')}
                            allLabel={t('allTypes')}
                            value={selectedType ?? ''}
                            onChange={(value) => setSelectedType(value || null)}
                            options={workflowTypes.map((type) => ({
                                value: type,
                                label: codeToWords(type),
                            }))}
                        />
                    )}
                    <span className="ms-auto text-body text-neutral-600">
                        {t('foundCount', { count: filteredWorkflows?.length || 0 })}
                    </span>
                </div>
            )}

            {!filteredWorkflows || filteredWorkflows.length === 0 ? (
                <EmptyState
                    title={isFiltered ? t('empty.filteredTitle') : t('empty.noneTitle')}
                    description={isFiltered ? t('empty.filteredHint') : t('empty.noneHint')}
                />
            ) : (
                <ul className="divide-y divide-neutral-100 overflow-hidden rounded-xl border border-neutral-200 bg-card">
                    {filteredWorkflows.map((workflow: Workflow) => (
                        <WorkflowRow key={workflow.id} workflow={workflow} />
                    ))}
                </ul>
            )}
        </div>
    );
}
