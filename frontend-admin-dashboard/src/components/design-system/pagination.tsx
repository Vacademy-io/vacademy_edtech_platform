import {
    Pagination,
    PaginationContent,
    PaginationEllipsis,
    PaginationItem,
    PaginationLink,
    PaginationNext,
    PaginationPrevious,
} from '@/components/ui/pagination';
import { MyInput } from './input';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { KeyReturn, XCircle } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';

interface PaginationProps {
    /** Zero-indexed. */
    currentPage: number;
    totalPages: number;
    onPageChange: (page: number) => void;
    /**
     * Row count across all pages. Optional: pass it to render a "1–10 of 32" summary at
     * the start of the row. Without it the page numbers sit alone at the end.
     */
    totalElements?: number;
    /** Rows per page. Used for the summary range, and for the selector below. */
    pageSize?: number;
    /**
     * Supply alongside `pageSize` to render a "10 per page" selector. Omit it and the
     * footer stays read-only, which is what every existing call site does.
     */
    onPageSizeChange?: (size: number) => void;
    /** Choices offered by the selector. */
    pageSizeOptions?: number[];
    /** Arrows without words and tighter numbers below sm, so a long list fits one phone row. */
    compactOnPhone?: boolean;
}

/**
 * Which page numbers to render: first, last, and a window around the current page,
 * with ellipses standing in for the gaps.
 *
 * This replaces a version that only ever rendered page 1 and the last page — so a
 * four-page table showed "1 … 4" and pages 2 and 3 could not be clicked at all. The
 * only way to reach them was to type into the Go-to box.
 */
const buildPageItems = (currentPage: number, totalPages: number): (number | 'ellipsis')[] => {
    if (totalPages <= 7) return Array.from({ length: totalPages }, (_, index) => index);

    const items: (number | 'ellipsis')[] = [0];
    const start = Math.max(1, currentPage - 1);
    const end = Math.min(totalPages - 2, currentPage + 1);

    if (start > 1) items.push('ellipsis');
    for (let page = start; page <= end; page++) items.push(page);
    if (end < totalPages - 2) items.push('ellipsis');

    items.push(totalPages - 1);
    return items;
};

