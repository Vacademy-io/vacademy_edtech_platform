import { useTranslation } from 'react-i18next';
import { Meter } from '@/components/design-system/meter';
import { SectionCard } from '@/components/design-system/section-card';
import {
    Table,
    TableBody,
    TableCell,
    TableHead,
    TableHeader,
    TableRow,
} from '@/components/ui/table';
import { cn } from '@/lib/utils';
import { formatCurrency } from '@/utils/finance-utils';
import type { ClassCollection } from '../-hooks/useCollectionDashboard';

/** Under half of what was expected is worth a colour; everything else is a plain number. */
const isWeak = (row: ClassCollection) => row.expectedToDate > 0 && row.collectionRate < 50;

export const ClassWiseCollectionTable = ({ rows }: { rows: ClassCollection[] }) => {
    const { t } = useTranslation('financialManagementClassWiseCollectionTable');
    return (
        <SectionCard
            title={t('heading')}
            description={rows.some((row) => row.unlinked) ? t('unlinkedNote') : undefined}
            flush
            className="h-full"
        >
            <Table>
                <TableHeader>
                    <TableRow>
                        <TableHead className="ps-4 md:ps-5">{t('columns.className')}</TableHead>
                        <TableHead className="text-end">{t('columns.projected')}</TableHead>
                        <TableHead className="text-end">{t('columns.expected')}</TableHead>
                        <TableHead className="text-end">{t('columns.collected')}</TableHead>
                        <TableHead className="pe-4 text-end md:pe-5">
                            {t('columns.collectionRate')}
                        </TableHead>
                    </TableRow>
                </TableHeader>
                <TableBody>
                    {rows.map((row, index) => (
                        <TableRow key={`${row.className}-${index}`}>
                            <TableCell className="ps-4 font-medium text-neutral-900 md:ps-5">
                                {row.className}
                            </TableCell>
                            <TableCell className="text-end tabular-nums">
                                {formatCurrency(row.projectedRevenue)}
                            </TableCell>
                            <TableCell className="text-end tabular-nums">
                                {formatCurrency(row.expectedToDate)}
                            </TableCell>
                            <TableCell className="text-end font-medium tabular-nums">
                                {formatCurrency(row.collectedToDate)}
                            </TableCell>
                            <TableCell className="pe-4 md:pe-5">
                                <span className="flex items-center justify-end gap-3">
                                    <Meter
                                        value={row.collectionRate}
                                        tone={isWeak(row) ? 'danger' : 'brand'}
                                        className="hidden w-20 sm:block"
                                    />
                                    <span
                                        className={cn(
                                            'min-w-12 text-end font-medium tabular-nums',
                                            isWeak(row) && 'text-danger-600'
                                        )}
                                    >
                                        {row.collectionRate.toFixed(1)}%
                                    </span>
                                </span>
                            </TableCell>
                        </TableRow>
                    ))}
                </TableBody>
            </Table>
        </SectionCard>
    );
};
