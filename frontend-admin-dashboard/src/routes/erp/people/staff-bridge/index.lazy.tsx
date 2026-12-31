import { useEffect, useMemo, useState } from 'react';
import { createLazyFileRoute, useNavigate } from '@tanstack/react-router';
import type { ColumnDef } from '@tanstack/react-table';
import type { TFunction } from 'i18next';
import { useTranslation } from 'react-i18next';
import { CheckCircle, Chalkboard, Plus, UsersThree } from '@phosphor-icons/react';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { MyButton } from '@/components/design-system/button';
import { MyPagination } from '@/components/design-system/pagination';
import { MyTable } from '@/components/design-system/table';
import { InputChips } from '@/components/design-system/chips';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { useHrRole } from '@/hooks/use-hr-role';
import type { StaffBridgeRow } from '@/routes/erp/-shared/hr-types';
import { useDebouncedValue } from '../-hooks/use-debounced-value';
import { useDepartments, useDesignations, useStaffBridge } from '../-hooks/use-hr-people';
import { humanizeToken } from '../-components/EmployeeFields';
import { HrEmptyState, HrErrorState, HrLoadingRows, HrNoAccessCard } from '../-components/HrStates';
import { SingleFilterChip } from '../-components/SingleFilterChip';
import { StaffProfileDialog } from '../-components/StaffProfileDialog';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { PageHeader } from '@/components/design-system/page-header';
import { SearchField } from '@/components/design-system/search-field';

export const Route = createLazyFileRoute('/erp/people/staff-bridge/')({
    component: StaffBridgeRoute,
});

const PAGE_SIZE = 25;

/** The roles the bridge endpoint filters by — the institute's non-learner roles. */
const buildRoleOptions = (t: TFunction) => [
    { id: 'ADMIN', label: t('roles.admin') },
    { id: 'TEACHER', label: t('roles.teacher') },
    { id: 'EVALUATOR', label: t('roles.evaluator') },
    { id: 'CONTENT CREATOR', label: t('roles.contentCreator') },
    { id: 'ASSESSMENT CREATOR', label: t('roles.assessmentCreator') },
];

function StaffBridgeRoute() {
    return (
        <LayoutContainer>
            <StaffBridgePage />
        </LayoutContainer>
    );
}

