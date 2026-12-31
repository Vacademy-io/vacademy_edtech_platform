import { usePaginationState } from '@/hooks/pagination';
import { SettingsQuickAccessButton } from '@/components/settings/quick-access/SettingsQuickAccessButton';
import { SettingsTabs } from '@/routes/settings/-constants/terms';
import { Skeleton } from '@/components/ui/skeleton';
import { useState, useMemo, useEffect } from 'react';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { CreateCampaignDialog } from '../create-campaign-dialog/CreateCampaignDialog';
import { Plus, SquaresFour, Table as TableIcon } from '@phosphor-icons/react';
import { useCampaignsList } from '../../-hooks/useCampaignsList';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { CampaignItem } from '../../-services/get-campaigns-list';
import { useNavigate } from '@tanstack/react-router';
import { useQuery } from '@tanstack/react-query';
import { listAccessibleSubOrgs } from '@/routes/manage-custom-teams/-services/custom-team-services';
import { toast } from 'sonner';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { ShareQrDialog } from '../share-qr-dialog/ShareQrDialog';
import { LeadPagination } from '@/components/shared/leads';
import {
    getTerminology,
    getTerminologyPlural,
} from '@/components/common/layout-container/sidebar/utils';
import { OtherTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import {
    buildCampaignTypeFilterOptions,
    buildDefaultCampaignTypeOptions,
    campaignTypeLabel,
} from '../../-utils/campaign-types';
import { MultiSelectFilter } from '@/components/shared/leads/multi-select-filter';
import { useLeadTerminology } from '@/hooks/use-lead-terminology';
import { ContentTerms } from '@/routes/settings/-components/NamingSettings';
import { useIntakes } from '@/components/shared/intakes/intakes';
import {
    matchesScope,
    scopeOptions,
    useListScopes,
} from '@/components/shared/intakes/list-scope';
import { useDepartments } from '@/components/shared/departments/departments';
import { LeadListCard } from './LeadListCard';
import { LeadListsTable, idOf } from './LeadListsTable';
import { PageHeader } from '@/components/design-system/page-header';
import { EmptyState, ErrorState } from '@/components/design-system/empty-state';
import { MyButton } from '@/components/design-system/button';
import { Segmented } from '@/components/design-system/segmented';
import type { StatusTone } from '@/components/design-system/status-chips';
import { SearchField } from '@/components/design-system/search-field';

type StatusFilter = 'ALL' | 'ACTIVE' | 'INACTIVE' | 'DRAFT';
const VALID_STATUS: readonly string[] = ['ALL', 'ACTIVE', 'INACTIVE', 'DRAFT'];

const SERVER_FETCH_SIZE = 200;
const SEARCH_DEBOUNCE_MS = 300;
const PAGE_SIZE = 6;
const TABLE_PAGE_SIZE = 25;

type ListView = 'cards' | 'table';
const VIEW_KEY = 'crm-lead-lists-view';
const readSavedView = (): ListView => {
    try {
        return window.localStorage.getItem(VIEW_KEY) === 'table' ? 'table' : 'cards';
    } catch {
        return 'cards';
    }
};

/** Factory-with-parameter — called from within the component render via
 * useMemo(() => buildStatusDropdownOptions(t), [t]) once the
 * useTranslation('audienceManagerAudienceInvite') consumer is mounted. */
const buildStatusDropdownOptions = (t: TFunction): { label: string; value: StatusFilter }[] => [
    { label: t('statusFilter.allStatus'), value: 'ALL' },
    { label: t('status.active'), value: 'ACTIVE' },
    { label: t('status.inactive'), value: 'INACTIVE' },
    { label: t('status.draft'), value: 'DRAFT' },
];

export const AudienceInvite = () => {
    const { t, i18n } = useTranslation('audienceManagerAudienceInvite');
    const { campaignType: term } = useLeadTerminology();
    const { t: tCampaignType } = useTranslation('audienceManagerCampaignTypeDropdown');
    const statusDropdownOptions = useMemo(() => buildStatusDropdownOptions(t), [t]);
    const [searchQuery, setSearchQuery] = useState('');
    const [appliedSearch, setAppliedSearch] = useState('');
    const [statusFilter, setStatusFilter] = useState<StatusFilter>('ALL');
    const [subOrgFilter, setSubOrgFilter] = useState<string>('ALL');
    const [typeFilters, setTypeFilters] = useState<string[]>([]);
    const [sessionFilters, setSessionFilters] = useState<string[]>([]);
    const [courseFilters, setCourseFilters] = useState<string[]>([]);
    const [departmentFilters, setDepartmentFilters] = useState<string[]>([]);
    const [view, setView] = useState<ListView>(readSavedView);
    const [isDialogOpen, setIsDialogOpen] = useState(false);
    const [campaignBeingEdited, setCampaignBeingEdited] = useState<CampaignItem | null>(null);
    const [qrDialogCampaign, setQrDialogCampaign] = useState<CampaignItem | null>(null);
    const { instituteDetails } = useInstituteDetailsStore();
    const navigate = useNavigate();

    const audienceTerm = getTerminology(OtherTerms.AudienceList, SystemTerms.AudienceList);
    const audienceTermPlural = getTerminologyPlural(
        OtherTerms.AudienceList,
        SystemTerms.AudienceList
    );

    const { page, handlePageChange } = usePaginationState({
        initialPage: 0,
        initialPageSize: PAGE_SIZE,
    });
    const pageSize = view === 'table' ? TABLE_PAGE_SIZE : PAGE_SIZE;

    // What each list is for: its session and the courses its leads asked about. Read only where
    // the institute has an intake; everywhere else the page shows no session or course at all.
    const { intakes } = useIntakes(instituteDetails?.id);
    const { scopes } = useListScopes(instituteDetails?.id, intakes);
    const { data: departments } = useDepartments(intakes.length > 0 ? instituteDetails?.id : undefined);
    const scopeChoices = useMemo(() => scopeOptions(scopes), [scopes]);
    const hasScope = scopes.size > 0;
    const sessionTerm = getTerminology(ContentTerms.Session, SystemTerms.Session);
    const courseTerm = getTerminology(ContentTerms.Course, SystemTerms.Course);
    const departmentChoices = useMemo(
        () => (hasScope ? (departments ?? []).filter((d) => d.course_ids.length > 0 || (departments ?? []).some((c) => c.parent_id === d.id)) : []),
        [departments, hasScope]
    );

    // Sub-orgs for the Sub-Org filter + per-card chip. {id = child-institute id (= audience.sub_org_id), name}.
    const { data: accessibleSubOrgs } = useQuery({
        queryKey: ['ACCESSIBLE_SUB_ORGS', instituteDetails?.id],
        queryFn: () => listAccessibleSubOrgs(instituteDetails?.id || ''),
        enabled: !!instituteDetails?.id,
        staleTime: 5 * 60 * 1000,
    });
    const subOrgNameById = useMemo(() => {
        const m = new Map<string, string>();
        (accessibleSubOrgs ?? []).forEach((so) => m.set(so.id, so.name));
        return m;
    }, [accessibleSubOrgs]);

    // Seed state from the URL on mount — refresh-safe deep linking.
    useEffect(() => {
        const params = new URLSearchParams(window.location.search);
        const q = params.get('q');
        const s = params.get('status');
        const p = params.get('page');
        if (q) {
            setSearchQuery(q);
            setAppliedSearch(q);
        }
        if (s && VALID_STATUS.includes(s)) setStatusFilter(s as StatusFilter);
        const so = params.get('subOrg');
        if (so) setSubOrgFilter(so);
        const ty = params.getAll('type').filter(Boolean);
        if (ty.length) setTypeFilters(ty);
        const pickAll = (key: string) => params.getAll(key).filter(Boolean);
        if (pickAll('session').length) setSessionFilters(pickAll('session'));
        if (pickAll('course').length) setCourseFilters(pickAll('course'));
        if (pickAll('department').length) setDepartmentFilters(pickAll('department'));
        const v = params.get('view');
        if (v === 'table' || v === 'cards') setView(v);
        if (p) {
            const n = parseInt(p, 10);
            if (!Number.isNaN(n) && n > 0) handlePageChange(n);
        }
        // intentionally only on mount
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, []);

    // Debounce search input (typing → applied → query key).
    useEffect(() => {
        const trimmed = searchQuery.trim();
        if (trimmed === appliedSearch) return;
        const timer = window.setTimeout(() => {
            setAppliedSearch(trimmed);
            handlePageChange(0);
        }, SEARCH_DEBOUNCE_MS);
        return () => window.clearTimeout(timer);
    }, [searchQuery, appliedSearch, handlePageChange]);

    // Sync state → URL (replaceState so the back button isn't polluted by typing).
    useEffect(() => {
        const params = new URLSearchParams(window.location.search);
        if (appliedSearch) params.set('q', appliedSearch);
        else params.delete('q');
        if (statusFilter !== 'ALL') params.set('status', statusFilter);
        else params.delete('status');
        if (subOrgFilter !== 'ALL') params.set('subOrg', subOrgFilter);
        else params.delete('subOrg');
        params.delete('type');
        typeFilters.forEach((type) => params.append('type', type));
        (
            [
                ['session', sessionFilters],
                ['course', courseFilters],
                ['department', departmentFilters],
            ] as const
        ).forEach(([key, values]) => {
            params.delete(key);
            values.forEach((value) => params.append(key, value));
        });
        if (view === 'table') params.set('view', 'table');
        else params.delete('view');
        if (page > 0) params.set('page', String(page));
        else params.delete('page');
        const qs = params.toString();
        const newUrl = `${window.location.pathname}${qs ? '?' + qs : ''}`;
        window.history.replaceState(null, '', newUrl);
    }, [appliedSearch, statusFilter, subOrgFilter, typeFilters, sessionFilters, courseFilters, departmentFilters, view, page]);

    const handleStatusChange = (value: StatusFilter) => {
        handlePageChange(0);
        setStatusFilter(value);
    };

    const handleSubOrgChange = (value: string) => {
        handlePageChange(0);
        setSubOrgFilter(value);
    };

    const handleTypeChange = (values: string[]) => {
        handlePageChange(0);
        setTypeFilters(values);
    };

    const pickScope = (set: (values: string[]) => void) => (values: string[]) => {
        handlePageChange(0);
        set(values);
    };

    const handleViewChange = (next: ListView) => {
        handlePageChange(0);
        setView(next);
        try {
            window.localStorage.setItem(VIEW_KEY, next);
        } catch {
            // Private mode: the choice lasts for this visit only.
        }
    };

    const handleClearFilters = () => {
        setSearchQuery('');
        setAppliedSearch('');
        setStatusFilter('ALL');
        setSubOrgFilter('ALL');
        setTypeFilters([]);
        setSessionFilters([]);
        setCourseFilters([]);
        setDepartmentFilters([]);
        handlePageChange(0);
    };

    const campaignsPayload = useMemo(
        () => ({
            institute_id: instituteDetails?.id || '',
            page: 0,
            size: SERVER_FETCH_SIZE,
            campaign_name: appliedSearch || undefined,
            status: statusFilter !== 'ALL' ? statusFilter : undefined,
            sub_org_id: subOrgFilter !== 'ALL' ? subOrgFilter : undefined,
            // Source (campaign type) is multi-select, which the list API can't
            // take, so it is applied client-side on the fetched page below.
            sort_by: 'created_at',
            sort_direction: 'DESC',
        }),
        [instituteDetails?.id, appliedSearch, statusFilter, subOrgFilter]
    );

    const { data: campaignsList, isLoading, isError } = useCampaignsList(campaignsPayload);

    // Type-filter options come from the unfiltered list so they don't vanish
    // once a filter narrows the page. Same query key as the page's default
    // load, so this is served from cache rather than a second request.
    const { data: allCampaignsList } = useCampaignsList({
        institute_id: instituteDetails?.id || '',
        page: 0,
        size: SERVER_FETCH_SIZE,
        sort_by: 'created_at',
        sort_direction: 'DESC',
    });
    const typeFilterOptions = useMemo(
        () =>
            buildCampaignTypeFilterOptions(buildDefaultCampaignTypeOptions(tCampaignType), [
                ...(allCampaignsList?.content ?? []).map((c) => c.campaign_type),
                ...typeFilters,
            ]),
        [tCampaignType, allCampaignsList?.content, typeFilters]
    );

    const filteredCampaigns = useMemo(() => {
        if (!campaignsList?.content) return [];
        // Exact, case-insensitive type match: "Google Ads" picks GOOGLE ADS
        // but not "GoogleAds Leads form", which is its own option. Inline rather
        // than filterByCampaignTypes: that helper reads camelCase `campaignType`,
        // this API returns snake_case `campaign_type`.
        const wantedTypes = new Set(typeFilters.map((type) => type.trim().toUpperCase()));
        const scopeFilter = {
            sessions: sessionFilters,
            courses: courseFilters,
            departments: departmentFilters,
        };
        return campaignsList.content.filter((c: CampaignItem) => {
            if (!matchesScope(scopes.get(idOf(c)), scopeFilter, departments ?? [])) return false;
            if (
                wantedTypes.size > 0 &&
                !wantedTypes.has(c.campaign_type?.trim().toUpperCase() ?? '')
            ) {
                return false;
            }
            const s = c.status?.trim().toUpperCase();
            return ['ACTIVE', 'INACTIVE', 'DRAFT'].includes(s);
        });
    }, [campaignsList?.content, typeFilters, scopes, sessionFilters, courseFilters, departmentFilters, departments]);

    const totalFilteredPages = useMemo(() => {
        if (!filteredCampaigns.length) return 1;
        return Math.max(1, Math.ceil(filteredCampaigns.length / pageSize));
    }, [filteredCampaigns.length, pageSize]);

    useEffect(() => {
        if (page > 0 && page >= totalFilteredPages) {
            handlePageChange(Math.max(totalFilteredPages - 1, 0));
        }
    }, [handlePageChange, page, totalFilteredPages]);

    const paginatedCampaigns = useMemo(() => {
        const startIndex = page * pageSize;
        return filteredCampaigns.slice(startIndex, startIndex + pageSize);
    }, [filteredCampaigns, page, pageSize]);

    const hasResults = paginatedCampaigns.length > 0;
    const hasActiveFilter =
        !!appliedSearch ||
        statusFilter !== 'ALL' ||
        subOrgFilter !== 'ALL' ||
        typeFilters.length > 0 ||
        sessionFilters.length > 0 ||
        courseFilters.length > 0 ||
        departmentFilters.length > 0;

    const statusLook = (status: string | undefined): { text: string; tone: StatusTone } => {
        const st = status?.trim().toUpperCase();
        if (st === 'ACTIVE') return { text: t('status.active'), tone: 'success' };
        if (st === 'DRAFT') return { text: t('status.draft'), tone: 'warning' };
        return { text: t('status.inactive'), tone: 'neutral' };
    };

    const openList = (campaign: CampaignItem) => {
        const campaignId = idOf(campaign);
        if (!campaignId) {
            toast.error(t('toast.missingCampaignId'));
            return;
        }
        navigate({
            to: '/audience-manager/list/campaign-users',
            search: {
                campaignId,
                campaignName: campaign.campaign_name,
                customFields: campaign.institute_custom_fields
                    ? JSON.stringify(campaign.institute_custom_fields)
                    : undefined,
                campaignType: campaign.campaign_type,
            },
            // Router's typed search doesn't model these dynamic params.
            // eslint-disable-next-line @typescript-eslint/no-explicit-any
        } as any);
    };

    return (
        <div className="flex w-full flex-col gap-6">
            {/* Heading */}
            <PageHeader title={isLoading
                            ? t('heading.titleLoading', { term: audienceTermPlural })
                            : t('heading.titleWithCount', {
                                  term: audienceTermPlural,
                                  count: filteredCampaigns.length,
                                  formattedCount:
                                      filteredCampaigns.length.toLocaleString(i18n.language),
                              })} description={t('heading.subtitle', { term: audienceTermPlural.toLowerCase() })} actions={<><Segmented
                                  asTabs
                                  label={t('view.label')}
                                  options={[
                                      { value: 'cards', label: t('view.cards'), icon: SquaresFour },
                                      { value: 'table', label: t('view.table'), icon: TableIcon },
                                  ]}
                                  value={view}
                                  onChange={handleViewChange}
                              />
                    <SettingsQuickAccessButton
                        settingsKey={SettingsTabs.LeadSettings}
                        label={t('settingsButton')}
                    />
                    <MyButton
                        buttonType="primary"
                        scale="medium"
                        onClick={() => {
                            setCampaignBeingEdited(null);
                            setIsDialogOpen(true);
                        }}
                    >
                        <Plus size={16} /> {t('addButton', { term: audienceTerm })}
                    </MyButton></>} />

            {/* Toolbar — search + status filter */}
            <div className="flex flex-col gap-2 sm:flex-row sm:flex-wrap sm:items-center">
                <SearchField
                    placeholder={t('toolbar.searchPlaceholder', { term: audienceTerm })}
                    value={searchQuery}
                    onChange={(e) => setSearchQuery(e.target.value)}
                    aria-label={t('toolbar.searchAriaLabel', { term: audienceTerm })}
                />
                {scopeChoices.sessions.length > 0 && (
                    <MultiSelectFilter
                        label={t('scope.all', { term: getTerminologyPlural(ContentTerms.Session, SystemTerms.Session) })}
                        options={scopeChoices.sessions.map((o) => ({ value: o.key, label: o.name }))}
                        selected={sessionFilters}
                        onChange={pickScope(setSessionFilters)}
                        placeholder={t('scope.search', { term: sessionTerm })}
                        widthClass="w-full sm:w-auto sm:max-w-52"
                        showSelectedLabel
                    />
                )}
                {scopeChoices.courses.length > 0 && (
                    <MultiSelectFilter
                        label={t('scope.all', { term: getTerminologyPlural(ContentTerms.Course, SystemTerms.Course) })}
                        options={scopeChoices.courses.map((o) => ({ value: o.key, label: o.name }))}
                        selected={courseFilters}
                        onChange={pickScope(setCourseFilters)}
                        placeholder={t('scope.search', { term: courseTerm })}
                        widthClass="w-full sm:w-auto sm:max-w-52"
                        showSelectedLabel
                    />
                )}
                {departmentChoices.length > 0 && (
                    <MultiSelectFilter
                        label={t('scope.allDepartments')}
                        options={departmentChoices.map((d) => ({ value: d.id, label: d.name }))}
                        selected={departmentFilters}
                        onChange={pickScope(setDepartmentFilters)}
                        placeholder={t('scope.searchDepartment')}
                        widthClass="w-full sm:w-auto sm:max-w-52"
                        showSelectedLabel
                    />
                )}
                <Select
                    value={statusFilter}
                    onValueChange={(v) => handleStatusChange(v as StatusFilter)}
                >
                    <SelectTrigger aria-label={t('statusFilter.placeholder')} className="h-9 w-full gap-2 sm:w-auto sm:max-w-52">
                        <SelectValue placeholder={t('statusFilter.placeholder')} />
                    </SelectTrigger>
                    <SelectContent>
                        {statusDropdownOptions.map((opt) => (
                            <SelectItem key={opt.value} value={opt.value}>
                                {opt.label}
                            </SelectItem>
                        ))}
                    </SelectContent>
                </Select>
                <MultiSelectFilter
                    label={t('typeFilter.allTypes', { term })}
                    options={typeFilterOptions}
                    selected={typeFilters}
                    onChange={handleTypeChange}
                    placeholder={t('toolbar.searchPlaceholder', { term })}
                    widthClass="w-full sm:w-auto sm:max-w-52"
                    showSelectedLabel
                />
                {((accessibleSubOrgs?.length ?? 0) > 0 || subOrgFilter !== 'ALL') && (
                    <Select value={subOrgFilter} onValueChange={handleSubOrgChange}>
                        <SelectTrigger aria-label={t('toolbar.subOrgPlaceholder')} className="h-9 w-full gap-2 sm:w-auto sm:max-w-52">
                            <SelectValue placeholder={t('toolbar.subOrgPlaceholder')} />
                        </SelectTrigger>
                        <SelectContent>
                            <SelectItem value="ALL">{t('toolbar.allSubOrgs')}</SelectItem>
                            {(accessibleSubOrgs ?? []).map((so) => (
                                <SelectItem key={so.id} value={so.id}>
                                    {so.name}
                                </SelectItem>
                            ))}
                        </SelectContent>
                    </Select>
                )}
                {hasActiveFilter && (
                    <MyButton buttonType="text" scale="medium" onClick={handleClearFilters}>
                        {t('emptyState.clearFilters')}
                    </MyButton>
                )}
            </div>

            {/* Content */}
            {isError ? (
                <ErrorState
                    title={t('errorState.title', { term: audienceTermPlural.toLowerCase() })}
                    message={t('errorState.subtitle')}
                />
            ) : isLoading ? (
                <SkeletonCards />
            ) : !hasResults ? (
                <EmptyState
                    title={hasActiveFilter
                        ? t('emptyState.noMatches', { term: audienceTermPlural.toLowerCase() })
                        : t('emptyState.noneYet', { term: audienceTermPlural.toLowerCase() })}
                    action={hasActiveFilter ? (
                        <MyButton
                            buttonType="secondary"
                            scale="medium"
                            onClick={handleClearFilters}
                        >
                            {t('emptyState.clearFilters')}
                        </MyButton>
                    ) : (
                        <MyButton
                            buttonType="secondary"
                            scale="medium"
                            onClick={() => {
                                setCampaignBeingEdited(null);
                                setIsDialogOpen(true);
                            }}
                        >
                            <Plus size={16} />
                            {t('emptyState.createFirst', { term: audienceTerm.toLowerCase() })}
                        </MyButton>
                    )}
                />
            ) : view === 'table' ? (
                <div className="flex flex-col gap-6">
                    <LeadListsTable
                        lists={filteredCampaigns}
                        page={page}
                        pageSize={pageSize}
                        scopes={scopes}
                        showScope={hasScope}
                        pickedCourses={courseFilters}
                        sessionLabel={sessionTerm}
                        courseLabel={getTerminologyPlural(ContentTerms.Course, SystemTerms.Course)}
                        typeLabel={(list) => campaignTypeLabel(list.campaign_type, typeFilterOptions)}
                        statusLabel={statusLook}
                        onOpen={openList}
                        onEdit={(selectedCampaign) => {
                            setCampaignBeingEdited(selectedCampaign);
                            setIsDialogOpen(true);
                        }}
                    />
                    <LeadPagination
                        currentPage={page}
                        totalPages={totalFilteredPages}
                        onPageChange={handlePageChange}
                    />
                </div>
            ) : (
                <div className="flex flex-col gap-6">
                    <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
                        {paginatedCampaigns.map((campaign: CampaignItem, index: number) => (
                            <LeadListCard
                                key={idOf(campaign) || index}
                                list={campaign}
                                status={statusLook(campaign.status)}
                                scope={scopes.get(idOf(campaign))}
                                pickedCourses={courseFilters}
                                typeLabel={campaignTypeLabel(
                                    campaign.campaign_type,
                                    typeFilterOptions
                                )}
                                subOrgName={
                                    campaign.sub_org_id
                                        ? subOrgNameById.get(campaign.sub_org_id) ||
                                          t('toolbar.subOrgFallback')
                                        : undefined
                                }
                                term={audienceTerm.toLowerCase()}
                                onOpen={openList}
                                onEdit={(selectedCampaign) => {
                                    setCampaignBeingEdited(selectedCampaign);
                                    setIsDialogOpen(true);
                                }}
                                onShowQr={setQrDialogCampaign}
                            />
                        ))}
                    </div>
                    <LeadPagination
                        currentPage={page}
                        totalPages={totalFilteredPages}
                        onPageChange={handlePageChange}
                    />
                </div>
            )}

            <CreateCampaignDialog
                isOpen={isDialogOpen}
                onClose={() => {
                    setIsDialogOpen(false);
                    setCampaignBeingEdited(null);
                }}
                campaign={campaignBeingEdited}
            />
            {qrDialogCampaign && (
                <ShareQrDialog
                    isOpen={!!qrDialogCampaign}
                    onClose={() => setQrDialogCampaign(null)}
                    campaign={qrDialogCampaign}
                />
            )}
        </div>
    );
};

/** Placeholder for the card grid while data loads: the same shape as the card. */
function SkeletonCards() {
    return (
        <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
            {[0, 1, 2, 3].map((i) => (
                <div key={i} className="space-y-4 rounded-xl border border-neutral-200 bg-card p-5">
                    <div className="space-y-2">
                        <Skeleton className="h-5 w-3/5" />
                        <Skeleton className="h-4 w-4/5" />
                    </div>
                    <Skeleton className="h-11 w-full" />
                    <Skeleton className="h-4 w-2/3" />
                </div>
            ))}
        </div>
    );
}
