/**
 * Loading and error blocks for the Ad performance screen. The skeleton mirrors the real
 * layout (KPI row, chart + suggestion, table) so nothing jumps when the data arrives.
 */
import { useTranslation } from 'react-i18next';
import { Card } from '@/components/ui/card';
import { Skeleton } from '@/components/ui/skeleton';
import { cn } from '@/lib/utils';
import { ErrorState } from '@/components/design-system/empty-state';
import { StatStripSkeleton } from '@/components/design-system/stat-strip';

export function ChartRowSkeleton() {
    return (
        <div className="grid grid-cols-1 gap-4 lg:grid-cols-3">
            <Card className="flex flex-col gap-4 p-5 shadow-none lg:col-span-2">
                <div className="flex items-center justify-between gap-4">
                    <Skeleton className="h-5 w-40" />
                    <Skeleton className="h-8 w-56" />
                </div>
                <div className="flex h-72 items-end gap-2">
                    {[40, 65, 30, 80, 55, 70, 45, 90, 60, 35, 75, 50].map((h, i) => (
                        <Skeleton
                            key={i}
                            className={cn(
                                'flex-1 rounded-b-none',
                                h > 70 ? 'h-56' : h > 50 ? 'h-40' : h > 35 ? 'h-28' : 'h-20'
                            )}
                        />
                    ))}
                </div>
            </Card>
            <Card className="flex flex-col gap-3 p-5 shadow-none">
                <Skeleton className="h-5 w-32" />
                <Skeleton className="h-4 w-full" />
                <Skeleton className="h-4 w-5/6" />
                <Skeleton className="h-4 w-2/3" />
                <Skeleton className="mt-auto h-9 w-48" />
            </Card>
        </div>
    );
}

export function TableSkeleton() {
    return (
        <Card className="flex flex-col gap-3 p-5 shadow-none">
            <Skeleton className="h-5 w-40" />
            {[0, 1, 2].map((i) => (
                <div key={i} className="flex items-center gap-4 py-2">
                    <Skeleton className="size-8 rounded-md" />
                    <Skeleton className="h-4 flex-1" />
                    <Skeleton className="h-4 w-20" />
                    <Skeleton className="h-4 w-16" />
                    <Skeleton className="h-4 w-16" />
                </div>
            ))}
        </Card>
    );
}

export function ReportSkeleton() {
    return (
        <div className="flex flex-col gap-5" aria-busy="true">
            <StatStripSkeleton />
            <ChartRowSkeleton />
            <TableSkeleton />
        </div>
    );
}

export function PageSkeleton() {
    return (
        <div className="flex flex-col gap-5" aria-busy="true">
            <div className="flex flex-col gap-2">
                <Skeleton className="h-6 w-48" />
                <Skeleton className="h-4 w-72" />
            </div>
            <div className="flex flex-wrap items-center justify-between gap-3">
                <div className="flex gap-2">
                    <Skeleton className="h-9 w-36 rounded-lg" />
                    <Skeleton className="h-9 w-36 rounded-lg" />
                </div>
                <Skeleton className="h-9 w-72 rounded-lg" />
            </div>
            <ReportSkeleton />
        </div>
    );
}

export function ErrorBlock({
    title,
    message,
    onRetry,
}: {
    title?: string;
    message: string;
    onRetry?: () => void;
}) {
    const { t } = useTranslation('marketingAds');
    return (
        <ErrorState
            title={title ?? t('ads.states.errorTitle')}
            message={message}
            onRetry={onRetry}
        />
    );
}
