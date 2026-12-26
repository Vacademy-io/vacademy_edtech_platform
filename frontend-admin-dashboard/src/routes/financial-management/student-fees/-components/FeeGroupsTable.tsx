import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { CaretRight } from '@phosphor-icons/react';
import { Progress } from '@/components/ui/progress';
import { Skeleton } from '@/components/ui/skeleton';
import { MyButton } from '@/components/design-system/button';
import { cn } from '@/lib/utils';
import type { FeeGroup } from '../-services/student-fees';
import { money, paidPercent } from '../-utils/fees';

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
            <div className="overflow-x-auto rounded-lg border border-neutral-200 bg-white">
                <table className="w-full min-w-max text-start text-body text-neutral-700">
                    <thead className="bg-neutral-50 text-caption text-neutral-500">
                        <tr>
                            <th className="p-3 text-start">{nameHeader}</th>
                            <th className="p-3 text-end">{t('col.students')}</th>
                            <th className="p-3 text-end">{t('col.total')}</th>
                            <th className="p-3 text-start">{t('col.paid')}</th>
                            <th className="p-3 text-end">{t('col.pending')}</th>
                            <th className="p-3 text-end">{t('col.overdue')}</th>
                            <th className="p-3 text-end">{t('col.dueSoon')}</th>
                        </tr>
                    </thead>
                    <tbody>
                        {rows.map((g) => {
                            // Money of no batch has no list of its own to open.
                            const opens = g.id !== null || by === 'CENTRE';
                            return (
                                <tr
                                    key={`${g.id}|${g.currency}`}
                                    className={cn(
                                        'border-t border-neutral-100',
                                        opens && 'cursor-pointer hover:bg-neutral-50'
                                    )}
                                    onClick={opens ? () => onOpen(g) : undefined}
                                >
                                    <td className="max-w-md p-3 font-medium">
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
                                    </td>
                                    <td className="p-3 text-end tabular-nums">
                                        {g.learners.toLocaleString()}
                                        {g.learners_overdue > 0 && (
                                            <div className="text-caption text-danger-600">
                                                {t('overdueCount', { count: g.learners_overdue })}
                                            </div>
                                        )}
                                    </td>
                                    <td className="p-3 text-end tabular-nums">
                                        {money(g.total, g.currency, currency)}
                                    </td>
                                    <td className="p-3">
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
                                    </td>
                                    <td className="p-3 text-end tabular-nums">
                                        {money(g.pending, g.currency, currency)}
                                    </td>
                                    <td
                                        className={cn(
                                            'p-3 text-end tabular-nums',
                                            g.overdue > 0 && 'font-semibold text-danger-600'
                                        )}
                                    >
                                        {money(g.overdue, g.currency, currency)}
                                    </td>
                                    <td className="p-3 text-end tabular-nums">
                                        {money(g.due_soon, g.currency, currency)}
                                    </td>
                                </tr>
                            );
                        })}
                    </tbody>
                </table>
            </div>
            {groups.length > SHOWN && !showAll && (
                <MyButton buttonType="secondary" scale="medium" onClick={() => setShowAll(true)}>
                    {t('showAll', { count: groups.length })}
                </MyButton>
            )}
        </div>
    );
}