function StaffBridgePage() {
    const { t } = useTranslation('erpStaffBridgeIndex');
    const { setNavHeading } = useNavHeadingStore();
    useEffect(() => {
        setNavHeading(t('navHeading'));
    }, [setNavHeading, t]);

    const navigate = useNavigate();
    const { isHrAdmin, isHrStaff } = useHrRole();

    const [page, setPage] = useState(0);
    const [role, setRole] = useState<string | undefined>();
    const [searchInput, setSearchInput] = useState('');
    const search = useDebouncedValue(searchInput);
    const [createFor, setCreateFor] = useState<StaffBridgeRow | null>(null);

    // The debounce lands a beat after typing; without this a search typed on page 3
    // would ask the server for page 3 of a much shorter result.
    useEffect(() => {
        setPage(0);
    }, [search, role]);

    const bridge = useStaffBridge({
        page,
        size: PAGE_SIZE,
        role,
        search: search.trim() || undefined,
    });
    const departments = useDepartments();
    const designations = useDesignations();

    const rows = bridge.data?.rows ?? [];
    const totalElements = bridge.data?.total_elements ?? rows.length;
    const totalPages = Math.max(1, Math.ceil(totalElements / PAGE_SIZE));
    const anyFilter = !!role || !!search.trim();
    const roleOptions = useMemo(() => buildRoleOptions(t), [t]);

    const columns = useMemo<ColumnDef<StaffBridgeRow>[]>(
        () => [
            {
                id: 'full_name',
                header: t('table.name'),
                size: 190,
                cell: ({ row }) => (
                    <span className="truncate text-body font-semibold text-foreground">
                        {row.original.full_name || row.original.email || t('teamMember')}
                    </span>
                ),
            },
            {
                id: 'email',
                header: t('table.email'),
                size: 210,
                cell: ({ row }) => (
                    <span className="truncate text-body text-muted-foreground">
                        {row.original.email || '—'}
                    </span>
                ),
            },
            {
                id: 'roles',
                header: t('table.roles'),
                size: 200,
                cell: ({ row }) => {
                    const roles = row.original.roles ?? [];
                    if (roles.length === 0) {
                        return <span className="text-caption text-muted-foreground">—</span>;
                    }
                    return (
                        <div className="flex flex-wrap items-center gap-1">
                            {roles.map((name) => (
                                <InputChips key={name} label={humanizeToken(name)} />
                            ))}
                        </div>
                    );
                },
            },
            {
                id: 'teaches',
                header: t('table.teaches'),
                size: 100,
                cell: ({ row }) =>
                    row.original.teaches ? (
                        <span className="flex items-center gap-1 text-caption text-success-600">
                            <Chalkboard size={16} /> {t('yes')}
                        </span>
                    ) : (
                        <span className="text-caption text-muted-foreground">{t('no')}</span>
                    ),
            },
            {
                id: 'hr_profile',
                header: t('table.hrProfile'),
                size: 200,
                cell: ({ row }) => {
                    const staff = row.original;

                    if (staff.employee_id || staff.employee_code) {
                        return (
                            <button
                                type="button"
                                className="flex items-center gap-1 text-body text-primary-600 hover:underline"
                                onClick={() =>
                                    staff.employee_id &&
                                    navigate({
                                        to: '/erp/people/$employeeId',
                                        params: { employeeId: staff.employee_id },
                                    })
                                }
                            >
                                <CheckCircle size={16} weight="fill" className="text-success-600" />
                                {staff.employee_code || t('viewProfile')}
                            </button>
                        );
                    }

                    // A profile already exists in another institute. Not an error and not
                    // something an admin here can fix — say so and stop offering the button.
                    if (staff.blocked_reason) {
                        return (
                            <span className="text-caption text-muted-foreground">
                                {staff.blocked_reason}
                            </span>
                        );
                    }

                    if (!isHrAdmin) {
                        return (
                            <span className="text-caption text-muted-foreground">
                                {t('noneYet')}
                            </span>
                        );
                    }

                    return (
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="small"
                            onClick={() => setCreateFor(staff)}
                        >
                            <Plus size={14} /> {t('createHrProfile')}
                        </MyButton>
                    );
                },
            },
        ],
        // `navigate` and the setter are stable; only the role gate changes a cell.
        // eslint-disable-next-line react-hooks/exhaustive-deps
        [isHrAdmin, t]
    );

    if (!isHrStaff) {
        return (
            <div>
                <HrNoAccessCard />
            </div>
        );
    }

    const totalStaff = bridge.data?.total_staff ?? 0;
    const withProfile = bridge.data?.with_hr_profile ?? 0;
    const teachingWithout = bridge.data?.teaching_without_profile ?? 0;

    return (
        <div className="flex flex-col gap-6">
            <PageHeader
                title={t('heading')}
                description={t('subheading')}
                actions={
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="medium"
                        onClick={() => navigate({ to: '/erp/people' })}
                    >
                        <UsersThree size={18} /> {t('allEmployees')}
                    </MyButton>
                }
            />

            <StatStrip columns={3}>
                <Stat label={t('stats.teamMembers')} value={totalStaff} />
                <Stat
                    label={t('stats.withHrProfile')}
                    value={withProfile}
                    hint={
                        totalStaff > 0
                            ? t('stats.coveredPercent', {
                                  percent: Math.round((withProfile / totalStaff) * 100),
                              })
                            : undefined
                    }
                />
                <Stat
                    label={t('stats.teachingNoProfile')}
                    value={teachingWithout}
                    hint={
                        teachingWithout > 0
                            ? t('stats.paidButInvisible')
                            : t('stats.everyTeacherCovered')
                    }
                />
            </StatStrip>

            <div className="flex flex-wrap items-center gap-3">
                <SearchField
                    value={searchInput}
                    onChange={(event: React.ChangeEvent<HTMLInputElement>) =>
                        setSearchInput(event.target.value)
                    }
                    placeholder={t('searchPlaceholder')}
                />
                <SingleFilterChip
                    label={t('table.role')}
                    options={roleOptions}
                    value={role}
                    onChange={setRole}
                />
                {anyFilter && (
                    <button
                        type="button"
                        className="text-caption font-semibold text-primary-500 hover:text-primary-600"
                        onClick={() => {
                            setSearchInput('');
                            setRole(undefined);
                        }}
                    >
                        {t('clearFilters')}
                    </button>
                )}
            </div>

            {bridge.isLoading ? (
                <HrLoadingRows />
            ) : bridge.isError ? (
                <HrErrorState message={t('errors.load')} onRetry={() => bridge.refetch()} />
            ) : rows.length === 0 ? (
                <HrEmptyState
                    title={anyFilter ? t('empty.noMatchTitle') : t('empty.noneTitle')}
                    description={
                        anyFilter ? t('empty.noMatchDescription') : t('empty.noneDescription')
                    }
                />
            ) : (
                <div className="flex flex-col gap-3">
                    <MyTable<StaffBridgeRow>
                        data={{
                            content: rows,
                            total_pages: totalPages,
                            page_no: page,
                            page_size: PAGE_SIZE,
                            total_elements: totalElements,
                            last: page >= totalPages - 1,
                        }}
                        columns={columns}
                        isLoading={false}
                        error={null}
                        currentPage={page}
                        enableColumnPinning={false}
                        scrollable
                    />
                    <MyPagination
                        currentPage={page}
                        totalPages={totalPages}
                        onPageChange={setPage}
                        totalElements={totalElements}
                        pageSize={PAGE_SIZE}
                    />
                </div>
            )}

            {isHrAdmin && createFor && (
                <StaffProfileDialog
                    open={!!createFor}
                    onOpenChange={(open) => {
                        if (!open) setCreateFor(null);
                    }}
                    staff={createFor}
                    departments={departments.data ?? []}
                    designations={designations.data ?? []}
                />
            )}
        </div>
    );
}
