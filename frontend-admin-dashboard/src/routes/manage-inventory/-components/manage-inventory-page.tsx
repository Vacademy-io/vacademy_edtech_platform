import { useState, useMemo } from 'react';
import { SquaresFour, List, ArrowsClockwise } from '@phosphor-icons/react';
import { InventoryTableView } from './inventory-table-view';
import { InventoryCardView } from './inventory-card-view';
import { InventoryFilters as InventoryFiltersComponent } from './inventory-filters';
import { InventoryStatsCards } from './inventory-stats-cards';
import {
    usePaginatedBatches,
    useBatchInventoryAvailability,
    useBatchesSummary,
} from '../-hooks/use-inventory-data';
import { InventoryFilters, ViewMode, PackageSessionInventory } from '../-types/inventory-types';
import { getTerminology, getTerminologyPlural } from '@/components/common/layout-container/sidebar/utils';
import { ContentTerms, OtherTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { EmptyState } from '@/components/design-system/empty-state';
import { PageHeader } from '@/components/design-system/page-header';
import { Segmented } from '@/components/design-system/segmented';
import { MyButton } from '@/components/design-system/button';
import { Skeleton } from '@/components/ui/skeleton';
import { cn } from '@/lib/utils';

const PAGE_SIZE = 20;

const ManageInventoryPage = () => {
    const [viewMode, setViewMode] = useState<ViewMode>('table');
    const [filters, setFilters] = useState<InventoryFilters>({});
    const [page, setPage] = useState(0);

    // Fetch paginated batches with server-side filtering
    const {
        data: batchesResponse,
        isLoading: isLoadingBatches,
        refetch: refetchBatches,
    } = usePaginatedBatches(filters, page, PAGE_SIZE);

    const batches = batchesResponse?.content ?? [];

    // Extract IDs for current page to fetch inventory
    const currentPageIds = useMemo(() => batches.map((b) => b.id), [batches]);

    // Fetch inventory for current page items only (1 API call)
    const {
        data: inventoryMap,
        isLoading: isLoadingInventory,
        refetch: refetchInventory,
    } = useBatchInventoryAvailability(currentPageIds);

    // Fetch summary for filter dropdowns
    const { data: summary } = useBatchesSummary();

    // Transform batches + inventory into display items
    const inventoryItems: PackageSessionInventory[] = useMemo(() => {
        return batches.map((batch) => {
            const inventory = inventoryMap?.[batch.id];
            return {
                id: batch.id,
                packageName: batch.package_dto.package_name,
                levelName: batch.level.level_name,
                sessionName: batch.session.session_name,
                status: batch.status,
                startTime: batch.start_time,
                maxSeats: inventory?.maxSeats ?? undefined,
                availableSlots: inventory?.availableSlots ?? undefined,
                isUnlimited: inventory?.isUnlimited ?? undefined,
                heldSlots: inventory?.heldSlots ?? undefined,
                isLoadingInventory: isLoadingInventory,
            };
        });
    }, [batches, inventoryMap, isLoadingInventory]);

    // Filter options from summary endpoint
    const filterOptions = useMemo(() => {
        if (!summary) return { courses: [], levels: [], sessions: [] };
        return {
            courses: summary.packages.map((p) => ({ id: p.id, name: p.name })),
            levels: summary.levels.map((l) => ({ id: l.id, name: l.name })),
            sessions: summary.sessions.map((s) => ({ id: s.id, name: s.name })),
        };
    }, [summary]);

    const handleFiltersChange = (newFilters: InventoryFilters) => {
        setFilters(newFilters);
        setPage(0); // Reset to first page on filter change
    };

    const handleRefresh = () => {
        refetchBatches();
        refetchInventory();
    };

    return (
        <div className="space-y-4 lg:space-y-6">
            {/* Header */}
            <PageHeader title={`Manage ${getTerminology(OtherTerms.Inventory, SystemTerms.Inventory)}`} description={`Manage seats and capacity for your ${getTerminologyPlural(ContentTerms.Package, SystemTerms.Package).toLowerCase()} ${getTerminologyPlural(ContentTerms.Batch, SystemTerms.Batch).toLowerCase()}`} actions={
                    <>
                        <Segmented
                            label="View"
                            value={viewMode}
                            onChange={setViewMode}
                            options={[
                                { value: 'table', label: 'Table', icon: List },
                                { value: 'card', label: 'Cards', icon: SquaresFour },
                            ]}
                        />
                        <MyButton
                            buttonType="secondary"
                            scale="medium"
                            onClick={handleRefresh}
                            disable={isLoadingBatches || isLoadingInventory}
                        >
                            <ArrowsClockwise
                                size={16}
                                className={cn(
                                    (isLoadingBatches || isLoadingInventory) && 'animate-spin'
                                )}
                            />
                            Refresh
                        </MyButton>
                    </>
                }
            />

            {/* Stats Cards */}
            <InventoryStatsCards />

            {/* Filters */}
            <InventoryFiltersComponent
                filters={filters}
                onFiltersChange={handleFiltersChange}
                filterOptions={filterOptions}
            />

            {/* Content */}
            {isLoadingBatches && batches.length === 0 ? (
                <Skeleton className="h-96 rounded-xl" />
            ) : batches.length === 0 ? (
                <EmptyState
                    title={`No ${getTerminologyPlural(ContentTerms.Batch, SystemTerms.Batch).toLowerCase()} found`}
                    description={
                        filters.levelId || filters.sessionId || filters.search
                            ? 'Nothing matches these filters.'
                            : `Add ${getTerminologyPlural(ContentTerms.Batch, SystemTerms.Batch).toLowerCase()} first, then set their seats here.`
                    }
                />
            ) : viewMode === 'table' ? (
                <InventoryTableView
                    items={inventoryItems}
                    isLoading={isLoadingInventory}
                    page={page}
                    totalPages={batchesResponse?.total_pages ?? 0}
                    totalElements={batchesResponse?.total_elements ?? 0}
                    onPageChange={setPage}
                />
            ) : (
                <InventoryCardView items={inventoryItems} isLoading={isLoadingInventory} />
            )}
        </div>
    );
};

export default ManageInventoryPage;
