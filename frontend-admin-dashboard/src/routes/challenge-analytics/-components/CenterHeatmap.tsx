import { useTranslation } from 'react-i18next';
import { Card, CardContent, CardHeader } from '@/components/ui/card';
import { Button } from '@/components/ui/button';
import { Download } from '@phosphor-icons/react';
import type { CenterHeatmapResponse, CenterHeatmapItem } from '@/types/challenge-analytics';
import { InfoHint } from './InfoHint';
import { codeToWords, getActiveLocale } from '@/lib/formatters';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { StatusPill } from '@/components/design-system/status-chips';
import { CenterDistributionCharts } from './CenterDistributionCharts';
import { Meter } from '@/components/design-system/meter';
import { SectionCard } from '@/components/design-system/section-card';
import { Table, TableBody, TableCell, TableFooter, TableHead, TableHeader, TableRow } from '@/components/ui/table';

interface CenterHeatmapProps {
    data: CenterHeatmapResponse | undefined;
    isLoading: boolean;
}

const EXCLUDED_TYPES = new Set([
    'REFERRAL', 'SOCIAL MEDIA', 'SOCIAL_MEDIA',
    'OPT_OUT', 'OPT OUT', 'ORGANIC', 'WEBSITE',
]);

function isPhysicalCenter(item: CenterHeatmapItem) {
    return !EXCLUDED_TYPES.has((item.campaign_type || '').toUpperCase().trim());
}

