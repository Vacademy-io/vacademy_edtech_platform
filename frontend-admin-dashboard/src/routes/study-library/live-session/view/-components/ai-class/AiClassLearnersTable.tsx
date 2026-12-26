import { useMemo, useState } from 'react';
import type { ColumnDef } from '@tanstack/react-table';
import { MyTable } from '@/components/design-system/table';
import { MyPagination } from '@/components/design-system/pagination';
import { useAiClassText } from '../../../-components/ai-class/useAiClassText';
import type { AiClassLearner } from '../../../-services/ai-class';
import { learnersByRank, wholeMinutes } from '../../../-utils/ai-class';

const PAGE_SIZE = 20;

/** Everyone who joined, best first; those who left without a result come last and say so. */
export function AiClassLearnersTable({ learners }: { learners: AiClassLearner[] }) {
    const { t, number, duration } = useAiClassText();
    const [page, setPage] = useState(0);
    const ordered = useMemo(() => learnersByRank(learners), [learners]);

    const columns = useMemo<ColumnDef<AiClassLearner>[]>(() => {
        const column = (
            id: string,
            header: string,
            size: number,
            cell: (learner: AiClassLearner) => React.ReactNode
        ): ColumnDef<AiClassLearner> => ({
            id,
            header,
            size,
            cell: ({ row }) => cell(row.original),
        });
        return [
            column('name', t('report.learner'), 180, (l) => l.name),
            column('rank', t('report.rank'), 90, (l) => l.result?.rank ?? '–'),
            column('points', t('report.pointsColumn'), 100, (l) =>
                l.result ? number(l.result.points) : '–'
            ),
            column('right', t('report.right'), 140, (l) =>
                l.result
                    ? t(
                          l.result.answered < l.result.questions
                              ? 'report.rightOfSome'
                              : 'report.rightOf',
                          {
                              correct: l.result.correct,
                              questions: l.result.questions,
                              answered: l.result.answered,
                          }
                      )
                    : '–'
            ),
            column('streak', t('report.streak'), 110, (l) => l.result?.best_streak ?? '–'),
            column('present', t('report.present'), 130, (l) =>
                l.result ? duration(wholeMinutes(l.result.present_ms)) : '–'
            ),
            column('weak', t('report.weak'), 260, (l) => {
                if (!l.result) return t('report.noResult');
                return l.result.weak.length > 0
                    ? l.result.weak.map((topic) => topic.title).join(', ')
                    : t('report.weakNone');
            }),
        ];
    }, [t, number, duration]);

    if (ordered.length === 0) {
        return <p className="text-body text-neutral-500">{t('report.learnersNone')}</p>;
    }
    const totalPages = Math.ceil(ordered.length / PAGE_SIZE);
    return (
        <div className="flex min-w-0 flex-col gap-3">
            <MyTable
                data={{
                    content: ordered.slice(page * PAGE_SIZE, (page + 1) * PAGE_SIZE),
                    total_pages: totalPages,
                    page_no: page,
                    page_size: PAGE_SIZE,
                    total_elements: ordered.length,
                    last: page + 1 >= totalPages,
                }}
                columns={columns}
                isLoading={false}
                error={null}
                currentPage={page}
                fillContainer
            />
            {totalPages > 1 ? (
                <MyPagination
                    currentPage={page}
                    totalPages={totalPages}
                    onPageChange={setPage}
                    totalElements={ordered.length}
                    pageSize={PAGE_SIZE}
                />
            ) : null}
        </div>
    );
}
