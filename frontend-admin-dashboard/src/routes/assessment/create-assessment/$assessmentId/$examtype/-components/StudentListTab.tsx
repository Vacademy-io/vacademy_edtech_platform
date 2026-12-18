import { useEffect, useMemo, useRef, useState } from 'react';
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
import { buildAssessmentColumns } from './assessment-columns';
import { UseFormReturn } from 'react-hook-form';
import { z } from 'zod';
import testAccessSchema from '../-utils/add-participants-schema';
import { useTestAccessStore } from '../-utils/zustand-global-states/step3-adding-participants';
import { useParams } from '@tanstack/react-router';
import { Step3ParticipantsListIndiviudalStudentInterface } from '@/types/assessments/student-questionwise-status';
import { getInstituteId } from '@/constants/helper';
import { handleGetIndividualStudentList } from '@/routes/assessment/assessment-list/assessment-details/$assessmentId/$examType/$assesssmentType/$assessmentTab/-services/assessment-details-services';
import { FilterConfig } from '@/routes/manage-students/students-list/-types/students-list-types';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { MyButton } from '@/components/design-system/button';
import { reportApiError } from '@/lib/report-api-error';

type TestAccessFormType = z.infer<typeof testAccessSchema>;
type PickedStudent = NonNullable<
    NonNullable<TestAccessFormType['select_individually']>['student_details']
>[number];

const toPickedStudent = (student: StudentTable): PickedStudent => ({
    username: student.username || '',
    user_id: student.user_id,
    email: student.email,
    full_name: student.full_name,
    mobile_number: student.mobile_number || '',
    guardian_email: student.parents_email || '',
    guardian_mobile_number: student.parents_mobile_number || '',
    file_id: '',
    reattempt_count: 0,
});

export const getCurrentSession = (): string => {
    const currentDate = new Date();
    const currentYear = currentDate.getFullYear();
    return `${currentYear}-${currentYear + 1}`;
};

/**
 * The student picker: filters, table and checkboxes. The assessment wizard passes `form`.
 * Another screen (the survey builder) passes `selection` instead: the chosen user ids are then
 * held by the caller and survive paging, searching and filtering.
 */