export function MyPagination({
    currentPage,
    totalPages,
    onPageChange,
    totalElements,
    pageSize,
    onPageSizeChange,
    pageSizeOptions = [10, 25, 50, 100],
    compactOnPhone = false,
}: PaginationProps) {
    const { t } = useTranslation('designSystem');
    const [pageInput, setPageInput] = useState('');
    const [submittedPage, setSubmittedPage] = useState('');

    const handlePageInputChange = (event: React.ChangeEvent<HTMLInputElement>) => {
        const input = event.target.value;
        const numericValue = input.replace(/[^0-9]/g, ''); // Remove non-numeric characters
        setPageInput(numericValue);
    };

    const handlePageInputSubmit = () => {
        const newPage = parseInt(pageInput);
        if (!isNaN(newPage) && newPage >= 1 && newPage <= totalPages) {
            onPageChange(newPage - 1);
            setSubmittedPage(pageInput);
        }
    };

    const handleClearPageInput = () => {
        setPageInput('');
        setSubmittedPage('');
    };

    const handlePreviousPage = () => {
        if (currentPage > 0) {
            onPageChange(currentPage - 1);
        }
    };

    const handleNextPage = () => {
        if (currentPage < totalPages - 1) {
            onPageChange(currentPage + 1);
        }
    };

    const showSummary = typeof totalElements === 'number' && !!pageSize && totalElements > 0;
    const firstOnPage = currentPage * (pageSize ?? 0) + 1;
    const lastOnPage = Math.min((currentPage + 1) * (pageSize ?? 0), totalElements ?? 0);

    // One page and no summary: draw nothing. A wrapper with a border closes with `empty:hidden`.
    if (totalPages <= 1 && !showSummary) return null;

    return (
        <div
            className={cn(
                'flex w-full flex-wrap items-center gap-4 text-body text-neutral-600',
                showSummary ? 'justify-between' : 'justify-end'
            )}
        >
            {showSummary && (
                <div className="flex flex-wrap items-center gap-4">
                    <span className="tabular-nums">
                        {t('pagination.summary', {
                            from: firstOnPage,
                            to: lastOnPage,
                            total: totalElements,
                        })}
                    </span>
                    {onPageSizeChange && (
                        <select
                            value={pageSize}
                            onChange={(event) => onPageSizeChange(Number(event.target.value))}
                            className="h-8 cursor-pointer rounded-md border border-input bg-background px-2 text-body text-neutral-700 outline-none transition-colors hover:border-neutral-400 focus-visible:border-primary-500 focus-visible:ring-2 focus-visible:ring-ring/20"
                            aria-label={t('pagination.rowsPerPage')}
                        >
                            {pageSizeOptions.map((size) => (
                                <option key={size} value={size}>
                                    {t('pagination.perPage', { size })}
                                </option>
                            ))}
                        </select>
                    )}
                </div>
            )}
            <div className={cn('flex flex-wrap items-center gap-6', totalPages <= 1 && 'hidden')}>
                <Pagination className={cn('mx-0 w-fit', compactOnPhone && 'max-w-full')}>
                    <PaginationContent
                        className={cn(
                            'w-fit',
                            compactOnPhone && 'flex-wrap gap-0.5 sm:flex-nowrap sm:gap-1'
                        )}
                    >
                        <PaginationItem>
                            <PaginationPrevious
                                compactOnPhone={compactOnPhone}
                                onClick={handlePreviousPage}
                                className={
                                    currentPage === 0
                                        ? 'pointer-events-none opacity-50'
                                        : 'cursor-pointer'
                                }
                            />
                        </PaginationItem>

                        {buildPageItems(currentPage, totalPages).map((item, index) =>
                            item === 'ellipsis' ? (
                                <PaginationItem key={`ellipsis-${index}`}>
                                    <PaginationEllipsis
                                        className={compactOnPhone ? 'w-6 sm:w-8' : undefined}
                                    />
                                </PaginationItem>
                            ) : (
                                <PaginationItem key={item}>
                                    <PaginationLink
                                        onClick={() => onPageChange(item)}
                                        isActive={currentPage === item}
                                        className="cursor-pointer"
                                    >
                                        {item + 1}
                                    </PaginationLink>
                                </PaginationItem>
                            )
                        )}

                        <PaginationItem>
                            <PaginationNext
                                compactOnPhone={compactOnPhone}
                                onClick={handleNextPage}
                                className={
                                    currentPage === totalPages - 1
                                        ? 'pointer-events-none opacity-50'
                                        : 'cursor-pointer'
                                }
                            />
                        </PaginationItem>
                    </PaginationContent>
                </Pagination>

                {/* Up to 7 pages every number is already a click away. */}
                {totalPages > 7 && (
                    <div className="flex items-center gap-2">
                        <span>{t('pagination.goTo')}</span>
                        <div className="relative">
                            <MyInput
                                inputType="text"
                                input={pageInput}
                                onChangeFunction={handlePageInputChange}
                                className="h-8 w-16 pe-7 sm:w-16"
                                aria-label={t('pagination.goTo')}
                                onKeyDown={(event) => {
                                    if (event.key === 'Enter') handlePageInputSubmit();
                                }}
                            />
                            {pageInput !== '' && (
                                <button
                                    type="button"
                                    className="absolute end-1.5 top-2 text-neutral-500 hover:text-neutral-800"
                                    aria-label={
                                        pageInput === submittedPage
                                            ? t('pagination.clear')
                                            : t('pagination.goTo')
                                    }
                                    onClick={
                                        pageInput === submittedPage
                                            ? handleClearPageInput
                                            : handlePageInputSubmit
                                    }
                                >
                                    {pageInput === submittedPage ? (
                                        <XCircle className="size-4" />
                                    ) : (
                                        <KeyReturn className="size-4" />
                                    )}
                                </button>
                            )}
                        </div>
                    </div>
                )}
            </div>
        </div>
    );
}
