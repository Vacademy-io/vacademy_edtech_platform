import { EmptyState } from '@/components/design-system/empty-state';
import { MyTable } from '@/components/design-system/table';
import { useTranslation } from 'react-i18next';
import { SidebarProvider } from '@/components/ui/sidebar';
import { StudentTable } from '@/types/student-table-types';
import { useEffect, useRef, useState } from 'react';
import { StudentSidebar } from '../../students-list/-components/students-list/student-side-view/student-side-view';
import {
    getEnrollRequestColumns,
    getEnrollRequestColumnsVisibility,
} from '@/components/design-system/utils/constants/table-column-data';
import { STUDENT_LIST_COLUMN_WIDTHS } from '@/components/design-system/utils/constants/table-layout';
import { OnChangeFn, RowSelectionState } from '@tanstack/react-table';
import { MyPagination } from '@/components/design-system/pagination';
import { AssessmentDetailsSearchComponent } from '@/routes/evaluation/evaluations/assessment-details/$assessmentId/$examType/$assesssmentType/-components/SearchComponent';
import { ScheduleTestFilters } from '@/routes/assessment/assessment-list/-components/ScheduleTestFilters';
import { MyFilterOption } from '@/types/assessments/my-filter';
import { Step3ParticipantsFilterButtons } from '@/routes/assessment/assessment-list/assessment-details/$assessmentId/$examType/$assesssmentType/$assessmentTab/-components/AssessmentParticipantsList';
import { getEnrollmentRequestsData } from '../-services/get-enroll-requests';
import { useMutation } from '@tanstack/react-query';
import { usePaginationState } from '@/hooks/pagination';
import { getInstituteId } from '@/constants/helper';
import { EnrollRequestsBulkActions } from './bulk-actions/enroll-requests-bulk-actions';
import { IndividualShareCredentialsDialog } from './bulk-actions/bulk-actions-component/individual-share-credentials-dialog';
import { CollectiveShareCredentialsDialog } from './bulk-actions/bulk-actions-component/collective-share-credentials';
import { SendMessageDialog } from './bulk-actions/bulk-actions-component/send-message-dialog';
import { SendEmailDialog } from './bulk-actions/bulk-actions-component/send-email-dialog';
import { AcceptRequestDialog } from './bulk-actions/bulk-actions-component/accept-request-dialog';
import { DeclineRequestDialog } from './bulk-actions/bulk-actions-component/decline-request-dialog';
import { useLoginsWithheld } from '@/services/learner-login-rights';
import { PageHeader } from '@/components/design-system/page-header';

export interface EnrollRequestsInterface {
    name: string;
    statuses: string[];
    institute_ids: string[];
    package_session_ids: string[];
    destination_package_session_ids: string[];
    group_ids: string[];
    gender: MyFilterOption[];
    preferred_batch: MyFilterOption[];
    payment_statuses: string[];
    approval_statuses: string[];
    payment_option: string[];
    custom_fields: MyFilterOption[];
    sort_columns: {
        [key: string]: string;
    };
    sources: string[];
    types: string[];
    type_ids: string[];
    level_ids: string[];
}