export function CenterHeatmap({ data, isLoading }: CenterHeatmapProps) {
    const { t } = useTranslation('challengeAnalyticsCenterHeatmap');
    if (isLoading) {
        return (
            <Card className="shadow-sm">
                <CardHeader>
                    <div className="h-6 w-48 animate-pulse rounded bg-gray-200" />
                </CardHeader>
                <CardContent>
                    <div className="h-72 animate-pulse rounded bg-gray-100" />
                </CardContent>
            </Card>
        );
    }

    if (!data || !data.center_heatmap || data.center_heatmap.length === 0) {
        return (
            <SectionCard
                title={t('title')}
            >
                    <div className="flex h-72 items-center justify-center text-gray-500">
                        {t('emptyState')}
                    </div>
                </SectionCard>
        );
    }

    const centers = data.center_heatmap
        .filter(isPhysicalCenter)
        .sort((a, b) => b.unique_users - a.unique_users);

    const totalEnrolled = centers.reduce((s, c) => s + c.unique_users, 0);
    const totalInteractions = centers.reduce((s, c) => s + c.total_responses, 0);
    const totalOptOuts = centers.reduce((s, c) => s + (c.opted_out_users ?? 0), 0);
    const maxUsers = Math.max(...centers.map((c) => c.unique_users), 1);

    const exportToCSV = () => {
        const headers = [
            t('csv.center'),
            t('csv.enrolledUsers'),
            t('csv.totalInteractions'),
            t('csv.avgPerUser'),
            t('csv.optOuts'),
            t('csv.optOutPercent'),
            t('csv.status'),
        ];
        const rows = centers.map((c) => {
            const optOutRate = c.unique_users > 0
                ? ((c.opted_out_users ?? 0) / c.unique_users * 100).toFixed(1) + '%'
                : '0%';
            return [c.campaign_name, c.unique_users, c.total_responses, c.avg_responses_per_user.toFixed(1), c.opted_out_users ?? 0, optOutRate, c.status];
        });
        const csv = [headers.join(','), ...rows.map((r) => r.join(','))].join('\n');
        const a = document.createElement('a');
        a.href = URL.createObjectURL(new Blob([csv], { type: 'text/csv' }));
        a.download = `center_performance_${new Date().toISOString().split('T')[0]}.csv`;
        a.click();
    };

    return (
        <div className="space-y-4">
            <StatStrip columns={4}>
                <Stat label={t('kpi.activeCenters')} value={centers.length} />
                <Stat label={t('kpi.totalEnrolled')} value={totalEnrolled} />
                <Stat label={t('kpi.totalInteractions')} value={totalInteractions} />
                <Stat label={t('kpi.totalOptOuts')} value={totalOptOuts} />
            </StatStrip>

            {/* Every centre is listed, so small ones are never hidden. */}
            <CenterDistributionCharts
                data={centers.map((center) => ({
                    name: center.campaign_name,
                    users: center.unique_users,
                    interactions: center.total_responses,
                    optedOut: center.opted_out_users ?? 0,
                }))}
                usersLabel={t('distribution.tooltipEnrolled')}
                interactionsLabel={t('distribution.tooltipInteractions')}
            />

            {/* Performance table */}
            <SectionCard
                title={t('table.title')}
                description={<>{t('table.subtitlePrefix')}{' '}
                    <span className="font-medium text-gray-600">{t('table.shareWord')}</span> {t('table.subtitleSuffix')}</>}
                actions={<Button variant="outline" size="sm" onClick={exportToCSV} className="gap-2">
                        <Download className="size-4" />
                        {t('table.exportCsv')}
                    </Button>}
            >
                    <Table flush>
                            <TableHeader>
                                <TableRow>
                                    <TableHead>{t('table.center')}</TableHead>
                                    <TableHead className="text-end">{t('table.enrolled')}</TableHead>
                                    <TableHead className="hidden md:table-cell">
                                        <span className="flex items-center gap-1">
                                            {t('table.shareOfEnrolled')}
                                            <InfoHint text={t('table.shareHint')} />
                                        </span>
                                    </TableHead>
                                    <TableHead className="text-end">{t('table.interactions')}</TableHead>
                                    <TableHead className="hidden text-end sm:table-cell">{t('table.avgPerUser')}</TableHead>
                                    <TableHead className="text-end">{t('table.optOuts')}</TableHead>
                                    <TableHead className="hidden text-end lg:table-cell">{t('table.optOutPercent')}</TableHead>
                                    <TableHead className="hidden lg:table-cell">{t('table.status')}</TableHead>
                                </TableRow>
                            </TableHeader>
                            <TableBody>
                                {centers.map((item) => {
                                    const sharePercent = totalEnrolled > 0
                                        ? (item.unique_users / totalEnrolled * 100).toFixed(1) : '0';
                                    const optOutRate = item.unique_users > 0
                                        ? ((item.opted_out_users ?? 0) / item.unique_users * 100).toFixed(1) : '0';

                                    return (
                                        <TableRow key={item.audience_id}>
                                            <TableCell>
                                                <span className="font-medium text-neutral-900">{item.campaign_name}</span>
                                            </TableCell>
                                            <TableCell className="text-end font-semibold">
                                                {item.unique_users.toLocaleString(getActiveLocale())}
                                            </TableCell>
                                            <TableCell className="hidden md:table-cell">
                                                <div className="flex items-center gap-2">
                                                    <div className="w-24">
                                                        <Meter value={item.unique_users} max={maxUsers} />
                                                    </div>
                                                    <span className="text-caption tabular-nums text-neutral-600">{sharePercent}%</span>
                                                </div>
                                            </TableCell>
                                            <TableCell className="text-end font-medium">
                                                {item.total_responses.toLocaleString(getActiveLocale())}
                                            </TableCell>
                                            <TableCell className="hidden text-end sm:table-cell">
                                                {item.avg_responses_per_user.toFixed(1)}
                                            </TableCell>
                                            <TableCell className="text-end">
                                                {(item.opted_out_users ?? 0) > 0 ? (
                                                    <span className="font-medium text-danger-600">{(item.opted_out_users ?? 0).toLocaleString(getActiveLocale())}</span>
                                                ) : (
                                                    <span className="text-neutral-500">0</span>
                                                )}
                                            </TableCell>
                                            <TableCell className="hidden text-end lg:table-cell">
                                                {(item.opted_out_users ?? 0) > 0 ? `${optOutRate}%` : '0%'}
                                            </TableCell>
                                            <TableCell className="hidden lg:table-cell">
                                                <StatusPill tone={item.status === 'ACTIVE' ? 'success' : 'neutral'}>
                                                    {codeToWords(item.status)}
                                                </StatusPill>
                                            </TableCell>
                                        </TableRow>
                                    );
                                })}
                            </TableBody>
                            <TableFooter>
                                <TableRow>
                                    <TableCell className="font-semibold">{t('table.total')}</TableCell>
                                    <TableCell className="text-end font-semibold">{totalEnrolled.toLocaleString(getActiveLocale())}</TableCell>
                                    <TableCell className="hidden md:table-cell" />
                                    <TableCell className="text-end font-semibold">{totalInteractions.toLocaleString(getActiveLocale())}</TableCell>
                                    <TableCell className="hidden sm:table-cell" />
                                    <TableCell className="text-end font-semibold">{totalOptOuts.toLocaleString(getActiveLocale())}</TableCell>
                                    <TableCell className="hidden lg:table-cell" />
                                    <TableCell className="hidden lg:table-cell" />
                                </TableRow>
                            </TableFooter>
                        </Table>
                </SectionCard>
        </div>
    );
}
