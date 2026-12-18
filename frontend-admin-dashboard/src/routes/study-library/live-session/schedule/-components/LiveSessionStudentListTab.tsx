import { useEffect, useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useInstituteQuery } from '@/services/student-list-section/getInstituteDetails';
import { GetFilterData } from '@/routes/manage-students/students-list/-constants/all-filters';
import { MyTable, TableData } from '@/components/design-system/table';
import { MyPagination } from '@/components/design-system/pagination';
import { useStudentFilters } from '@/routes/manage-students/students-list/-hooks/useStudentFilters';
import {
    useLearnerLocationFilters,
    withLocationFiltersAfterGender,
} from '@/routes/manage-students/students-list/-hooks/useLearnerLocationFilters';
import { getActiveRoleDisplaySettingsKey } from '@/lib/auth/instituteUtils';
import { getDisplaySettingsFromCache } from '@/services/display-settings';
import { getInstituteId } from '@/constants/helper';
import { useStudentTable } from '@/routes/manage-students/students-list/-hooks/useStudentTable';
import { StudentTable } from '@/types/student-table-types';
import { myColumns } from '@/components/design-system/utils/constants/table-column-data';
import {
    STUDENT_LIST_ASSESSMENT_COLUMN_WIDTHS,
    STUDENT_LIST_COLUMN_WIDTHS,
} from '@/components/design-system/utils/constants/table-layout';
import { OnChangeFn, RowSelectionState } from '@tanstack/react-table';
import { useSuspenseQuery } from '@tanstack/react-query';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import { SmartErrorPage } from '@/components/core/SmartErrorPage';
import { StudentListHeader } from '@/routes/manage-students/students-list/-components/students-list/student-list-section/student-list-header';
import { StudentFilters } from '@/routes/manage-students/students-list/-components/students-list/student-list-section/student-filters';
import { BulkActions } from '@/routes/manage-students/students-list/-components/students-list/bulk-actions';
import { buildAssessmentColumns } from '@/routes/assessment/create-assessment/$assessmentId/$examtype/-components/assessment-columns';
import { UseFormReturn } from 'react-hook-form';
import { z } from 'zod';
import { addParticipantsSchema } from '../-schema/schema';
import { FilterConfig } from '@/routes/manage-students/students-list/-types/students-list-types';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { MyButton } from '@/components/design-system/button';
import { reportApiError } from '@/lib/report-api-error';

type FormData = z.infer<typeof addParticipantsSchema>;

export const getCurrentSession = (): string => {
    const currentDate = new Date();
    const currentYear = currentDate.getFullYear();
    return `${currentYear}-${currentYear + 1}`;
};