export const EnrollRequests = () => {
    const { t } = useTranslation('manageStudentsEnrollRequests');
    const hideLogin = useLoginsWithheld();
    const instituteId = getInstituteId();
    const { page, handlePageChange } = usePaginationState({
        initialPage: 0,
        initialPageSize: 10,
    });

    const [selectedFilter, setSelectedFilter] = useState<EnrollRequestsInterface>({
        name: '',
        statuses: ['INVITED', 'PENDING_FOR_APPROVAL'],
        institute_ids: [instituteId!],
        package_session_ids: [],
        destination_package_session_ids: [],
        group_ids: [],
        gender: [],
        preferred_batch: [],
        payment_statuses: [],
        approval_statuses: [],
        payment_option: [],
        custom_fields: [],
        sort_columns: {},
        sources: [],
        types: [],
        type_ids: [],
        level_ids: [],
    });
    const [searchText, setSearchText] = useState('');
    const [allPagesData, setAllPagesData] = useState({
        content: [],
        total_pages: 0,
        page_no: 0,
        page_size: 0,
        total_elements: 0,
        last: false,
    });

    const [studentTableData, setStudentTableData] = useState({
        content: [],
        total_pages: 0,
        page_no: 0,
        page_size: 0,
        total_elements: 0,
        last: false,
    });
    const [rowSelections, setRowSelections] = useState<Record<number, Record<string, boolean>>>({});
    const currentPageSelection = rowSelections[page] || {};
    const [isSidebarOpen, setIsSidebarOpen] = useState(false);
    const tableRef = useRef<HTMLDivElement>(null);
    const totalSelectedCount = Object.values(rowSelections).reduce(
        (count, pageSelection) => count + Object.keys(pageSelection).length,
        0
    );

    const getEnrollmentRequestsDataMutation = useMutation({
        mutationFn: ({
            pageNo,
            pageSize,
            selectedFilter,
        }: {
            pageNo: number;
            pageSize: number;
            selectedFilter: EnrollRequestsInterface;
        }) => getEnrollmentRequestsData({ pageNo, pageSize, requestBody: selectedFilter }),
        onSuccess: (data) => {
            setStudentTableData(data);
        },
        onError: (error: unknown) => {
            throw error;
        },
    });

    const getSelectedStudents = (): StudentTable[] => {
        return Object.entries(rowSelections).flatMap(([pageNum, selections]) => {
            // eslint-disable-next-line @typescript-eslint/ban-ts-comment
            // @ts-expect-error
            const pageData = allPagesData[parseInt(pageNum)];
            if (!pageData) return [];

            return Object.entries(selections)
                .filter(([, isSelected]) => isSelected)
                .map(([index]) => pageData[parseInt(index)])
                .filter((student) => student !== undefined);
        });
    };

    const getSelectedStudentIds = (): string[] => {
        return getSelectedStudents().map((student) => student.id);
    };

    const handleRowSelectionChange: OnChangeFn<RowSelectionState> = (updaterOrValue) => {
        const newSelection =
            typeof updaterOrValue === 'function'
                ? updaterOrValue(rowSelections[page] || {})
                : updaterOrValue;

        setRowSelections((prev) => ({
            ...prev,
            [page]: newSelection,
        }));
    };

    const handleResetSelections = () => {
        setRowSelections({});
    };

    const handleSearch = (searchValue: string) => {
        setSearchText(searchValue);
        if (page !== 0) handlePageChange(0);
        getEnrollmentRequestsDataMutation.mutate({
            pageNo: 0,
            pageSize: 10,
            selectedFilter: {
                ...selectedFilter,
                name: searchValue,
            },
        });
    };

    const clearSearch = () => {
        setSearchText('');
        if (page !== 0) handlePageChange(0);
        getEnrollmentRequestsDataMutation.mutate({
            pageNo: 0,
            pageSize: 10,
            selectedFilter: {
                ...selectedFilter,
                name: '',
            },
        });
    };

    const handleResetFilters = () => {
        setSelectedFilter((prevFilter) => ({
            ...prevFilter,
            name: '',
            statuses: ['INVITED', 'PENDING_FOR_APPROVAL'],
            institute_ids: [],
            package_session_ids: [],
            destination_package_session_ids: [],
            group_ids: [],
            gender: [],
            preferred_batch: [],
            payment_statuses: [],
            approval_statuses: [],
            payment_option: [],
            custom_fields: [],
            sort_columns: {},
            sources: [],
            types: [],
            type_ids: [],
            level_ids: [],
        }));
        setSearchText('');
        if (page !== 0) handlePageChange(0);
        getEnrollmentRequestsDataMutation.mutate({
            pageNo: 0,
            pageSize: 10,
            selectedFilter: {
                ...selectedFilter,
                name: '',
                statuses: ['INVITED', 'PENDING_FOR_APPROVAL'],
                institute_ids: [],
                package_session_ids: [],
                destination_package_session_ids: [],
                group_ids: [],
                gender: [],
                preferred_batch: [],
                payment_statuses: [],
                approval_statuses: [],
                payment_option: [],
                custom_fields: [],
                sort_columns: {},
                sources: [],
                types: [],
                type_ids: [],
                level_ids: [],
            },
        });
    };

    const handleFilterChange = (filterKey: string, selectedItems: MyFilterOption[]) => {
        setSelectedFilter((prev) => {
            // For fields that expect MyFilterOption[], keep as is
            // For fields that expect string[], convert to string array
            const fieldsThatExpectStringArray = [
                'payment_statuses',
                'approval_statuses',
                'payment_option',
                'sources',
                'types',
                'type_ids',
                'level_ids',
            ];

            if (fieldsThatExpectStringArray.includes(filterKey)) {
                const stringValues = selectedItems.map((item) => item.name);
                return { ...prev, [filterKey]: stringValues };
            } else {
                // Keep as MyFilterOption[] for fields like gender, custom_fields, preferred_batch
                return { ...prev, [filterKey]: selectedItems };
            }
        });
    };

    // Helper function to convert string[] to MyFilterOption[] for display
    const convertToStringArray = (items: string[]): MyFilterOption[] => {
        return items.map((item, index) => ({
            id: `${item}-${index}`,
            name: item,
        }));
    };

    useEffect(() => {
        const timeoutId = setTimeout(() => {
            getEnrollmentRequestsDataMutation.mutate({
                pageNo: page,
                pageSize: 10,
                selectedFilter: { ...selectedFilter, name: searchText || selectedFilter.name },
            });
        }, 0);

        return () => {
            clearTimeout(timeoutId);
        };
        // Load again when the page is turned. Search and filters ask for themselves.
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [page]);

    useEffect(() => {
        if (studentTableData?.content) {
            setAllPagesData((prev) => ({
                ...prev,
                [page]: studentTableData.content,
            }));
        }
    }, [studentTableData?.content, page]);

    // Only once the list has come back: an empty table while it loads is not "nothing".
    const nothingToShow =
        getEnrollmentRequestsDataMutation.isSuccess && studentTableData.content.length === 0;

    return (
        <div className="flex w-full flex-col gap-10 text-neutral-600">
            <div className="flex flex-col gap-4">
                <PageHeader title={t('heading.title')} />
                <div className="flex flex-col items-start gap-3">
                    <AssessmentDetailsSearchComponent
                        onSearch={handleSearch}
                        searchText={searchText}
                        setSearchText={setSearchText}
                        clearSearch={clearSearch}
                        placeholderText={t('search.placeholder')}
                    />
                    <div className="flex flex-wrap items-center gap-2">
                        <ScheduleTestFilters
                            label={t('filters.gender')}
                            data={[]}
                            selectedItems={selectedFilter['gender'] || []}
                            onSelectionChange={(items) => handleFilterChange('gender', items)}
                        />
                        <ScheduleTestFilters
                            label={t('filters.preferredBatch')}
                            data={[]}
                            selectedItems={selectedFilter['preferred_batch'] || []}
                            onSelectionChange={(items) =>
                                handleFilterChange('preferred_batch', items)
                            }
                        />
                        <ScheduleTestFilters
                            label={t('filters.paymentStatus')}
                            data={[]}
                            selectedItems={convertToStringArray(
                                selectedFilter['payment_statuses'] || []
                            )}
                            onSelectionChange={(items) =>
                                handleFilterChange('payment_statuses', items)
                            }
                        />
                        <ScheduleTestFilters
                            label={t('filters.approvalStatus')}
                            data={[]}
                            selectedItems={convertToStringArray(
                                selectedFilter['approval_statuses'] || []
                            )}
                            onSelectionChange={(items) =>
                                handleFilterChange('approval_statuses', items)
                            }
                        />
                        <ScheduleTestFilters
                            label={t('filters.paymentOption')}
                            data={[]}
                            selectedItems={convertToStringArray(
                                selectedFilter['payment_option'] || []
                            )}
                            onSelectionChange={(items) =>
                                handleFilterChange('payment_option', items)
                            }
                        />
                    </div>
                    <Step3ParticipantsFilterButtons
                        selectedQuestionPaperFilters={
                            {
                                name: selectedFilter.name,
                                statuses: selectedFilter.statuses,
                                institute_ids: selectedFilter.institute_ids,
                                package_session_ids: selectedFilter.package_session_ids,
                                group_ids: selectedFilter.group_ids,
                                gender: selectedFilter.gender,
                                sort_columns: selectedFilter.sort_columns,
                            } as any
                        }
                        handleSubmitFilters={() => {}}
                        handleResetFilters={handleResetFilters}
                    />
                </div>
                {/* Modern table container */}
                <div>
                    <div className="max-w-full" ref={tableRef}>
                        <SidebarProvider
                            style={{ ['--sidebar-width' as string]: '565px' }}
                            defaultOpen={false}
                            open={isSidebarOpen}
                            onOpenChange={setIsSidebarOpen}
                        >
                            {nothingToShow && (
                                <EmptyState
                                    title={t('empty.title')}
                                    description={t('empty.description')}
                                />
                            )}
                            <div className={nothingToShow ? 'hidden' : undefined}>
                                {/* eslint-disable-next-line @typescript-eslint/ban-ts-comment */}
                                {/* @ts-expect-error */}
                                <MyTable<StudentTable>
                                    data={{
                                        content: studentTableData.content.map((student) => ({
                                            // eslint-disable-next-line @typescript-eslint/ban-ts-comment
                                            // @ts-expect-error
                                            ...student,
                                            // eslint-disable-next-line @typescript-eslint/ban-ts-comment
                                            // @ts-expect-error
                                            id: student.user_id,
                                        })),
                                        total_pages: studentTableData.total_pages,
                                        page_no: studentTableData.page_no,
                                        page_size: studentTableData.page_size,
                                        total_elements: studentTableData.total_elements,
                                        last: studentTableData.last,
                                    }}
                                    columns={getEnrollRequestColumns()}
                                    tableState={{
                                        columnVisibility: {
                                            ...getEnrollRequestColumnsVisibility(),
                                            ...(hideLogin && { username: false, password: false }),
                                        },
                                    }}
                                    columnWidths={STUDENT_LIST_COLUMN_WIDTHS}
                                    rowSelection={currentPageSelection}
                                    onRowSelectionChange={handleRowSelectionChange}
                                    currentPage={page}
                                />
                            </div>
                            <div>
                                <StudentSidebar
                                    selectedTab={'ENDED,PENDING,LIVE'}
                                    examType={'EXAM'}
                                    isStudentList={true}
                                    isEnrollRequestStudentList={true}
                                />
                            </div>
                        </SidebarProvider>
                    </div>
                </div>

                <div className="flex flex-col justify-between gap-4 empty:hidden lg:flex-row lg:items-center">
                    <EnrollRequestsBulkActions
                        selectedCount={totalSelectedCount}
                        selectedStudentIds={getSelectedStudentIds()}
                        selectedStudents={getSelectedStudents()}
                        onReset={handleResetSelections}
                    />
                    <MyPagination
                        currentPage={page}
                        totalPages={studentTableData.total_pages || 1}
                        onPageChange={handlePageChange}
                    />
                </div>
                <CollectiveShareCredentialsDialog />
                <IndividualShareCredentialsDialog />
                <SendMessageDialog />
                <SendEmailDialog />
                <AcceptRequestDialog />
                <DeclineRequestDialog />
            </div>
        </div>
    );
};
