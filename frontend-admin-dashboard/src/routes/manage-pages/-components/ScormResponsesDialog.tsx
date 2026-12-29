import { useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import type { ColumnDef } from '@tanstack/react-table';
import type { TFunction } from 'i18next';
import { ArrowLeft, DownloadSimple, ListChecks, WarningCircle } from '@phosphor-icons/react';
import { MyDialog } from '@/components/design-system/dialog';
import { MyButton } from '@/components/design-system/button';
import { MyTable, type TableData } from '@/components/design-system/table';
import { MyPagination } from '@/components/design-system/pagination';
import { formatDateTime } from '@/lib/formatters';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { startBackgroundExport, useIsExporting } from '@/components/shared/leads/background-export';
import {
    fetchScormPageResponses,
    type ScormPageResponseRow,
} from '../-services/scorm-page-responses-service';

const PAGE_SIZE = 20;
/** Questions for the CSV columns come from the newest responses. */
const HEADER_SAMPLE = 200;

const statusLabel = (t: TFunction, row: ScormPageResponseRow): string => {
    const status = (
        row.success_status && row.success_status !== 'unknown'
            ? row.success_status
            : row.completion_status || ''
    ).toLowerCase();
    switch (status) {
        case 'completed':
            return t('scormViewer.statusCompleted');
        case 'passed':
            return t('scormViewer.statusPassed');
        case 'failed':
            return t('scormViewer.statusFailed');
        case 'incomplete':
        case 'not attempted':
        case 'browsed':
            return t('scormViewer.statusIncomplete');
        default:
            return status || '—';
    }
};

const answeredCount = (row: ScormPageResponseRow) => row.answers.filter((a) => a.response).length;

/**
 * Visitors type these answers without signing in; a cell starting with = + - @
 * would run as a formula in a spreadsheet, so it is kept as text.
 */
const csvSafe = (value: string): string => {
    const text = value.replace(/\r\n?/g, '\n');
    return /^[=+\-@\t]/.test(text) ? `'${text}` : text;
};

/**
 * A header cell, ready to be joined with commas: the export writes the header
 * as given (its own labels never need quoting), but a question here is the
 * package's text, often two lines (Hindi, then English) with commas. It goes on
 * one line and is quoted when it holds a comma or a quote.
 */
const csvHeaderCell = (value: string): string => {
    const oneLine = csvSafe(value)
        .replace(/\s*\n+\s*/g, ' / ')
        .trim();
    return /[",]/.test(oneLine) ? `"${oneLine.replace(/"/g, '""')}"` : oneLine;
};

/** Last time the visit saved an answer. */
const when = (row: ScormPageResponseRow): string => {
    const at = row.updated_at ?? row.created_at;
    return at ? formatDateTime(at) : '—';
};

interface ScormResponsesDialogProps {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    launchUrl: string;
    /** Section title, for the dialog heading and the CSV file name. */
    title?: string;
}

/**
 * What visitors answered in a scormViewer section's package (Save visitors'
 * answers on): a page of responses, one response's answers, and a paced CSV
 * of all of them (one row per visit, one column per question).
 */
export const ScormResponsesDialog = ({
    open,
    onOpenChange,
    launchUrl,
    title,
}: ScormResponsesDialogProps) => {
    const { t } = useTranslation('managePagesPropertyPanel');
    const instituteId = getCurrentInstituteId() ?? '';
    const [page, setPage] = useState(0);
    const [openRow, setOpenRow] = useState<ScormPageResponseRow | null>(null);
    const exportKey = `scorm-page-responses-${launchUrl}`;
    const exporting = useIsExporting(exportKey);

    const query = useQuery({
        queryKey: ['scorm-page-responses', instituteId, launchUrl, page],
        queryFn: () => fetchScormPageResponses(instituteId, launchUrl, page, PAGE_SIZE),
        enabled: open && !!instituteId && !!launchUrl,
        placeholderData: keepPreviousData,
    });
    const data = query.data;

    const columns = useMemo<ColumnDef<ScormPageResponseRow>[]>(
        () => [
            {
                id: 'when',
                header: t('scormViewer.colWhen'),
                cell: ({ row }) => when(row.original),
            },
            {
                id: 'status',
                header: t('scormViewer.colStatus'),
                cell: ({ row }) => statusLabel(t, row.original),
            },
            {
                id: 'score',
                header: t('scormViewer.colScore'),
                cell: ({ row }) => String(row.original.score_raw ?? '—'),
            },
            {
                id: 'answered',
                header: t('scormViewer.colAnswered'),
                cell: ({ row }) => String(answeredCount(row.original)),
            },
            {
                id: 'open',
                header: '',
                cell: ({ row }) => (
                    <MyButton
                        buttonType="text"
                        scale="small"
                        onClick={() => setOpenRow(row.original)}
                    >
                        {t('scormViewer.openResponse')}
                    </MyButton>
                ),
            },
        ],
        [t]
    );

    const tableData: TableData<ScormPageResponseRow> | undefined = data
        ? {
              content: data.content,
              total_pages: data.total_pages,
              page_no: data.page_no,
              page_size: data.page_size,
              total_elements: data.total_elements,
              last: data.last,
          }
        : undefined;

    const downloadCsv = async () => {
        let questions: { key: string; question: string }[];
        try {
            questions = (await fetchScormPageResponses(instituteId, launchUrl, 0, HEADER_SAMPLE))
                .questions;
        } catch {
            questions = [];
        }
        startBackgroundExport<ScormPageResponseRow>({
            key: exportKey,
            fileName: `${(title || 'scorm').replace(/[^\p{L}\p{N}]+/gu, '-').slice(0, 40)}-answers.csv`,
            header: [
                t('scormViewer.colWhen'),
                t('scormViewer.colStatus'),
                t('scormViewer.colScore'),
                ...questions.map((q) => q.question),
            ].map(csvHeaderCell),
            fetchPage: async (p, size) => {
                const res = await fetchScormPageResponses(instituteId, launchUrl, p, size);
                return {
                    content: res.content,
                    totalPages: res.total_pages,
                    totalElements: res.total_elements,
                    last: res.last,
                };
            },
            rowKey: (r) => r.id,
            toRow: (r) => [
                when(r),
                statusLabel(t, r),
                r.score_raw,
                ...questions.map((q) =>
                    csvSafe(r.answers.find((a) => a.key === q.key)?.response ?? '')
                ),
            ],
            labels: {
                progress: (done, total) =>
                    total > 0
                        ? t('scormViewer.exportProgress', { done, total })
                        : t('scormViewer.exportRunning'),
                done: (count) => t('scormViewer.exportDone', { count }),
                failed: t('scormViewer.exportFailed'),
                alreadyRunning: t('scormViewer.exportAlreadyRunning'),
                truncated: (count) => t('scormViewer.exportTruncated', { count }),
                partial: (count) => t('scormViewer.exportPartial', { count }),
            },
        });
    };

    const close = (next: boolean) => {
        if (!next) setOpenRow(null);
        onOpenChange(next);
    };

    return (
        <MyDialog
            heading={
                title
                    ? `${t('scormViewer.responsesTitle')}: ${title}`
                    : t('scormViewer.responsesTitle')
            }
            open={open}
            onOpenChange={close}
            dialogWidth="max-w-4xl"
        >
            <div className="flex flex-col gap-4 p-4">
                {openRow ? (
                    <div className="flex flex-col gap-3">
                        <div className="flex flex-wrap items-center justify-between gap-2">
                            <MyButton
                                buttonType="text"
                                scale="small"
                                onClick={() => setOpenRow(null)}
                            >
                                <ArrowLeft className="size-4" aria-hidden="true" />
                                {t('scormViewer.backToList')}
                            </MyButton>
                            <p className="text-caption text-neutral-500">
                                {when(openRow)} · {statusLabel(t, openRow)}
                            </p>
                        </div>
                        {openRow.answers.length === 0 ? (
                            <p className="text-body text-neutral-500">
                                {t('scormViewer.noAnswersInResponse')}
                            </p>
                        ) : (
                            <ol className="flex flex-col gap-3">
                                {openRow.answers.map((a, i) => (
                                    <li
                                        key={a.key}
                                        className="rounded-lg border border-neutral-200 p-3"
                                    >
                                        <p className="whitespace-pre-line text-body font-medium text-neutral-700">
                                            {i + 1}. {a.question}
                                        </p>
                                        <p className="mt-1 text-body text-neutral-600">
                                            {a.response || '—'}
                                        </p>
                                    </li>
                                ))}
                            </ol>
                        )}
                    </div>
                ) : query.isError && !data ? (
                    <div
                        role="alert"
                        className="flex flex-col items-center gap-3 rounded-lg border border-danger-200 bg-danger-50 p-6 text-center"
                    >
                        <WarningCircle className="size-6 text-danger-600" aria-hidden="true" />
                        <p className="text-body text-danger-700">
                            {t('scormViewer.responsesError')}
                        </p>
                        <MyButton
                            buttonType="secondary"
                            scale="small"
                            onClick={() => void query.refetch()}
                        >
                            {t('scormViewer.retry')}
                        </MyButton>
                    </div>
                ) : data && data.total_elements === 0 ? (
                    <div className="flex flex-col items-center gap-2 rounded-lg border border-dashed border-neutral-300 p-8 text-center">
                        <ListChecks className="size-8 text-neutral-400" aria-hidden="true" />
                        <p className="text-subtitle font-medium text-neutral-700">
                            {t('scormViewer.responsesEmptyTitle')}
                        </p>
                        <p className="max-w-md text-body text-neutral-500">
                            {t('scormViewer.responsesEmpty')}
                        </p>
                    </div>
                ) : (
                    <>
                        <div className="flex flex-wrap items-center justify-between gap-2">
                            <p className="text-body text-neutral-600">
                                {data
                                    ? t('scormViewer.responsesCount', {
                                          count: data.total_elements,
                                      })
                                    : ''}
                            </p>
                            <MyButton
                                buttonType="secondary"
                                scale="small"
                                disable={exporting || !data}
                                onClick={() => void downloadCsv()}
                            >
                                <DownloadSimple className="size-4" aria-hidden="true" />
                                {exporting
                                    ? t('scormViewer.exportRunning')
                                    : t('scormViewer.exportCsv')}
                            </MyButton>
                        </div>
                        <MyTable<ScormPageResponseRow>
                            data={tableData}
                            columns={columns}
                            isLoading={query.isLoading}
                            error={query.error}
                            currentPage={page}
                            enableColumnResizing={false}
                        />
                        {data && data.total_pages > 1 && (
                            <MyPagination
                                currentPage={page}
                                totalPages={data.total_pages}
                                totalElements={data.total_elements}
                                pageSize={data.page_size}
                                onPageChange={setPage}
                            />
                        )}
                    </>
                )}
            </div>
        </MyDialog>
    );
};