export const LiveSessionStudentListTab = ({ form }: { form: UseFormReturn<FormData> }) => {
    const { t } = useTranslation('assessmentColumns');
    const { t: tBulk, i18n } = useTranslation('manageStudentsBulkActionsTopLevel');
    const assessmentColumns = useMemo(() => buildAssessmentColumns(t), [t]);
    const instituteId = getInstituteId();
    const { isError, isLoading } = useSuspenseQuery(useInstituteQuery());
    const { instituteDetails } = useInstituteDetailsStore();
    const sessions =
        instituteDetails?.sessions?.map((session) => ({
            id: session.id,
            name: session.session_name,
        })) || [];
    const { t: tAllFilters } = useTranslation('manageStudentsAllFilters');
    const [isAssessment] = useState(true);
    const { setValue } = form;

    const {
        columnFilters,
        appliedFilters,
        clearFilters,
        searchInput,
        searchFilter,
        currentSession,
        getActiveFiltersState,
        handleFilterChange,
        handleFilterClick,
        handleClearFilters,
        handleSearchInputChange,
        handleSearchEnter,
        handleClearSearch,
        setAppliedFilters,
        handleSessionChange,
        sessionList,
        setColumnFilters,
    } = useStudentFilters();

    // City / Region chips, the same ones (and the same "Manage filters" switches) as the
    // Learner List page. A role whose City / Region column is hidden there gets no chip here.
    const roleHiddenColumns = useMemo(() => {
        const cached = getDisplaySettingsFromCache(getActiveRoleDisplaySettingsKey());
        return new Set(cached?.learnerListColumns?.hiddenColumns ?? []);
    }, []);
    const locationFilters = useLearnerLocationFilters({
        instituteId,
        appliedFilters,
        setColumnFilters,
        setAppliedFilters,
    }).filter((f) => !roleHiddenColumns.has(f.id === 'cities' ? 'city' : 'region'));
    const filters: FilterConfig[] = withLocationFiltersAfterGender(
        GetFilterData(tAllFilters, instituteDetails, getCurrentSession()),
        locationFilters
    );

    const {
        studentTableData,
        isLoading: loadingData,
        error: loadingError,
        page,
        handleSort,
        handlePageChange,
        totalElements,
        fetchAllMatching,
    } = useStudentTable(appliedFilters, setAppliedFilters);

    const studentTableFilteredData = isAssessment
        ? {
              ...studentTableData,
              content:
                  studentTableData?.content
                      ?.filter((item) => item.status === 'ACTIVE') // Filter for "ACTIVE" status
                      .map((item) => ({
                          id: item.id,
                          user_id: item.user_id,
                          full_name: item.full_name,
                          package_session_id: item.package_session_id,
                          institute_enrollment_id: item.institute_enrollment_id,
                          linked_institute_name: item.linked_institute_name,
                          gender: item.gender,
                          mobile_number: item.mobile_number,
                          email: item.email,
                          city: item.city,
                          state: item.region,
                      })) || [],
          }
        : studentTableData;

    // Everyone ticked so far (user ids), so picks survive paging, searching and filtering.
    // Starts from the form: this tab unmounts when the admin switches to Batch and back.
    const [selectedIds, setSelectedIds] = useState<string[]>(
        () => form.getValues('selectedLearners') ?? []
    );
    const selectedIdSet = useMemo(() => new Set(selectedIds), [selectedIds]);
    const [isSelectingAll, setIsSelectingAll] = useState(false);
    const [selectAllProgress, setSelectAllProgress] = useState<{
        loaded: number;
        total: number;
    } | null>(null);
    // What the last "Select all" picked, and under which filters, so the button can tell
    // "everyone matching is picked" apart from "some are picked".
    const [lastSelectAll, setLastSelectAll] = useState<{ key: string; ids: string[] } | null>(null);
    const filtersKey = JSON.stringify(appliedFilters);

    const handleRowSelectionChange: OnChangeFn<RowSelectionState> = (updaterOrValue) => {
        const currentPageData = studentTableFilteredData?.content || [];
        const next =
            typeof updaterOrValue === 'function'
                ? updaterOrValue(mapSelectionsToRowIndices())
                : updaterOrValue;

        // Only the rows on screen change; everyone picked elsewhere stays picked.
        setSelectedIds((prev) => {
            const ids = new Set(prev);
            currentPageData.forEach((student, index) => {
                if (!student.user_id) return;
                if (next[index]) ids.add(student.user_id);
                else ids.delete(student.user_id);
            });
            return [...ids];
        });
    };

    const handleResetSelections = () => {
        setSelectedIds([]);
        setLastSelectAll(null);
    };

    const mapSelectionsToRowIndices = (): RowSelectionState => {
        const currentPageData = studentTableFilteredData?.content || [];
        const indexBasedSelections: RowSelectionState = {};
        currentPageData.forEach((student, index) => {
            if (student.user_id && selectedIdSet.has(student.user_id)) {
                indexBasedSelections[index] = true;
            }
        });
        return indexBasedSelections;
    };

    const totalSelectedCount = selectedIds.length;

    // "Select all": every active learner matching the filters on screen, not just this page.
    // Added to whoever is already picked, so nothing picked earlier is lost.
    const handleSelectAll = async () => {
        setIsSelectingAll(true);
        setSelectAllProgress({ loaded: 0, total: totalElements });
        try {
            const rows = await fetchAllMatching((loaded, total) =>
                setSelectAllProgress({ loaded, total })
            );
            const matching = [
                ...new Set(
                    rows
                        .filter((row) => row.status === 'ACTIVE' && row.user_id)
                        .map((row) => row.user_id)
                ),
            ];
            setSelectedIds((prev) => [...new Set([...prev, ...matching])]);
            setLastSelectAll({ key: filtersKey, ids: matching });
        } catch (error) {
            reportApiError(error, {
                feature: 'live-session-students-select-all',
                fallbackMessage: tBulk('selectAllError'),
            });
        } finally {
            setIsSelectingAll(false);
            setSelectAllProgress(null);
        }
    };

    const everyoneMatchingSelected =
        lastSelectAll !== null &&
        lastSelectAll.key === filtersKey &&
        lastSelectAll.ids.every((id) => selectedIdSet.has(id));

    // Hand the picked learners to the live session form.
    useEffect(() => {
        setValue('selectedLearners', selectedIds);
    }, [selectedIds, setValue]);

    if (isLoading) return <DashboardLoader />;
    if (isError) return <SmartErrorPage />;

    return (
        <section className="flex max-w-full flex-col gap-8 overflow-visible">
            <div className="flex flex-col gap-5">
                {!isAssessment && <StudentListHeader />}
                <StudentFilters
                    currentSession={currentSession} // Now this will work
                    sessions={sessions}
                    filters={filters}
                    searchInput={searchInput}
                    searchFilter={searchFilter}
                    columnFilters={columnFilters}
                    clearFilters={clearFilters}
                    getActiveFiltersState={getActiveFiltersState}
                    onSessionChange={handleSessionChange}
                    onSearchChange={handleSearchInputChange}
                    onSearchEnter={handleSearchEnter}
                    onClearSearch={handleClearSearch}
                    onFilterChange={handleFilterChange}
                    onFilterClick={handleFilterClick}
                    onClearFilters={handleClearFilters}
                    appliedFilters={appliedFilters}
                    page={page}
                    pageSize={10}
                    isAssessment={isAssessment}
                    sessionList={sessionList}
                />
                {totalElements > 0 && (
                    <div className="flex items-center gap-3">
                        {everyoneMatchingSelected ? (
                            <span className="text-caption text-neutral-500">
                                {tBulk('allSelected', {
                                    count: lastSelectAll?.ids.length.toLocaleString(i18n.language),
                                })}
                            </span>
                        ) : (
                            <MyButton
                                type="button"
                                buttonType="secondary"
                                scale="medium"
                                disable={isSelectingAll}
                                onClick={handleSelectAll}
                            >
                                {isSelectingAll
                                    ? selectAllProgress && selectAllProgress.loaded > 0
                                        ? tBulk('selectingProgress', {
                                              loaded: selectAllProgress.loaded.toLocaleString(
                                                  i18n.language
                                              ),
                                              total: selectAllProgress.total.toLocaleString(
                                                  i18n.language
                                              ),
                                          })
                                        : tBulk('selecting')
                                    : tBulk('selectAllMatching', {
                                          count: totalElements.toLocaleString(i18n.language),
                                      })}
                            </MyButton>
                        )}
                    </div>
                )}
                <div className="max-w-full">
                    <MyTable<StudentTable>
                        data={studentTableFilteredData as TableData<StudentTable>}
                        columns={isAssessment ? assessmentColumns : myColumns}
                        isLoading={loadingData}
                        error={loadingError}
                        onSort={handleSort}
                        columnWidths={
                            isAssessment
                                ? STUDENT_LIST_ASSESSMENT_COLUMN_WIDTHS
                                : STUDENT_LIST_COLUMN_WIDTHS
                        }
                        rowSelection={mapSelectionsToRowIndices()}
                        onRowSelectionChange={handleRowSelectionChange}
                        currentPage={page}
                    />
                </div>
                <div className="flex">
                    <BulkActions
                        selectedCount={totalSelectedCount}
                        selectedStudentIds={selectedIds}
                        selectedStudents={[]}
                        onReset={handleResetSelections}
                        isAssessment={isAssessment}
                    />
                    <MyPagination
                        currentPage={page}
                        totalPages={studentTableData?.total_pages || 1}
                        onPageChange={handlePageChange}
                    />
                </div>
            </div>
        </section>
    );
};
