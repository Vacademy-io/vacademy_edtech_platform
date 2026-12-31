import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { CaretRight } from '@phosphor-icons/react';
import { Progress } from '@/components/ui/progress';
import { Skeleton } from '@/components/ui/skeleton';
import { MyButton } from '@/components/design-system/button';
import { cn } from '@/lib/utils';
import type { FeeGroup } from '../-services/student-fees';
import { money, paidPercent } from '../-utils/fees';
import {
    Table,
    TableBody,
    TableCell,
    TableHead,
    TableHeader,
    TableRow,
} from '@/components/ui/table';

const SHOWN = 50;

/** The same figures by batch or by centre, most overdue first. A row opens its students. */
export function FeeGroupsTable({
    by,
    groups,
    isLoading,
    currency,
    nameHeader,
    onOpen,
}: {
    by: 'BATCH' | 'CENTRE';
    groups: FeeGroup[] | undefined;
    isLoading: boolean;
    currency: string;
    nameHeader: string;
    onOpen: (group: FeeGroup) => void;
}) {
    const { t } = useTranslation('studentFees');
    const [showAll, setShowAll] = useState(false);
    if (isLoading) return <Skeleton className="h-64 rounded-lg" />;
    if (!groups?.length) {
        return (
            <p className="rounded-lg border border-neutral-200 bg-white p-12 text-center text-body text-neutral-500">
                {t('empty')}
            </p>
        );
    }
    const rows = showAll ? groups : groups.slice(0, SHOWN);
    const nameOf = (g: FeeGroup) =>
        g.name || (g.id ? '—' : t(by === 'BATCH' ? 'noBatchGroup' : 'noCentreGroup'));

    return (
        <div className="space-y-3">
            <div className="overflow-x-auto rounded-xl border border-neutral-200">
                <Table className="min-w-max">
                    <TableHeader className="bg-neutral-50">
                        <TableRow>
                            <TableHead>{nameHeader}</TableHead>
                            <TableHead className="text-end">{t('col.students')}</TableHead>
                            <TableHead className="text-end">{t('col.total')}</TableHead>
                            <TableHead>{t('col.paid')}</TableHead>
                            <TableHead className="text-end">{t('col.pending')}</TableHead>
                            <TableHead className="text-end">{t('col.overdue')}</TableHead>
                            <TableHead className="text-end">{t('col.dueSoon')}</TableHead>
                        </TableRow>
                    </TableHeader>
                    <TableBody>
                        {rows.map((g) => {
                            // Money of no batch has no list of its own to open.
                            const opens = g.id !== null || by === 'CENTRE';
                            return (
                                <TableRow
                                    key={`${g.id}|${g.currency}`}
                                    className={cn(opens && 'cursor-pointer')}
                                    onClick={opens ? () => onOpen(g) : undefined}
                                >
                                    <TableCell className="max-w-md font-medium">
                                        {opens ? (
                                            <button
                                                type="button"
                                                className="flex max-w-full items-center gap-1 text-start"
                                            >
                                                <span className="truncate">{nameOf(g)}</span>
                                                <CaretRight size={14} className="shrink-0" />
                                            </button>
                                        ) : (
                                            nameOf(g)
                                        )}
                                    </TableCell>
                                    <TableCell className="text-end">
                                        {g.learners.toLocaleString()}
                                        {g.learners_overdue > 0 && (
                                            <div className="text-caption text-danger-600">
                                                {t('overdueCount', { count: g.learners_overdue })}
                                            </div>
                                        )}
                                    </TableCell>
                                    <TableCell className="text-end">
                                        {money(g.total, g.currency, currency)}
                                    </TableCell>
                                    <TableCell>
                                        <div className="w-36 space-y-1">
                                            <div className="flex justify-between tabular-nums">
                                                <span>{money(g.paid, g.currency, currency)}</span>
                                                <span className="text-caption text-neutral-500">
                                                    {paidPercent(g.paid, g.total)}%
                                                </span>
                                            </div>
                                            <Progress
                                                value={paidPercent(g.paid, g.total)}
                                                className="h-1.5 !bg-neutral-100"
                                            />
                                        </div>
                                    </TableCell>
                                    <TableCell className="text-end">
                                        {money(g.pending, g.currency, currency)}
                                    </TableCell>
                                    <TableCell
                                        className={cn(
                                            'text-end',
                                            g.overdue > 0 && 'font-semibold text-danger-600'
                                        )}
                                    >
                                        {money(g.overdue, g.currency, currency)}
                                    </TableCell>
                                    <TableCell className="text-end">
                                        {money(g.due_soon, g.currency, currency)}
                                    </TableCell>
                                </TableRow>
                            );
                        })}
                    </TableBody>
                </Table>
            </div>
            {groups.length > SHOWN && !showAll && (
                <MyButton buttonType="secondary" scale="medium" onClick={() => setShowAll(true)}>
                    {t('showAll', { count: groups.length })}
                </MyButton>
            )}
        </div>
    );
}
