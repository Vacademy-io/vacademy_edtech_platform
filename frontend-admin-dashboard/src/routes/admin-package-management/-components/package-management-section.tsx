import { useEffect, useState, useRef } from 'react';
import { useTranslation } from 'react-i18next';
import { useNavigate } from '@tanstack/react-router';
import { PackageStatusCounts } from './PackageStatusCounts';
import { MyButton } from '@/components/design-system/button';
import { PageHeader } from '@/components/design-system/page-header';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { MyTable } from '@/components/design-system/table';
import { MyPagination } from '@/components/design-system/pagination';
import { DashboardLoader, ErrorBoundary } from '@/components/core/dashboard-loader';
import { SmartErrorPage } from '@/components/core/SmartErrorPage';
import { SidebarProvider } from '@/components/ui/sidebar';
import { useIsMobile } from '@/hooks/use-mobile';
import { Rows, SealPercent } from '@phosphor-icons/react';
import { getTerminology, getTerminologyPlural } from '@/components/common/layout-container/sidebar/utils';
import { ContentTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { usePackageFilters } from '../-hooks/usePackageFilters';
import { usePackageTable, useBatchesSummary } from '../-hooks/usePackageTable';
import { PackageFilters } from './package-filters';
import { getPackageTableColumns, PACKAGE_TABLE_COLUMN_WIDTHS } from './package-table';
import { PackageSessionSidebar } from './package-session-sidebar';
import { PackageSessionDTO } from '../-types/package-types';
import { EmptyState } from '@/components/design-system/empty-state';

export function PackageManagementSection() {
    const { t } = useTranslation('adminPackageManagement');
    const navigate = useNavigate();
    const { setNavHeading } = useNavHeadingStore();
    const isMobile = useIsMobile();
    const [isSidebarOpen, setIsSidebarOpen] = useState(false);
    const [selectedPackage, setSelectedPackage] = useState<{ id: string; name: string } | null>(
        null
    );
    const tableRef = useRef<HTMLDivElement>(null);

    useEffect(() => {
        setNavHeading(
            t('title', { package: getTerminology(ContentTerms.Package, SystemTerms.Package) })
        );
    }, [setNavHeading, t]);

    useEffect(() => {
        // On mobile the sidebar renders as a Sheet in a portal — outside `tableRef`.
        // The Sheet handles its own backdrop dismiss, and running this handler
        // would close it immediately on any tap inside the sheet.
        if (isMobile) return;
        const handleClickOutside = (event: MouseEvent) => {
            if (
                tableRef.current &&
                !tableRef.current.contains(event.target as Node) &&
                isSidebarOpen
            ) {
                setIsSidebarOpen(false);
            }
        };

        document.addEventListener('mousedown', handleClickOutside);
        return () => {
            document.removeEventListener('mousedown', handleClickOutside);
        };
    }, [isSidebarOpen, isMobile]);

    const {
        columnFilters,
        appliedFilters,
        clearFilters,
        searchInput,
        searchFilter,
        page,
        getActiveFiltersState,
        handleFilterChange,
        handleFilterClick,
        handleClearFilters,
        handleSearchInputChange,
        handleSearchEnter,
        handleClearSearch,
        handlePageChange,
        handleSort,
    } = usePackageFilters();

    const { packageData, isLoading, error } = usePackageTable(appliedFilters);
    const { summaryData, isLoading: summaryLoading } = useBatchesSummary(appliedFilters.statuses);

    const handlePackageClick = (packageInfo: { id: string; name: string }) => {
        setSelectedPackage(packageInfo);
        setIsSidebarOpen(true);
    };

    const columns = getPackageTableColumns({ onPackageClick: handlePackageClick, t });
    const packageTerm = getTerminology(ContentTerms.Package, SystemTerms.Package);
    const packagesTerm = getTerminologyPlural(ContentTerms.Package, SystemTerms.Package);

    if (error) return <SmartErrorPage />;

    const nothingFound = (
        <EmptyState
            compact
            title={t('empty.title', { packages: packagesTerm })}
            description={t('empty.text', { packages: packagesTerm.toLowerCase() })}
            action={
                <MyButton buttonType="secondary" scale="medium" onClick={handleClearFilters}>
                    {t('empty.clear')}
                </MyButton>
            }
        />
    );

    return (
        <ErrorBoundary>
            <section className="animate-fadeIn flex max-w-full flex-col gap-4 overflow-visible">
                <PageHeader
                    title={t('title', { package: packageTerm })}
                    description={t('subtitle', {
                        packages: packagesTerm.toLocaleLowerCase(),
                        batch: getTerminology(
                            ContentTerms.Batch,
                            SystemTerms.Batch
                        ).toLocaleLowerCase(),
                    })}
                    actions={
                        <>
                            <MyButton
                                buttonType="secondary"
                                scale="medium"
                                onClick={() => navigate({ to: '/admin-package-management/offers' })}
                            >
                                <SealPercent size={16} />
                                {t('actions.offers')}
                            </MyButton>
                            <MyButton
                                buttonType="primary"
                                scale="medium"
                                onClick={() =>
                                    navigate({ to: '/admin-package-management/bulk-create' })
                                }
                            >
                                <Rows size={16} />
                                {t('actions.bulkCreate')}
                            </MyButton>
                        </>
                    }
                />
                <PackageStatusCounts activeStatuses={appliedFilters.statuses} />
                <div className="flex flex-col gap-3">
                    <PackageFilters
                        summaryData={summaryData}
                        searchInput={searchInput}
                        searchFilter={searchFilter}
                        columnFilters={columnFilters}
                        clearFilters={clearFilters}
                        appliedFilters={appliedFilters}
                        totalElements={packageData?.total_elements || 0}
                        getActiveFiltersState={getActiveFiltersState}
                        onSearchChange={handleSearchInputChange}
                        onSearchEnter={handleSearchEnter}
                        onClearSearch={handleClearSearch}
                        onFilterChange={handleFilterChange}
                        onFilterClick={handleFilterClick}
                        onClearFilters={handleClearFilters}
                        onSort={handleSort}
                    />

                    {isLoading || summaryLoading ? (
                        <DashboardLoader />
                    ) : !packageData || packageData.content.length === 0 ? (
                        nothingFound
                    ) : (
                        <div className="animate-slideInRight flex flex-col gap-2">
                            <div>
                                <div className="max-w-full" ref={tableRef}>
                                    <SidebarProvider
                                        style={{ ['--sidebar-width' as string]: '450px' }}
                                        defaultOpen={false}
                                        open={isSidebarOpen}
                                        onOpenChange={setIsSidebarOpen}
                                    >
                                        <MyTable<PackageSessionDTO>
                                            data={{
                                                content: packageData.content,
                                                total_pages: packageData.total_pages,
                                                page_no: packageData.page_number,
                                                page_size: packageData.page_size,
                                                total_elements: packageData.total_elements,
                                                last: packageData.last,
                                            }}
                                            columns={columns}
                                            isLoading={isLoading}
                                            error={error}
                                            columnWidths={PACKAGE_TABLE_COLUMN_WIDTHS}
                                            currentPage={page}
                                        />
                                        <PackageSessionSidebar selectedPackage={selectedPackage} />
                                    </SidebarProvider>
                                </div>
                            </div>

                            <div className="flex flex-col justify-between gap-2 px-1 lg:flex-row lg:items-center">
                                <div className="text-body tabular-nums text-neutral-600">
                                    {t('showing', {
                                        from: packageData.page_size * packageData.page_number + 1,
                                        to: Math.min(
                                            packageData.page_size * (packageData.page_number + 1),
                                            packageData.total_elements
                                        ),
                                        total: packageData.total_elements,
                                        packages: getTerminologyPlural(
                                            ContentTerms.Batch,
                                            SystemTerms.Batch
                                        ).toLowerCase(),
                                    })}
                                </div>
                                <div className="flex justify-center lg:justify-end">
                                    <MyPagination
                                        currentPage={page}
                                        totalPages={packageData.total_pages}
                                        onPageChange={handlePageChange}
                                    />
                                </div>
                            </div>
                        </div>
                    )}
                </div>
            </section>
        </ErrorBoundary>
    );
}
