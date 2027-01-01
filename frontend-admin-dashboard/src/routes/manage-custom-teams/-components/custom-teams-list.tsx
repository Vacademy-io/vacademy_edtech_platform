import { MyButton } from '@/components/design-system/button';
import { useEffect, useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { AddMemberForm } from './add-member-form';
import { SubOrgRemoveMemberDialog } from './sub-org-remove-member-dialog';
import { useQuery, useMutation, useQueryClient } from '@tanstack/react-query';
import {
    getAllRoles,
    listSubOrgTeamMembers,
    removeSubOrgTeamMember,
    getSubOrgTeamPendingInstallments,
    type SubOrgTeamPendingInstallments,
} from '../-services/custom-team-services';
import { fetchInstituteDashboardUsers } from '@/routes/dashboard/-services/dashboard-services';
import { getTerminology } from '@/components/common/layout-container/sidebar/utils';
import { subOrgPermission } from '@/lib/display-settings/sub-org-module';
import { OtherTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { getInstituteId } from '@/constants/helper';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import {
    Table,
    TableBody,
    TableCell,
    TableHead,
    TableHeader,
    TableRow,
} from '@/components/ui/table';
import { UserAccessModal } from './user-access-modal';
import { MemberHistoryDrawer } from '@/routes/manage-custom-teams/sub-orgs/-components/member-history-drawer';
import { isCallerSubOrgAdmin } from '@/lib/auth/facultyAccessUtils';
import { mapRoleToCustomName } from '@/utils/roleUtils';
import { toast } from 'sonner';
import { Plus, Trash } from '@phosphor-icons/react';
import { MultiSelectFilter } from '@/components/shared/leads/multi-select-filter';
import { MyPagination } from '@/components/design-system/pagination';
import { FilterChip } from './filter-chip';
import { EmptyState } from '@/components/design-system/empty-state';
import { Initials } from '@/components/design-system/initials';
import { SearchField } from '@/components/design-system/search-field';
import { Segmented } from '@/components/design-system/segmented';
import { StatusPill, type StatusTone } from '@/components/design-system/status-chips';
import { codeToWords, formatDate } from '@/lib/formatters';

const MEMBER_TONE: Record<string, StatusTone> = {
    ACTIVE: 'success',
    INVITED: 'warning',
    DISABLED: 'danger',
};

/** Default rows-per-page; the footer's selector can change it. */
const MEMBER_PAGE_SIZE = 10;

type SubOrgTab = 'active' | 'invited';

/** The few member fields the toolbar reads. The rows themselves stay loosely typed. */
interface MemberRoleRef {
    institute_id?: string;
    role_name?: string;
}
interface MemberRow {
    full_name?: string;
    name?: string;
    email?: string;
    mobile_number?: string;
    mobileNumber?: string;
    roles?: MemberRoleRef[];
}

export interface CustomTeamsListProps {
    /** 'institute' (default) — original institute-wide custom teams flow.
     *  'subOrg' — scope listing/add/remove to a specific sub-org (server-enforced). */
    mode?: 'institute' | 'subOrg';
    /** Required when mode='subOrg'. */
    subOrgId?: string;
}

export function CustomTeamsList({ mode = 'institute', subOrgId }: CustomTeamsListProps = {}) {
    const { t } = useTranslation('manageCustomTeamsCustomTeamsList');
    // Institutes rename this concept via Settings → Naming (Channel Partner,
    // Branch, Franchise, VLE …); user-facing labels must follow that.
    const subOrgTerm = getTerminology(OtherTerms.SubOrg, SystemTerms.SubOrg);
    // Only constrains role-granted users; admins and sub-org admins always pass.
    // Institute-mode listing is unrelated to channel-partner permissions.
    const canManageTeam = mode !== 'subOrg' || subOrgPermission('canManageTeam');
    const queryClient = useQueryClient();
    const [isAddMemberOpen, setIsAddMemberOpen] = useState(false);
    const [accessModalUserId, setAccessModalUserId] = useState<string | null>(null);
    const [accessModalUserName, setAccessModalUserName] = useState<string>('');
    // In subOrg mode a row click opens the payment-history drawer (CPO installments +
    // invoices) instead of the per-permissions UserAccessModal.
    const [historyDrawer, setHistoryDrawer] = useState<{
        userId: string;
        name?: string;
    } | null>(null);
    const [selectedTab, setSelectedTab] = useState<SubOrgTab>('active');

    const { data: rolesResponse, isLoading: isLoadingRoles } = useQuery({
        queryKey: ['custom-roles'],
        queryFn: getAllRoles,
    });

    const activeRoles = rolesResponse || [];
    const instituteId = getInstituteId();

    const { data, isLoading: isLoadingUsers } = useQuery({
        queryKey: ['custom-teams', mode, subOrgId, activeRoles],
        queryFn: async () => {
            if (!activeRoles.length) return { content: [] };

            if (mode === 'subOrg') {
                if (!subOrgId) return { content: [] };
                // Sub-org members should only have custom (non-system) roles.
                // Strip system role names defensively even if the backend lists them.
                const SYSTEM_ROLES = new Set([
                    'ADMIN',
                    'TEACHER',
                    'STUDENT',
                    'EVALUATOR',
                    'CONTENT CREATOR',
                    'ASSESSMENT CREATOR',
                ]);
                const customRoleNames = activeRoles
                    .map((r: any) => r.name)
                    .filter((n: string) => !SYSTEM_ROLES.has((n || '').toUpperCase()));
                const resp = await listSubOrgTeamMembers({
                    sub_org_id: subOrgId,
                    institute_id: instituteId!,
                    roles: customRoleNames,
                    // INVITED covers freshly added members who haven't accepted yet.
                    status: ['ACTIVE', 'DISABLED', 'INVITED'],
                    page_number: 0,
                    page_size: 50,
                });
                // Normalize to the same shape the institute flow expects
                return { content: resp.content || [] };
            }

            const mappedRoles = activeRoles.map((role: any) => ({
                id: role.id,
                name: role.name,
            }));

            return fetchInstituteDashboardUsers(
                instituteId,
                {
                    roles: mappedRoles,
                    status: [
                        { id: '1', name: 'ACTIVE' },
                        { id: '2', name: 'DISABLED' },
                    ],
                },
                0, // pageNumber
                50 // pageSize
            );
        },
        enabled: activeRoles.length > 0 && (mode !== 'subOrg' || !!subOrgId),
    });

    const allMembers = data?.content || [];

    // Pending-installments lookup, only in subOrg mode. Only members with non-PAID
    // StudentFeePayment rows are returned by the backend; absent members render '—'.
    const { data: pendingDues } = useQuery<SubOrgTeamPendingInstallments>({
        queryKey: ['sub-org-team-pending-installments', subOrgId],
        queryFn: () => getSubOrgTeamPendingInstallments(subOrgId!, instituteId!),
        enabled: mode === 'subOrg' && !!subOrgId && !!instituteId,
        staleTime: 30000,
    });
    const duesByUserId = (pendingDues?.members || []).reduce<
        Record<string, SubOrgTeamPendingInstallments['members'][number]>
    >((acc, row) => {
        acc[row.user_id] = row;
        return acc;
    }, {});

    // Status derivation has to mirror the cell-level logic — auth-service doesn't set the
    // top-level `status` field, so fall back to the first institute-scoped role's status.
    const instituteIdForFilter = getInstituteId();
    const memberStatus = (m: any): string =>
        m.status ||
        (m.roles || []).find((r: any) => r.institute_id === instituteIdForFilter)?.status ||
        'UNKNOWN';

    const activeMembers = allMembers.filter((m: any) => {
        const s = memberStatus(m);
        return s === 'ACTIVE' || s === 'DISABLED';
    });
    const invitedMembers = allMembers.filter((m: any) => memberStatus(m) === 'INVITED');

    // In subOrg mode the table content depends on the tab; institute mode keeps original behaviour.
    const members =
        mode === 'subOrg'
            ? selectedTab === 'active'
                ? activeMembers
                : invitedMembers
            : allMembers;

    // ---- Toolbar state. The list had no search, no filter and no pagination: every
    // member of every sub-org rendered in one unbounded table, which is fine at five
    // rows and unusable at eighty.
    const [searchInput, setSearchInput] = useState('');
    const [roleFilter, setRoleFilter] = useState<string[]>([]);
    const [page, setPage] = useState(0);
    const [pageSize, setPageSize] = useState(MEMBER_PAGE_SIZE);

    /** Institute-scoped role names present on the loaded members → the filter's options. */
    const roleOptions = useMemo(() => {
        const names = new Set<string>();
        (members as MemberRow[]).forEach((m) => {
            (m.roles || [])
                .filter((r) => r.institute_id === instituteIdForFilter)
                .forEach((r) => {
                    const label = r.role_name ? mapRoleToCustomName(r.role_name) : '';
                    if (label) names.add(label);
                });
        });
        return [...names].sort((a, b) => a.localeCompare(b)).map((v) => ({ value: v, label: v }));
    }, [members, instituteIdForFilter]);

    const q = searchInput.trim().toLowerCase();
    const filteredMembers = useMemo(
        () =>
            (members as MemberRow[]).filter((m) => {
                if (roleFilter.length) {
                    const names = (m.roles || [])
                        .filter((r) => r.institute_id === instituteIdForFilter)
                        .map((r) => (r.role_name ? mapRoleToCustomName(r.role_name) : ''));
                    if (!names.some((n) => roleFilter.includes(n))) return false;
                }
                if (!q) return true;
                return [m.full_name, m.name, m.email, m.mobile_number, m.mobileNumber]
                    .filter(Boolean)
                    .join(' ')
                    .toLowerCase()
                    .includes(q);
            }),
        [members, q, roleFilter, instituteIdForFilter]
    );
    const hasActiveFilters = !!q || roleFilter.length > 0;

    // Any filter change — or a tab switch — jumps back to the first page.
    useEffect(() => {
        setPage(0);
    }, [q, roleFilter, selectedTab]);

    const totalPages = Math.max(1, Math.ceil(filteredMembers.length / pageSize));
    const pagedMembers = filteredMembers.slice(page * pageSize, page * pageSize + pageSize);

    // Which member the remove dialog is targeting (null = closed).
    const [removeTarget, setRemoveTarget] = useState<{ userId: string; name: string } | null>(null);

    const removeMutation = useMutation({
        mutationFn: async (vars: {
            userId: string;
            removeMode: 'SOFT' | 'HARD';
            accessTillDate: string | null;
        }) => {
            if (mode !== 'subOrg' || !subOrgId) {
                throw new Error('Remove is only supported in sub-org mode');
            }
            return removeSubOrgTeamMember({
                sub_org_id: subOrgId,
                institute_id: instituteId!,
                user_id: vars.userId,
                mode: vars.removeMode,
                access_till_date: vars.accessTillDate,
            });
        },
        onSuccess: (data, vars) => {
            toast.success(
                vars.removeMode === 'SOFT'
                    ? t('toast.removeScheduled')
                    : t('toast.removed', { org: subOrgTerm.toLowerCase() })
            );
            if (data.kept_roles?.length) {
                toast.warning(
                    t('toast.rolesKept', {
                        roles: data.kept_roles.join(', '),
                        org: subOrgTerm.toLowerCase(),
                    }),
                    { duration: 12000 }
                );
            }
            setRemoveTarget(null);
            queryClient.invalidateQueries({ queryKey: ['custom-teams'] });
        },
        onError: (err: any) => {
            toast.error(err?.response?.data?.message || err?.message || t('toast.removeFailed'));
        },
    });

    if (isLoadingRoles || isLoadingUsers) return <DashboardLoader />;

    return (
        <div className="flex flex-col gap-4">
            {/* One row: search, filters, which people; the page's action at the end. */}
            <div className="flex flex-wrap items-center gap-2">
                <SearchField
                    aria-label={t('search.ariaLabel')}
                    value={searchInput}
                    onChange={(e) => setSearchInput(e.target.value)}
                    placeholder={t('search.placeholder')}
                    onClear={() => setSearchInput('')}
                    clearLabel={t('search.clearAriaLabel')}
                />
                {roleOptions.length > 0 && (
                    <MultiSelectFilter
                        label={t('filters.roleLabel')}
                        options={roleOptions}
                        selected={roleFilter}
                        onChange={setRoleFilter}
                        placeholder={t('filters.rolePlaceholder')}
                    />
                )}
                {mode === 'subOrg' && (
                    <Segmented
                        asTabs
                        options={[
                            {
                                value: 'active',
                                label: t('tabs.active'),
                                count: activeMembers.length,
                            },
                            {
                                value: 'invited',
                                label: t('tabs.invited'),
                                count: invitedMembers.length,
                            },
                        ]}
                        value={selectedTab}
                        onChange={(value) => setSelectedTab(value as SubOrgTab)}
                    />
                )}
                {canManageTeam && (
                    <MyButton
                        type="button"
                        scale="medium"
                        className="ms-auto"
                        onClick={() => setIsAddMemberOpen(true)}
                    >
                        <Plus size={16} />
                        {t('addMember')}
                    </MyButton>
                )}
            </div>

            {hasActiveFilters && (
                <div className="flex flex-wrap items-center gap-2">
                    <span className="text-caption text-neutral-600">
                        {t('filters.summary', {
                            filtered: filteredMembers.length,
                            count: members.length,
                        })}
                    </span>
                    {!!q && (
                        <FilterChip
                            label={t('filters.chipSearchLabel')}
                            value={searchInput.trim()}
                            onRemove={() => setSearchInput('')}
                        />
                    )}
                    {roleFilter.map((value) => (
                        <FilterChip
                            key={`role-${value}`}
                            label={t('filters.chipRoleLabel')}
                            value={value}
                            onRemove={() => setRoleFilter(roleFilter.filter((v) => v !== value))}
                        />
                    ))}
                    <MyButton
                        type="button"
                        buttonType="text"
                        scale="small"
                        onClick={() => {
                            setSearchInput('');
                            setRoleFilter([]);
                        }}
                    >
                        {t('filters.clearAll')}
                    </MyButton>
                </div>
            )}

            {pagedMembers.length === 0 ? (
                <EmptyState
                    title={hasActiveFilters ? t('empty.noMatch') : t('empty.none')}
                />
            ) : (
                <Table>
                    <TableHeader>
                        <TableRow className="whitespace-nowrap">
                            <TableHead>{t('table.member')}</TableHead>
                            <TableHead>{t('table.phone')}</TableHead>
                            <TableHead>{t('table.roles')}</TableHead>
                            <TableHead>{t('table.status')}</TableHead>
                            {mode === 'subOrg' && <TableHead>{t('table.pendingDues')}</TableHead>}
                            {mode === 'subOrg' && canManageTeam && (
                                <TableHead>
                                    <span className="sr-only">{t('table.actions')}</span>
                                </TableHead>
                            )}
                        </TableRow>
                    </TableHeader>
                    <TableBody>
                        {pagedMembers.map((member: any) => {
                            const memberId = member.id || member.userId;
                            const name = member.full_name || member.name;
                            const instituteRoles = (member.roles || []).filter(
                                (r: any) => r.institute_id === getInstituteId()
                            );
                            // The status sits on each role of this institute, not on the person.
                            const status = member.status || instituteRoles[0]?.status || 'UNKNOWN';
                            const dues = memberId ? duesByUserId[memberId] : undefined;
                            return (
                                <TableRow
                                    key={memberId}
                                    className="cursor-pointer"
                                    onClick={() => {
                                        if (mode === 'subOrg') {
                                            setHistoryDrawer({ userId: memberId, name });
                                        } else {
                                            setAccessModalUserId(memberId);
                                            setAccessModalUserName(name);
                                        }
                                    }}
                                >
                                    <TableCell>
                                        <div className="flex min-w-0 items-center gap-3">
                                            <Initials name={name} />
                                            <div className="min-w-0">
                                                <p className="truncate font-medium text-neutral-900">
                                                    {name}
                                                </p>
                                                <p className="truncate text-caption text-neutral-600">
                                                    {member.email}
                                                </p>
                                            </div>
                                        </div>
                                    </TableCell>
                                    <TableCell className="whitespace-nowrap">
                                        {member.mobile_number || member.mobileNumber || '—'}
                                    </TableCell>
                                    <TableCell>
                                        {instituteRoles
                                            .map((role: any) => mapRoleToCustomName(role.role_name))
                                            .join(', ') || '—'}
                                    </TableCell>
                                    <TableCell>
                                        <StatusPill tone={MEMBER_TONE[status] ?? 'neutral'}>
                                            {codeToWords(status)}
                                        </StatusPill>
                                    </TableCell>
                                    {mode === 'subOrg' && (
                                        <TableCell>
                                            {/* Most team members have no instalment plan. */}
                                            {!dues ||
                                            (dues.pending_installments_count ?? 0) === 0 ? (
                                                '—'
                                            ) : (
                                                <>
                                                    <p className="font-medium text-neutral-900">
                                                        {`₹${Number(
                                                            dues.outstanding_amount ?? 0
                                                        ).toLocaleString('en-IN', {
                                                            maximumFractionDigits: 2,
                                                        })}`}
                                                    </p>
                                                    <p className="text-caption text-neutral-600">
                                                        {[
                                                            t('dues.pendingCount', {
                                                                count: dues.pending_installments_count,
                                                            }),
                                                            dues.next_due_date &&
                                                                t('dues.next', {
                                                                    date: formatDate(
                                                                        dues.next_due_date
                                                                    ),
                                                                }),
                                                        ]
                                                            .filter(Boolean)
                                                            .join(' · ')}
                                                    </p>
                                                </>
                                            )}
                                        </TableCell>
                                    )}
                                    {mode === 'subOrg' && canManageTeam && (
                                        <TableCell
                                            className="text-end"
                                            onClick={(e) => e.stopPropagation()}
                                        >
                                            <MyButton
                                                type="button"
                                                buttonType="text"
                                                scale="small"
                                                layoutVariant="icon"
                                                disable={removeMutation.isPending}
                                                aria-label={t('actions.removeFrom', {
                                                    org: subOrgTerm.toLowerCase(),
                                                })}
                                                title={t('actions.removeFrom', {
                                                    org: subOrgTerm.toLowerCase(),
                                                })}
                                                onClick={() => {
                                                    if (!memberId) return;
                                                    setRemoveTarget({
                                                        userId: memberId,
                                                        name:
                                                            member.full_name ||
                                                            member.fullName ||
                                                            'this user',
                                                    });
                                                }}
                                            >
                                                <Trash size={16} />
                                            </MyButton>
                                        </TableCell>
                                    )}
                                </TableRow>
                            );
                        })}
                    </TableBody>
                </Table>
            )}

            {filteredMembers.length > 0 && (
                <MyPagination
                    currentPage={page}
                    totalPages={totalPages}
                    onPageChange={setPage}
                    totalElements={filteredMembers.length}
                    pageSize={pageSize}
                    onPageSizeChange={(size) => {
                        setPageSize(size);
                        setPage(0);
                    }}
                />
            )}

            <AddMemberForm
                open={isAddMemberOpen}
                onOpenChange={setIsAddMemberOpen}
                mode={mode}
                subOrgId={subOrgId}
            />

            <UserAccessModal
                open={!!accessModalUserId}
                onOpenChange={(open) => !open && setAccessModalUserId(null)}
                userId={accessModalUserId}
                userName={accessModalUserName}
            />

            <MemberHistoryDrawer
                open={!!historyDrawer}
                onOpenChange={(o) => !o && setHistoryDrawer(null)}
                userId={historyDrawer?.userId || null}
                userName={historyDrawer?.name}
                subtitle="Team member"
                readOnly={isCallerSubOrgAdmin()}
            />

            <SubOrgRemoveMemberDialog
                open={!!removeTarget}
                onOpenChange={(o) => !o && setRemoveTarget(null)}
                memberName={removeTarget?.name || 'this user'}
                isPending={removeMutation.isPending}
                onConfirm={(removeMode, accessTillDate) => {
                    if (!removeTarget) return;
                    removeMutation.mutate({
                        userId: removeTarget.userId,
                        removeMode,
                        accessTillDate,
                    });
                }}
            />
        </div>
    );
}
