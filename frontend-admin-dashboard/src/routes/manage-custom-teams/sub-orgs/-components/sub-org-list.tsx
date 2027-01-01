import { useCallback, useEffect, useId, useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useNavigate } from '@tanstack/react-router';
import { useQuery } from '@tanstack/react-query';
import { getSubOrgsWithDetails, type SubOrgListItem } from '../../-services/custom-team-services';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import {
    Table,
    TableBody,
    TableCell,
    TableHead,
    TableHeader,
    TableRow,
} from '@/components/ui/table';
import {
    getTerminology,
    getTerminologyPlural,
} from '@/components/common/layout-container/sidebar/utils';
import { OtherTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { MyButton } from '@/components/design-system/button';
import { Input } from '@/components/ui/input';
import { MultiSelectFilter } from '@/components/shared/leads/multi-select-filter';
import { ManageColumnsPopover } from '@/components/shared/leads/manage-columns-popover';
import {
    useLeadColumnPrefs,
    useColumnOrderPrefs,
    useColumnWidthPrefs,
    orderColumnIds,
    type LeadColumnToggle,
} from '@/components/shared/leads/use-lead-column-prefs';
import { ColumnResizeHandle } from '@/components/shared/leads/column-resize-handle';
import { CaretDown, CaretUp, CaretUpDown, DownloadSimple } from '@phosphor-icons/react';
import { buildCsv, downloadCsv } from '../../-utils/list-export';
import {
    buildSubOrgColumns,
    compareSubOrgs,
    subOrgCsvHeaders,
    subOrgCsvRows,
    DEFAULT_HIDDEN_SUB_ORG_COLUMNS,
    type SortDirection,
    type SubOrgColumn,
} from '../../-utils/sub-org-columns';
import { CreateSubOrgModal } from './create-sub-org-modal';
import { SubOrgPlanCounts } from './SubOrgPlanCounts';
import { ShareAdminCredentialsDialog } from './share-admin-credentials-dialog';
import { SubOrgStatusDialog, isSubOrgActive } from './sub-org-status-dialog';
import { FilterChip } from '../../-components/filter-chip';
import { Skeleton } from '@/components/ui/skeleton';
import { MyPagination } from '@/components/design-system/pagination';
import { toast } from 'sonner';
import { buildSubOrgSlug } from '@/routes/manage-suborg-teams/-utils/sub-org-slug';
import { humanizeStatus, subOrgDisplayStatus } from '../../-utils/status-display';
import createInviteLink from '@/routes/manage-students/invite/-utils/createInviteLink';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { subOrgPermission } from '@/lib/display-settings/sub-org-module';
import { isCallerSubOrgMember } from '@/lib/auth/facultyAccessUtils';
import { cn } from '@/lib/utils';
import { EmptyState, ErrorState } from '@/components/design-system/empty-state';
import { SearchField } from '@/components/design-system/search-field';


/** Default rows-per-page; the footer's selector can change it. */
const SUB_ORG_PAGE_SIZE = 10;

/** Facet key for rows with no status at all (no admin plan and no sub-org status). */
const NO_PLAN = '__NO_PLAN__';

/** Per-browser column layout, same keys convention as Manage Payments / submissions. */
const COLUMN_PREFS_KEY = 'sub-orgs:hidden-columns';
const COLUMN_ORDER_KEY = 'sub-orgs:column-order';
const COLUMN_WIDTH_KEY = 'sub-orgs:column-widths';

/** Distinct, sorted non-blank values of one field across the rows → filter options. */
const facetOptions = (
    rows: SubOrgListItem[],
    pick: (row: SubOrgListItem) => string | null | undefined
) => {
    const values = new Set<string>();
    rows.forEach((row) => {
        const v = pick(row)?.trim();
        if (v) values.add(v);
    });
    return [...values].sort((a, b) => a.localeCompare(b)).map((value) => ({ value, label: value }));
};

/**
 * Placeholder rows while the list loads. Replaces a full-page spinner: the toolbar and the
 * column headers are already known, so blanking the whole screen (and then reflowing it)
 * costs more than it communicates.
 */
function SkeletonRows({ columns }: { columns: number }) {
    return (
        <>
            {Array.from({ length: 5 }, (_, row) => (
                <TableRow key={row}>
                    {Array.from({ length: columns }, (_, col) => (
                        <TableCell key={col}>
                            <Skeleton className="h-4 w-full" />
                        </TableCell>
                    ))}
                </TableRow>
            ))}
        </>
    );
}

export function SubOrgList({
    createOpen,
    onCreateOpenChange,
}: {
    /** The page's header holds the button that opens the create dialog. */
    createOpen: boolean;
    onCreateOpenChange: (open: boolean) => void;
}) {
    const { t } = useTranslation('manageCustomTeamsSubOrgList');
    const { t: tColumns } = useTranslation('manageCustomTeamsSubOrgColumns');
    /** Row whose admin is about to be re-sent their login details; null = dialog closed. */
    const [credentialsTarget, setCredentialsTarget] = useState<SubOrgListItem | null>(null);
    const [statusTarget, setStatusTarget] = useState<SubOrgListItem | null>(null);
    const { t: tStatus } = useTranslation('manageCustomTeamsSubOrgStatusDialog');
    const [searchInput, setSearchInput] = useState('');
    const [statusFilter, setStatusFilter] = useState<string[]>([]);
    const [cityFilter, setCityFilter] = useState<string[]>([]);
    const [stateFilter, setStateFilter] = useState<string[]>([]);
    /** Free text, matched as a prefix — typing "20" narrows to the 20xxxx pincodes. */
    const [pincodeFilter, setPincodeFilter] = useState('');
    const [page, setPage] = useState(0);
    const [pageSize, setPageSize] = useState(SUB_ORG_PAGE_SIZE);
    /** Ties the search label to its input; useId keeps it unique if the list ever repeats. */
    const searchId = useId();
    /** Which column the table is ordered by; null = the backend's newest-first order. */
    const [sort, setSort] = useState<{ id: string; direction: SortDirection } | null>(null);
    const navigate = useNavigate();

    const instituteId = getCurrentInstituteId();
    // Creating a channel partner is an institute-level action, not something scoped
    // to the ones assigned to you — hide it for roles granted the module via
    // Display Settings. The rows themselves are already scoped by the backend.
    // Per-role capabilities (institute admins and sub-org admins always pass).
    const canCreate = subOrgPermission('canCreate');
    const canExport = subOrgPermission('canExport');
    // Mirrors the backend's PERM_MANAGE_TEAM gate on resend-admin-credentials, so a role
    // without it never sees a menu item that would only 403.
    const canShareCredentials = subOrgPermission('canManageTeam');
    // Mirrors the backend's gates on deactivate / activate: PERM_EDIT_CONFIG, and never a
    // sub-org's own people.
    const canChangeStatus = subOrgPermission('canEditConfig') && !isCallerSubOrgMember();
    // Prefer the institute's white-label learner domain so the invite opens on
    // the institute's own portal; a backend `short_url` (already domain-correct)
    // still wins when present.
    const { instituteDetails } = useInstituteDetailsStore();
    // Fetch the WHOLE list (no page/size): search matches admin email/phone and the
    // status filter matches plan status — enrichment fields that live outside this
    // service's DB, so filtering must happen over the full dataset client-side.
    // "Whole list" is caller-scoped: the backend returns only the sub-orgs assigned
    // to the caller unless they're a root user or a true institute admin, so every
    // filter, facet, page and export below is confined to the assigned set.
    const { data, isLoading, isError, error } = useQuery({
        queryKey: ['sub-orgs-with-details', instituteId],
        queryFn: () => getSubOrgsWithDetails(instituteId),
        enabled: !!instituteId,
    });
    const allSubOrgs = useMemo(() => data?.content ?? [], [data?.content]);

    // Status filter options come from the data itself (nothing hardcoded): the
    // distinct statuses present (admin plan status, else the sub-org's own), plus
    // "No plan" only when such rows exist.
    const statusOptions = useMemo(() => {
        const present = new Set<string>();
        let hasNoPlan = false;
        allSubOrgs.forEach((o) => {
            const status = subOrgDisplayStatus(o);
            if (status) present.add(status);
            else hasNoPlan = true;
        });
        const options = [...present]
            .sort()
            .map((value) => ({ value, label: humanizeStatus(value) }));
        if (hasNoPlan) options.push({ value: NO_PLAN, label: t('filters.noPlanOption') });
        return options;
    }, [allSubOrgs, t]);

    // City/State options come from the loaded rows (address stamped on the spawned
    // institute at registration) — a filter only appears when values exist. Address and
    // pincode deliberately get no facet: both are near-unique per row, so every option
    // would match exactly one VLE. Free-text search and the pincode box cover them.
    const cityOptions = useMemo(() => facetOptions(allSubOrgs, (o) => o.city), [allSubOrgs]);
    const stateOptions = useMemo(() => facetOptions(allSubOrgs, (o) => o.state), [allSubOrgs]);

    const q = searchInput.trim().toLowerCase();
    const filteredSubOrgs = useMemo(
        () =>
            allSubOrgs.filter((o) => {
                if (statusFilter.length) {
                    const key = subOrgDisplayStatus(o) || NO_PLAN;
                    if (!statusFilter.includes(key)) return false;
                }
                if (cityFilter.length && !cityFilter.includes(o.city?.trim() || '')) return false;
                if (stateFilter.length && !stateFilter.includes(o.state?.trim() || ''))
                    return false;
                const pin = pincodeFilter.trim();
                if (pin && !(o.pincode?.trim() || '').startsWith(pin)) return false;
                if (q) {
                    const haystack = [
                        o.name,
                        o.admin_name,
                        o.admin_email,
                        o.admin_phone,
                        o.address_line,
                        o.city,
                        o.state,
                        o.pincode,
                        o.invite_code,
                    ]
                        .filter(Boolean)
                        .join(' ')
                        .toLowerCase();
                    if (!haystack.includes(q)) return false;
                }
                return true;
            }),
        [allSubOrgs, q, statusFilter, cityFilter, stateFilter, pincodeFilter]
    );
    const hasActiveFilters =
        !!q ||
        statusFilter.length > 0 ||
        cityFilter.length > 0 ||
        stateFilter.length > 0 ||
        pincodeFilter.trim().length > 0;

    // Any filter change jumps back to the first page.
    useEffect(() => {
        setPage(0);
    }, [q, statusFilter, cityFilter, stateFilter, pincodeFilter]);

    // Row click navigates to the institute-admin deep page for that sub-org.
    const openSubOrg = useCallback(
        (org: SubOrgListItem) => {
            const id = org.suborg_id;
            if (!id) return;
            navigate({
                to: '/manage-custom-teams/sub-orgs/$subOrgSlug',
                params: { subOrgSlug: buildSubOrgSlug({ id, name: org.name || '' }) },
            });
        },
        [navigate]
    );

    // Full invite URL for a row: backend short_url when present, otherwise built
    // from the invite code (never the bare code — that's not a usable link).
    const buildInviteUrl = useCallback(
        (org: SubOrgListItem): string =>
            org.short_url ||
            (org.invite_code
                ? createInviteLink(org.invite_code, instituteDetails?.learner_portal_base_url)
                : ''),
        [instituteDetails?.learner_portal_base_url]
    );

    const copyInviteLink = useCallback(
        (e: React.MouseEvent, org: SubOrgListItem) => {
            e.stopPropagation();
            const url = buildInviteUrl(org);
            if (url) {
                navigator.clipboard.writeText(url);
                toast.success(t('toasts.inviteLinkCopied'));
            }
        },
        [buildInviteUrl, t]
    );

    // Column layout, remembered per browser: which columns are on, and their order.
    const { hiddenColumns, toggleColumn, resetColumns } = useLeadColumnPrefs(
        COLUMN_PREFS_KEY,
        DEFAULT_HIDDEN_SUB_ORG_COLUMNS
    );
    const { columnOrder, setColumnOrder, resetColumnOrder } = useColumnOrderPrefs(COLUMN_ORDER_KEY);
    const {
        columnWidths,
        setColumnWidth,
        commitColumnWidths,
        clearColumnWidth,
        resetColumnWidths,
    } = useColumnWidthPrefs(COLUMN_WIDTH_KEY);

    /** Every column this table can render, in their natural order. */
    const naturalColumns = useMemo<SubOrgColumn[]>(
        () =>
            buildSubOrgColumns({
                t: tColumns,
                inviteTerm: getTerminology(OtherTerms.Invite, SystemTerms.Invite),
                buildInviteUrl,
                copyInviteLink,
                openSubOrg,
                shareCredentials: canShareCredentials ? setCredentialsTarget : undefined,
                statusAction: canChangeStatus
                    ? {
                          label: (o) =>
                              isSubOrgActive(o.status)
                                  ? tStatus('action.deactivate')
                                  : tStatus('action.activate'),
                          onSelect: setStatusTarget,
                      }
                    : undefined,
            }),
        [
            tColumns,
            tStatus,
            buildInviteUrl,
            copyInviteLink,
            openSubOrg,
            canShareCredentials,
            canChangeStatus,
        ]
    );

    /** Natural ids reconciled against the saved order — the on-screen left-to-right order. */
    const orderedColumns = useMemo(() => {
        const byId = new Map(naturalColumns.map((c) => [c.id, c]));
        return orderColumnIds([...byId.keys()], columnOrder)
            .map((id) => byId.get(id))
            .filter((c): c is SubOrgColumn => !!c);
    }, [naturalColumns, columnOrder]);

    // The popover lists every column (locked ones included, so they can still be dragged);
    // the table and the CSV render only the ones left visible.
    const columnToggles = useMemo<LeadColumnToggle[]>(
        () => orderedColumns.map(({ id, label, locked }) => ({ id, label, locked })),
        [orderedColumns]
    );
    const visibleColumns = useMemo(
        () => orderedColumns.filter((c) => c.locked || !hiddenColumns.has(c.id)),
        [orderedColumns, hiddenColumns]
    );

    /**
     * Rows in the order the table shows them. Sorting is client-side like every other filter
     * on this screen — the whole caller-scoped list is already in memory, and the sortable
     * fields include enrichment (plan status, seats, learner count) that the backend query
     * cannot ORDER BY anyway.
     */
    const sortedSubOrgs = useMemo(() => {
        if (!sort) return filteredSubOrgs;
        const column = naturalColumns.find((c) => c.id === sort.id);
        if (!column?.sortValue) return filteredSubOrgs;
        // Copy first: Array.prototype.sort mutates, and filteredSubOrgs is a memo other
        // derivations (the stat cards, the export) read.
        return [...filteredSubOrgs].sort(compareSubOrgs(column, sort.direction));
    }, [filteredSubOrgs, naturalColumns, sort]);

    const totalPages = Math.max(1, Math.ceil(sortedSubOrgs.length / pageSize));
    const firstRowIndex = page * pageSize;
    const subOrgs = sortedSubOrgs.slice(firstRowIndex, firstRowIndex + pageSize);

    /**
     * Header click cycles ascending → descending → back to the default order, so the third
     * click is an undo rather than a state the admin can only escape by reloading.
     */
    const toggleSort = (id: string) => {
        setPage(0);
        setSort((prev) => {
            if (prev?.id !== id) return { id, direction: 'asc' };
            if (prev.direction === 'asc') return { id, direction: 'desc' };
            return null;
        });
    };

    /** "Reset" restores all three halves of the layout — visibility, order and widths. */
    const handleResetColumns = () => {
        resetColumns();
        resetColumnOrder();
        resetColumnWidths();
    };

    /**
     * Pixel width for a column: what the user dragged it to, else its natural default, else
     * nothing (the column sizes to its content as before). Returned as a style object
     * rather than classes because a dragged width is a per-user number with no token.
     */
    const widthStyle = (c: SubOrgColumn) => {
        const w = columnWidths[c.id] ?? c.defaultWidth;
        // width alone is only a hint to the auto table layout; min+max are what actually
        // pin the column so a long name can't stretch it back open.
        return w ? { width: w, minWidth: w, maxWidth: w } : undefined;
    };

    /**
     * Export every row matching the current filters (all pages, not just the visible one),
     * with exactly the columns the table is showing, in the order it is showing them — so
     * what an admin arranged on screen is what lands in the spreadsheet.
     */
    const handleExport = () => {
        if (filteredSubOrgs.length === 0) {
            toast.info(t('toasts.nothingToExport'));
            return;
        }
        const csv = buildCsv(
            subOrgCsvHeaders(visibleColumns),
            subOrgCsvRows(visibleColumns, filteredSubOrgs)
        );
        const safeName = getTerminologyPlural(OtherTerms.SubOrg, SystemTerms.SubOrg).replace(
            /[^\w.-]+/g,
            '_'
        );
        downloadCsv(csv, `${safeName}_list.csv`);
        const term =
            filteredSubOrgs.length === 1
                ? getTerminology(OtherTerms.SubOrg, SystemTerms.SubOrg).toLowerCase()
                : getTerminologyPlural(OtherTerms.SubOrg, SystemTerms.SubOrg).toLowerCase();
        toast.success(t('toasts.exported', { count: filteredSubOrgs.length, term }));
    };

    // A failed fetch must NOT fall through to the empty table. React Query leaves `data`
    // undefined on error, which previously rendered "No <partners> found." — telling an
    // admin their institute has none when the real cause was a 403 (role not permitted,
    // or a backend that predates assignment scoping). Two very different problems that
    // looked identical, so the error is surfaced explicitly.
    if (isError) {
        const status = (error as { response?: { status?: number } })?.response?.status;
        return (
            <ErrorState
                title={t('error.title', {
                    term: getTerminologyPlural(OtherTerms.SubOrg, SystemTerms.SubOrg).toLowerCase(),
                })}
                message={status === 403 ? t('error.forbidden') : t('error.generic')}
            />
        );
    }

    return (
        <div className="space-y-4">
            <SubOrgPlanCounts
                rows={allSubOrgs}
                loading={isLoading}
                noPlanKey={NO_PLAN}
                selected={statusFilter}
                onSelect={setStatusFilter}
            />
            <div className="flex flex-col gap-3">
                <div className="flex flex-wrap items-center gap-2">
                    <SearchField
                        id={searchId}
                        aria-label={t('filters.searchAriaLabel')}
                        value={searchInput}
                        onChange={(e) => setSearchInput(e.target.value)}
                        placeholder={t('filters.searchPlaceholder')}
                        onClear={() => setSearchInput('')}
                        clearLabel={t('filters.clearSearchAriaLabel')}
                    />
                    {statusOptions.length > 0 && (
                        <MultiSelectFilter
                            label={t('filters.status')}
                            options={statusOptions}
                            selected={statusFilter}
                            onChange={setStatusFilter}
                            placeholder={t('filters.statusSearchPlaceholder')}
                            widthClass="w-auto"
                        />
                    )}
                    {cityOptions.length > 0 && (
                        <MultiSelectFilter
                            label={t('filters.city')}
                            options={cityOptions}
                            selected={cityFilter}
                            onChange={setCityFilter}
                            placeholder={t('filters.citySearchPlaceholder')}
                            widthClass="w-auto"
                        />
                    )}
                    {stateOptions.length > 0 && (
                        <MultiSelectFilter
                            label={t('filters.state')}
                            options={stateOptions}
                            selected={stateFilter}
                            onChange={setStateFilter}
                            placeholder={t('filters.stateSearchPlaceholder')}
                            widthClass="w-auto"
                        />
                    )}
                    {/* The placeholder is the field's name, not a sample value: "110001" read as a
                        pincode that was already applied. */}
                    <Input
                        aria-label={t('filters.pincodeAriaLabel')}
                        value={pincodeFilter}
                        onChange={(e) => setPincodeFilter(e.target.value)}
                        placeholder={t('filters.pincodePlaceholder')}
                        inputMode="numeric"
                        className={cn(
                            'h-9 w-24',
                            pincodeFilter.trim() && 'border-primary-300 bg-primary-50'
                        )}
                    />
                    <div className="ms-auto flex shrink-0 items-center gap-2">
                        <ManageColumnsPopover
                            compact
                            columns={columnToggles}
                            hiddenColumns={hiddenColumns}
                            onToggle={toggleColumn}
                            onReset={handleResetColumns}
                            onReorder={setColumnOrder}
                        />
                        {canExport && (
                            <MyButton
                                buttonType="secondary"
                                onClick={handleExport}
                                disable={filteredSubOrgs.length === 0}
                            >
                                <DownloadSimple className="size-4" />
                                {t('actions.export')}
                            </MyButton>
                        )}
                    </div>
                </div>

                {hasActiveFilters && (
                    <div className="flex flex-wrap items-center gap-2">
                        <span className="text-caption text-neutral-600">
                            {t('summary.filteredCount', {
                                filtered: filteredSubOrgs.length,
                                total: allSubOrgs.length,
                                term: getTerminologyPlural(
                                    OtherTerms.SubOrg,
                                    SystemTerms.SubOrg
                                ).toLowerCase(),
                            })}
                        </span>
                        {!!q && (
                            <FilterChip
                                label={t('filters.search')}
                                value={searchInput.trim()}
                                onRemove={() => setSearchInput('')}
                            />
                        )}
                        {statusFilter.map((value) => (
                            <FilterChip
                                key={`status-${value}`}
                                label={t('filters.status')}
                                value={
                                    value === NO_PLAN
                                        ? t('filters.noPlanOption')
                                        : humanizeStatus(value)
                                }
                                onRemove={() =>
                                    setStatusFilter(statusFilter.filter((v) => v !== value))
                                }
                            />
                        ))}
                        {cityFilter.map((value) => (
                            <FilterChip
                                key={`city-${value}`}
                                label={t('filters.city')}
                                value={value}
                                onRemove={() =>
                                    setCityFilter(cityFilter.filter((v) => v !== value))
                                }
                            />
                        ))}
                        {stateFilter.map((value) => (
                            <FilterChip
                                key={`state-${value}`}
                                label={t('filters.state')}
                                value={value}
                                onRemove={() =>
                                    setStateFilter(stateFilter.filter((v) => v !== value))
                                }
                            />
                        ))}
                        {!!pincodeFilter.trim() && (
                            <FilterChip
                                label={t('filters.pincodeAriaLabel')}
                                value={pincodeFilter.trim()}
                                onRemove={() => setPincodeFilter('')}
                            />
                        )}
                        <MyButton
                            buttonType="text"
                            scale="small"
                            onClick={() => {
                                setSearchInput('');
                                setStatusFilter([]);
                                setCityFilter([]);
                                setStateFilter([]);
                                setPincodeFilter('');
                            }}
                        >
                            {t('filters.clearAll')}
                        </MyButton>
                    </div>
                )}

                {/* Eleven columns need more width than a laptop has: the table scrolls in its frame. */}
                {!isLoading && (!subOrgs || subOrgs.length === 0) ? (
<EmptyState
                                            title={t(
                                                hasActiveFilters ? 'empty.filtered' : 'empty.none',
                                                {
                                                    term: getTerminologyPlural(
                                                        OtherTerms.SubOrg,
                                                        SystemTerms.SubOrg
                                                    ).toLowerCase(),
                                                }
                                            )}
                                        />
                ) : (
                <div>
                    <Table>
                        <TableHeader>
                            <TableRow className="hover:bg-transparent">
                                {visibleColumns.map((c) => {
                                    const active = sort?.id === c.id;
                                    if (!c.sortValue) {
                                        return (
                                            <TableHead
                                                key={c.id}
                                                /* eslint-disable-next-line -- a dragged width is a per-user
                                                   pixel value; no design token can express it. */
                                                style={widthStyle(c)}
                                                className={cn('relative', c.headClassName)}
                                            >
                                                <span className="block truncate">{c.label}</span>
                                                <ColumnResizeHandle
                                                    columnId={c.id}
                                                    label={c.label}
                                                    onResize={setColumnWidth}
                                                    onCommit={commitColumnWidths}
                                                    onClear={clearColumnWidth}
                                                />
                                            </TableHead>
                                        );
                                    }
                                    return (
                                        <TableHead
                                            key={c.id}
                                            /* eslint-disable-next-line -- see above */
                                            style={widthStyle(c)}
                                            className={cn('relative', c.headClassName)}
                                            // Announces the direction to screen readers, which
                                            // otherwise get no hint that the order changed.
                                            aria-sort={
                                                active
                                                    ? sort.direction === 'asc'
                                                        ? 'ascending'
                                                        : 'descending'
                                                    : 'none'
                                            }
                                        >
                                            <button
                                                type="button"
                                                onClick={() => toggleSort(c.id)}
                                                className={cn(
                                                    '-mx-2 flex items-center gap-1 rounded-sm px-2 py-1 text-left transition-colors hover:text-neutral-900 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-400',
                                                    c.headClassName?.includes('text-right') &&
                                                        'ml-auto flex-row-reverse'
                                                )}
                                                // The visible text is just the column name, which
                                                // does not say the control sorts. The label keeps
                                                // that visible text inside it, so voice control
                                                // ("click Name") still targets the right button.
                                                aria-label={t('table.sortBy', { label: c.label })}
                                                title={t('table.sortBy', { label: c.label })}
                                            >
                                                {c.label}
                                                {!active && (
                                                    <CaretUpDown
                                                        className="size-3.5 text-neutral-500"
                                                        aria-hidden="true"
                                                    />
                                                )}
                                                {active && sort.direction === 'asc' && (
                                                    <CaretUp
                                                        className="size-3.5 text-neutral-900"
                                                        weight="bold"
                                                        aria-hidden="true"
                                                    />
                                                )}
                                                {active && sort.direction === 'desc' && (
                                                    <CaretDown
                                                        className="size-3.5 text-neutral-900"
                                                        weight="bold"
                                                        aria-hidden="true"
                                                    />
                                                )}
                                            </button>
                                            <ColumnResizeHandle
                                                columnId={c.id}
                                                label={c.label}
                                                onResize={setColumnWidth}
                                                onCommit={commitColumnWidths}
                                                onClear={clearColumnWidth}
                                            />
                                        </TableHead>
                                    );
                                })}
                            </TableRow>
                        </TableHeader>
                        <TableBody>
                            {isLoading ? (
                                <SkeletonRows columns={visibleColumns.length} />
                            ) : (
                                subOrgs?.map((org) => (
                                    <TableRow
                                        key={org.suborg_id || org.name || 'Unknown'}
                                        // Click-anywhere is a mouse affordance only; the row keeps
                                        // its native `row` semantics and the keyboard route in is
                                        // the name button inside the first cell. Overriding this
                                        // <tr> with role="button" would buy keyboard access at the
                                        // cost of the row no longer being announced as a row.
                                        onClick={() => openSubOrg(org)}
                                        className="cursor-pointer focus-within:bg-neutral-50"
                                    >
                                        {visibleColumns.map((c) => (
                                            <TableCell
                                                key={c.id}
                                                /* eslint-disable-next-line -- matches the header width. */
                                                style={widthStyle(c)}
                                                className={cn(
                                                    // Without this a long value re-widens the column
                                                    // and the drag looks like it was ignored.
                                                    widthStyle(c) && 'overflow-hidden',
                                                    c.cellClassName
                                                )}
                                            >
                                                {c.cell(org)}
                                            </TableCell>
                                        ))}
                                    </TableRow>
                                ))
                            )}
                        </TableBody>
                    </Table>
                </div>
                )}

                {!isLoading && sortedSubOrgs.length > 0 && (
                    // MyPagination already renders "Showing 1 to 10 of 16 entries" plus the
                    // per-page selector when given totalElements/pageSize — no need to
                    // hand-roll a second footer next to it.
                    <MyPagination
                        currentPage={page}
                        totalPages={totalPages}
                        onPageChange={setPage}
                        totalElements={sortedSubOrgs.length}
                        pageSize={pageSize}
                        onPageSizeChange={(size) => {
                            setPageSize(size);
                            // Page 3 of 10-per-page does not exist at 100-per-page.
                            setPage(0);
                        }}
                    />
                )}
            </div>

            {canCreate && (
                <CreateSubOrgModal open={createOpen} onOpenChange={onCreateOpenChange} />
            )}

            <ShareAdminCredentialsDialog
                org={credentialsTarget}
                onOpenChange={(open) => {
                    if (!open) setCredentialsTarget(null);
                }}
            />

            {statusTarget?.suborg_id && (
                <SubOrgStatusDialog
                    open
                    onOpenChange={(open) => {
                        if (!open) setStatusTarget(null);
                    }}
                    subOrgId={statusTarget.suborg_id}
                    subOrgName={statusTarget.name || ''}
                    status={statusTarget.status}
                />
            )}
        </div>
    );
}
