import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { CaretDown, CaretUp } from '@phosphor-icons/react';
import { clsx } from 'clsx';
import { MyButton } from '@/components/design-system/button';
import { Card } from '@/components/ui/card';
import {
    Table,
    TableBody,
    TableCell,
    TableHead,
    TableHeader,
    TableRow,
} from '@/components/ui/table';
import { cn } from '@/lib/utils';
import { formatCount, type ReviewTable } from '../-services/year-review';

type Cell = string | number;
const MONTHS = 'Jan Feb Mar Apr May Jun Jul Aug Sep Oct Nov Dec'.split(' ');
const NONE = '–';

/** What a cell is sorted by: "12 Aug", "Aug", "1,240", "43%" and "₹4,999" by their size. */
function sortValue(cell: Cell): number | string {
    if (typeof cell === 'number') return cell;
    if (cell === NONE) return -1;
    const [, day, month = ''] = cell.match(/^(?:(\d{1,2}) )?([A-Z][a-z]{2})\b/) ?? [];
    if (MONTHS.includes(month) && (day || cell === month)) {
        return MONTHS.indexOf(month) * 40 + Number(day ?? 0);
    }
    const plain = cell.replace(/[₹,%]/g, '');
    return /^-?[\d.]+$/.test(plain) ? Number(plain) : cell;
}

function compare(a: Cell, b: Cell) {
    const [x, y] = [sortValue(a), sortValue(b)];
    return typeof x === 'number' && typeof y === 'number'
        ? x - y
        : String(x).localeCompare(String(y));
}

/** A table of the detailed review. Every heading sorts; long tables open on request. */
export function DetailTable({ table }: { table: ReviewTable }) {
    const { t } = useTranslation('yearReview');
    const [sort, setSort] = useState<{ column: number; down: boolean } | null>(null);
    const [all, setAll] = useState(false);
    const hot = new Set(table.hot?.map(([row, column]) => `${row}:${column}`));
    const isNumber = table.head.map((_, column) =>
        table.rows.every((row) => typeof sortValue(row[column] ?? NONE) === 'number')
    );
    const rows = table.rows.map((cells, index) => ({ cells, index }));
    if (sort) {
        const { column, down } = sort;
        rows.sort(
            (a, b) => compare(a.cells[column] ?? '', b.cells[column] ?? '') * (down ? -1 : 1)
        );
    }
    const shown = table.first && !all ? rows.slice(0, table.first) : rows;
    const align = (column: number) => (column > 0 && isNumber[column] ? 'text-end' : 'text-start');

    return (
        <Card className="min-w-0 rounded-xl p-5 shadow-none">
            <h3 className="text-subtitle font-semibold text-neutral-700">{table.title}</h3>
            {table.note && <p className="text-caption text-neutral-500">{table.note}</p>}
            <div className="mt-3">
                <Table>
                    <TableHeader>
                        <TableRow>
                            {table.head.map((name, column) => {
                                const sorted = sort?.column === column ? sort : null;
                                const Caret = sorted?.down ? CaretDown : CaretUp;
                                return (
                                    <TableHead
                                        key={name}
                                        className={cn('h-auto px-2 py-2', align(column))}
                                        aria-sort={
                                            sorted
                                                ? sorted.down
                                                    ? 'descending'
                                                    : 'ascending'
                                                : undefined
                                        }
                                    >
                                        <button
                                            type="button"
                                            onClick={() =>
                                                setSort({
                                                    column,
                                                    // Numbers from the highest, names from A.
                                                    down: sorted
                                                        ? !sorted.down
                                                        : !!isNumber[column],
                                                })
                                            }
                                            // Not cn(): it would drop the size for the colour.
                                            className={clsx(
                                                'inline-flex items-center gap-1 rounded-sm text-caption font-semibold text-neutral-600 underline-offset-4 hover:underline focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring',
                                                align(column)
                                            )}
                                        >
                                            {name}
                                            {sorted && (
                                                <Caret
                                                    aria-hidden="true"
                                                    weight="bold"
                                                    className="size-3 shrink-0"
                                                />
                                            )}
                                        </button>
                                    </TableHead>
                                );
                            })}
                        </TableRow>
                    </TableHeader>
                    <TableBody>
                        {shown.map(({ cells, index }) => (
                            <TableRow key={index}>
                                {cells.map((cell, column) => (
                                    <TableCell
                                        key={table.head[column]}
                                        className={cn(
                                            'p-2 text-body tabular-nums text-neutral-700',
                                            align(column),
                                            column === 0 && 'font-medium',
                                            column === 0 && !isNumber[0] && 'min-w-32',
                                            !isNumber[column] && column > 0 && 'min-w-28',
                                            hot.has(`${index}:${column}`) &&
                                                'font-semibold text-danger-600'
                                        )}
                                    >
                                        {typeof cell === 'number' ? formatCount(cell) : cell}
                                    </TableCell>
                                ))}
                            </TableRow>
                        ))}
                    </TableBody>
                </Table>
            </div>
            {shown.length < rows.length && (
                <MyButton
                    buttonType="secondary"
                    scale="small"
                    className="mt-4"
                    onClick={() => setAll(true)}
                >
                    {t('detail.showAll', { total: rows.length })}
                </MyButton>
            )}
        </Card>
    );
}