export const StudentListTab = ({
    form,
    selection,
}: {
    form?: UseFormReturn<TestAccessFormType>;
    selection?: { ids: string[]; onChange: (ids: string[]) => void };
}) => {
    const { t } = useTranslation('assessmentColumns');
    const { t: tBulk, i18n } = useTranslation('manageStudentsBulkActionsTopLevel');
    const assessmentColumns = useMemo(() => buildAssessmentColumns(t), [t]);
    const { assessmentId = '' } = useParams({ strict: false }) as { assessmentId?: string };
    const storeDataStep3 = useTestAccessStore((state) => state);
    const instituteId = getInstituteId();
    const { data: studentList } = useSuspenseQuery(
        selection
            ? { queryKey: ['student-picker-none'], queryFn: async () => [] }
            : handleGetIndividualStudentList({ instituteId, assessmentId })
    );
    const preExistingStudentIds = useMemo(() => {
        if (selection) return [];
        if (assessmentId !== 'defaultId')
            return studentList
                .filter(
                    (user: Step3ParticipantsListIndiviudalStudentInterface) =>
                        user.source === 'ADMIN_PRE_REGISTRATION'
                )
                .map((user: Step3ParticipantsListIndiviudalStudentInterface) => user.userId);
        return (storeDataStep3.select_individually?.student_details || []).map(
            (student) => student.user_id
        );
    }, [assessmentId, studentList, storeDataStep3.select_individually?.student_details]);

    const { isError, isLoading } = useSuspenseQuery(useInstituteQuery());
    const { instituteDetails } = useInstituteDetailsStore();
    const sessions =
        instituteDetails?.sessions?.map((session) => ({
            id: session.id,
            name: session.session_name,
        })) || [];
    const { t: tAllFilters } = useTranslation('manageStudentsAllFilters');
    const [isAssessment] = useState(true);
    const setValue = form?.setValue;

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

    const studentTableFilteredData = useMemo(() => {
        return isAssessment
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
    }, [isAssessment, studentTableData]);

    // Everyone ticked so far, by user id, so picks survive paging, searching and filtering.
    // Starts from what the form already holds: the Individually tab unmounts when the admin
    // switches to Batch, and coming back must not drop everyone picked on other pages.
    const [selectedById, setSelectedById] = useState<Record<string, PickedStudent>>(() =>
        Object.fromEntries(
            (form?.getValues('select_individually.student_details') ?? []).map((student) => [
                student.user_id,
                student,
            ])
        )
    );
    const [isSelectingAll, setIsSelectingAll] = useState(false);
    const [selectAllProgress, setSelectAllProgress] = useState<{
        loaded: number;
        total: number;
    } | null>(null);
    // What the last "Select all" picked, and under which filters, so the button can tell
    // "everyone matching is picked" apart from "some are picked".
    const [lastSelectAll, setLastSelectAll] = useState<{ key: string; ids: string[] } | null>(null);
    const filtersKey = JSON.stringify(appliedFilters);

    // The table shows a trimmed copy of each row; this finds the full row for a shown one.
    const rawRowByUserId = useMemo(() => {
        const map = new Map<string, StudentTable>();
        (studentTableData?.content ?? []).forEach((row) => {
            if (row.user_id) map.set(row.user_id, row);
        });
        return map;
    }, [studentTableData?.content]);

    const selectedIdSet = useMemo(
        () => new Set(selection ? selection.ids : Object.keys(selectedById)),
        [selection, selectedById]
    );

    const handleRowSelectionChange: OnChangeFn<RowSelectionState> = (updaterOrValue) => {
        const currentPageData = studentTableFilteredData?.content || [];
        const next =
            typeof updaterOrValue === 'function'
                ? updaterOrValue(mapSelectionsToRowIndices())
                : updaterOrValue;

        if (selection) {
            // Only the rows on screen change; everyone picked elsewhere stays picked.
            const ids = new Set(selection.ids);
            currentPageData.forEach((student, index) => {
                if (!student.user_id) return;
                if (next[index]) ids.add(student.user_id);
                else ids.delete(student.user_id);
            });
            selection.onChange([...ids]);
            return;
        }

        setSelectedById((prev) => {
            const updated = { ...prev };
            currentPageData.forEach((student, index) => {
                if (!student.user_id) return;
                if (next[index]) {
                    // The row on screen always comes from rawRowByUserId; prev covers the rest.
                    const raw = rawRowByUserId.get(student.user_id);
                    const picked = raw ? toPickedStudent(raw) : prev[student.user_id];
                    if (picked) updated[student.user_id] = picked;
                } else {
                    delete updated[student.user_id];
                }
            });
            return updated;
        });
    };

    const handleResetSelections = () => {
        setSelectedById({});
        setLastSelectAll(null);
        selection?.onChange([]);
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

    const getSelectedStudentIds = (): string[] => [...selectedIdSet];

    const totalSelectedCount = selectedIdSet.size;

    // "Select all": every active learner matching the filters on screen, not just this page.
    // Added to whoever is already picked, so nothing picked earlier is lost.
    const handleSelectAll = async () => {
        setIsSelectingAll(true);
        setSelectAllProgress({ loaded: 0, total: totalElements });
        try {
            const rows = await fetchAllMatching((loaded, total) =>
                setSelectAllProgress({ loaded, total })
            );
            const active = new Map<string, StudentTable>();
            rows.forEach((row) => {
                if (row.status === 'ACTIVE' && row.user_id) active.set(row.user_id, row);
            });
            if (selection) {
                selection.onChange([...new Set([...selection.ids, ...active.keys()])]);
            } else {
                setSelectedById((prev) => {
                    const updated = { ...prev };
                    active.forEach((row, id) => {
                        updated[id] = prev[id] ?? toPickedStudent(row);
                    });
                    return updated;
                });
            }
            setLastSelectAll({ key: filtersKey, ids: [...active.keys()] });
        } catch (error) {
            reportApiError(error, {
                feature: 'assessment-students-select-all',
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

    // Update form state when the picked students change
    useEffect(() => {
        if (!setValue) return;
        setValue('select_individually.student_details', Object.values(selectedById));
    }, [selectedById, setValue]);

    // Students already on the assessment (or kept in the wizard) start ticked when their row
    // is first seen. Done once per student: unticking one and paging back must not re-tick it.
    const seededIds = useRef(new Set<string>());
    useEffect(() => {
        if (preExistingStudentIds.length === 0 || !studentTableData?.content) return;
        const toSeed = studentTableData.content.filter(
            (student) =>
                student.user_id &&
                preExistingStudentIds.includes(student.user_id) &&
                !seededIds.current.has(student.user_id)
        );
        if (toSeed.length === 0) return;
        toSeed.forEach((student) => seededIds.current.add(student.user_id));
        setSelectedById((prev) => {
            const updated = { ...prev };
            toSeed.forEach((student) => {
                updated[student.user_id] = prev[student.user_id] ?? toPickedStudent(student);
            });
            return updated;
        });
    }, [studentTableData?.content, preExistingStudentIds]);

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
                        selectedStudentIds={getSelectedStudentIds()}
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
