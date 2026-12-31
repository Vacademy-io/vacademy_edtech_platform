import { MyPagination } from '@/components/design-system/pagination';

interface LeadPaginationProps {
    /** Zero-indexed current page. */
    currentPage: number;
    totalPages: number;
    onPageChange: (page: number) => void;
}

/** The pager under the lead tables: the house one, tight enough for a phone. */
export function LeadPagination(props: LeadPaginationProps) {
    return <MyPagination {...props} compactOnPhone />;
}
