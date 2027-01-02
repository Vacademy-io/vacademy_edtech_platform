import { useTranslation } from 'react-i18next';
import { Card, CardContent, CardHeader } from '@/components/ui/card';
import { Button } from '@/components/ui/button';
import {
    Download,
    CaretLeft,
    CaretRight,
    Envelope,
    Calendar,
    MegaphoneSimple,
} from '@phosphor-icons/react';
import type { CompletionCohortResponse, CompletedUser } from '@/types/challenge-analytics';
import { EmptyState } from '@/components/design-system/empty-state';
import { Initials } from '@/components/design-system/initials';
import { SectionCard } from '@/components/design-system/section-card';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { formatDate, formatDayRange } from '@/lib/formatters';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { TrendChart } from '@/components/design-system/charts/trend-chart';
import { ChartHeading } from './day-charts';

interface CompletionCohortProps {
    data: CompletionCohortResponse | undefined;
    isLoading: boolean;
    page: number;
    onPageChange: (page: number) => void;
}

export function CompletionCohort({ data, isLoading, page, onPageChange }: CompletionCohortProps) {
    const { t } = useTranslation('challengeAnalyticsCompletionCohort');
    if (isLoading) {
        return (
            <Card className="shadow-sm">
                <CardHeader>
                    <div className="h-6 w-48 animate-pulse rounded bg-gray-200" />
                </CardHeader>
                <CardContent>
                    <div className="space-y-4">
                        {[...Array(5)].map((_, i) => (
                            <div key={i} className="h-12 animate-pulse rounded-lg bg-gray-100" />
                        ))}
                    </div>
                </CardContent>
            </Card>
        );
    }

    if (!data || !data.completed_users || data.completed_users.length === 0) {
        return (
            <SectionCard
                title={t('title')}
            >
                    <EmptyState
                        title={t('emptyState.message')}
                        description={t('emptyState.hint')}
                        className="h-[200px]"
                    />
                </SectionCard>
        );
    }

    const { completion_summary, completed_users, pagination } = data;

    // Group completions by date for timeline
    const completionsByDate = completed_users.reduce(
        (acc, user) => {
            const date = user.completion_date?.split(' ')[0] || 'Unknown';
            if (!acc[date]) acc[date] = [];
            acc[date]?.push(user);
            return acc;
        },
        {} as Record<string, CompletedUser[]>
    );

    const timelineData = Object.entries(completionsByDate)
        .map(([date, users]) => ({
            date,
            completions: users.length,
            formattedDate: formatDate(date, { year: undefined }),
        }))
        .sort((a, b) => new Date(a.date).getTime() - new Date(b.date).getTime());

    // Export functionality
    const exportToCSV = () => {
        const headers = [
            t('csv.name'),
            t('csv.email'),
            t('csv.phone'),
            t('csv.completionDate'),
            t('csv.center'),
        ];
        const rows = completed_users.map((user) => [
            user.user_details?.user?.full_name || t('notAvailable'),
            user.user_details?.user?.email || t('notAvailable'),
            user.phone_number,
            user.completion_date,
            user.user_details?.custom_fields?.['center name'] || t('notAvailable'),
        ]);

        const csvContent = [headers.join(','), ...rows.map((r) => r.join(','))].join('\n');
        const blob = new Blob([csvContent], { type: 'text/csv' });
        const url = window.URL.createObjectURL(blob);
        const a = document.createElement('a');
        a.href = url;
        a.download = `completion_cohort_${new Date().toISOString().split('T')[0]}.csv`;
        a.click();
    };

    return (
        <SectionCard
            title={t('title')}
            description={t('subtitle')}
            actions={<div className="flex items-center gap-2">
                    <Button variant="outline" size="sm" className="gap-2">
                        <MegaphoneSimple className="size-4" />
                        {t('createCampaign')}
                    </Button>
                    <Button variant="outline" size="sm" onClick={exportToCSV} className="gap-2">
                        <Download className="size-4" />
                        {t('export')}
                    </Button>
                </div>}
        >
                <StatStrip columns={3} compact className="mb-6">
                    <Stat
                        label={t('summary.totalCompleted')}
                        value={completion_summary.total_completed_users}
                    />
                    <Stat
                        label={t('summary.templatesTracked')}
                        value={completion_summary.completion_template_identifiers.length}
                    />
                    <Stat
                        label={t('summary.dateRange')}
                        value={formatDayRange(
                            completion_summary.date_range.start_date.split(' ')[0],
                            completion_summary.date_range.end_date.split(' ')[0]
                        )}
                    />
                </StatStrip>

                {timelineData.length > 1 && (
                    <div className="mb-6">
                        <ChartHeading>{t('timeline.title')}</ChartHeading>
                        <TrendChart
                            data={timelineData as ReadonlyArray<Record<'completions', number>>}
                            x="formattedDate"
                            series={[{ key: 'completions', label: t('table.completed') }]}
                            label={t('timeline.title')}
                        />
                    </div>
                )}

                {/* Templates Used */}
                <div className="mb-4">
                    <h4 className="mb-2 text-body font-semibold text-neutral-900">
                        {t('completionTemplates')}
                    </h4>
                    <div className="flex flex-wrap gap-2">
                        {completion_summary.completion_template_identifiers.map(
                            (template, index) => (
                                <span
                                    key={index}
                                    className="inline-flex items-center rounded-full bg-neutral-100 px-2 py-0.5 text-caption font-medium text-neutral-700"
                                >
                                    {template}
                                </span>
                            )
                        )}
                    </div>
                </div>

                {/* Completed Users Table */}
                <Table flush>
                        <TableHeader>
                            <TableRow>
                                <TableHead>
                                    {t('table.user')}
                                </TableHead>
                                <TableHead>
                                    {t('table.contact')}
                                </TableHead>
                                <TableHead>
                                    {t('table.center')}
                                </TableHead>
                                <TableHead>
                                    {t('table.completed')}
                                </TableHead>
                                <TableHead className="text-center">
                                    {t('table.actions')}
                                </TableHead>
                            </TableRow>
                        </TableHeader>
                        <TableBody>
                            {completed_users.map((user, index) => (
                                <TableRow
                                    key={`${user.phone_number}-${index}`}
                                >
                                    <TableCell>
                                        <div className="flex items-center gap-3">
                                            <Initials name={user.user_details?.user?.full_name} />
                                            <div>
                                                <p className="font-medium text-gray-800">
                                                    {user.user_details?.user?.full_name ||
                                                        t('anonymous')}
                                                </p>
                                                {user.user_details?.custom_fields?.[
                                                    'parent name'
                                                ] && (
                                                    <p className="text-xs text-gray-500">
                                                        {t('parentLabel', {
                                                            name: user.user_details
                                                                .custom_fields['parent name'],
                                                        })}
                                                    </p>
                                                )}
                                            </div>
                                        </div>
                                    </TableCell>
                                    <TableCell>
                                        <div className="space-y-1">
                                            {user.user_details?.user?.email && (
                                                <div className="flex items-center gap-1 text-xs text-gray-600">
                                                    <Envelope className="size-3" />
                                                    <span className="max-w-[150px] truncate">
                                                        {user.user_details.user.email}
                                                    </span>
                                                </div>
                                            )}
                                            <div className="flex items-center gap-1 text-xs text-gray-600">
                                                <span className="font-mono">
                                                    {user.phone_number}
                                                </span>
                                            </div>
                                        </div>
                                    </TableCell>
                                    <TableCell>
                                        <span className="inline-flex rounded-full bg-neutral-100 px-2 py-0.5 text-caption font-medium text-neutral-700">
                                            {user.user_details?.custom_fields?.['center name'] ||
                                                t('unknown')}
                                        </span>
                                    </TableCell>
                                    <TableCell>
                                        <div className="flex items-center gap-1 text-sm text-gray-600">
                                            <Calendar className="size-4" />
                                            <span>
                                                {user.completion_date
                                                    ? formatDate(user.completion_date)
                                                    : t('notAvailable')}
                                            </span>
                                        </div>
                                    </TableCell>
                                    <TableCell className="text-center">
                                        <Button variant="ghost" size="sm" className="gap-1 text-xs">
                                            <MegaphoneSimple className="size-3" />
                                            {t('send')}
                                        </Button>
                                    </TableCell>
                                </TableRow>
                            ))}
                        </TableBody>
                    </Table>

                {/* Pagination */}
                {pagination.total_pages > 1 && (
                    <div className="mt-4 flex items-center justify-between">
                        <span className="text-sm text-gray-500">
                            {t('pagination.showing', {
                                shown: completed_users.length,
                                count: pagination.total_users,
                            })}
                        </span>
                        <div className="flex items-center gap-2">
                            <span className="me-1 text-caption tabular-nums text-neutral-600">
                                {pagination.current_page} / {pagination.total_pages}
                            </span>
                            <Button
                                variant="outline"
                                size="sm"
                                onClick={() => onPageChange(page - 1)}
                                disabled={page <= 1}
                            >
                                <CaretLeft className="size-4" />
                                {t('pagination.previous')}
                            </Button>
                            <Button
                                variant="outline"
                                size="sm"
                                onClick={() => onPageChange(page + 1)}
                                disabled={page >= pagination.total_pages}
                            >
                                {t('pagination.next')}
                                <CaretRight className="size-4" />
                            </Button>
                        </div>
                    </div>
                )}
            </SectionCard>
    );
}
