import { MyTable } from '@/components/design-system/table';
import { MyPagination } from '@/components/design-system/pagination';
import { Doubt } from '@/routes/study-library/courses/course-details/subjects/modules/chapters/slides/-types/get-doubts-type';
import { useDoubtTable } from '../../-hooks/useDoubtTable';
import { DOUBTS_TABLE_COLUMN_WIDTHS } from '@/components/design-system/utils/constants/table-layout';
import { useDoubtTableColumns } from '../../-hooks/useDoubtColumns';
import { useTranslation } from 'react-i18next';
import { EmptyState as EmptyStateBase } from '@/components/design-system/empty-state';

const EmptyState = () => {
    const { t } = useTranslation('studyLibraryDoubtTable');
    return (
        <EmptyStateBase
            title={t('emptyTitle')}
            description={t('emptyBody')}
            className="min-h-[360px]"
        />
    );
};

export const DoubtTable = () => {
    const { currentPage, setCurrentPage, doubts, isLoading, error } = useDoubtTable();
    const { columns } = useDoubtTableColumns();
    const handlePageChange = (page: number) => {
        setCurrentPage(page);
    };
    const isEmpty = !isLoading && doubts?.content.length === 0;
    return (
        <div className="flex w-full flex-col gap-4 sm:gap-6">
            {isEmpty ? (
                <EmptyState />
            ) : (
                <>
                    <MyTable<Doubt>
                        currentPage={currentPage}
                        data={doubts}
                        columns={columns}
                        isLoading={isLoading}
                        error={error}
                        scrollable
                        columnWidths={DOUBTS_TABLE_COLUMN_WIDTHS}
                    />
                    {doubts && doubts.total_pages > 1 && (
                        <MyPagination
                            currentPage={currentPage}
                            totalPages={doubts.total_pages}
                            onPageChange={handlePageChange}
                        />
                    )}
                </>
            )}
        </div>
    );
};
