import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Card, CardContent, CardHeader } from '@/components/ui/card';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import type { DailyParticipationResponse, DayParticipation } from '@/types/challenge-analytics';
import { SectionCard } from '@/components/design-system/section-card';
import { DeltaText, Stat, StatStrip } from '@/components/design-system/stat-strip';
import { StatusPill } from '@/components/design-system/status-chips';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { formatNumber } from '@/lib/formatters';
import { ChartHeading, DayBars, RateTrend } from './day-charts';

interface DailyParticipationProps {
    data: DailyParticipationResponse | undefined;
    isLoading: boolean;
}

export function DailyParticipation({ data, isLoading }: DailyParticipationProps) {
    const { t } = useTranslation('challengeAnalyticsDailyParticipation');
    const [activeView, setActiveView] = useState<'chart' | 'table'>('chart');

    if (isLoading) {
        return (
            <Card className="shadow-sm">
                <CardHeader>
                    <div className="h-6 w-48 animate-pulse rounded bg-gray-200" />
                </CardHeader>
                <CardContent>
                    <div className="h-[350px] animate-pulse rounded bg-gray-100" />
                </CardContent>
            </Card>
        );
    }

    if (!data || !data.daily_participation || !data.daily_participation.days.length) {
        return (
            <SectionCard
                title={t('title')}
            >
                    <div className="flex h-[300px] items-center justify-center text-gray-500">
                        {t('emptyState')}
                    </div>
                </SectionCard>
        );
    }

    const { daily_participation } = data;
    const { days, summary, total_days, total_messages_sent, total_messages_received } = daily_participation;

    const dayName = (day: DayParticipation) => `${t('table.day')} ${day.day_number}`;
    const chartData = days.map((day) => ({
        name: dayName(day),
        sent: day.outgoing.total_messages,
        received: day.incoming.total_messages,
        rate: day.response_rate,
    }));
    const describeDay = (name: string) => {
        const label = days.find((day) => dayName(day) === name)?.day_label;
        return label ? `${name} · ${label}` : name;
    };

    const trendOf = (index: number): 'up' | 'down' | 'flat' => {
        const change = (days[index]?.response_rate ?? 0) - (days[index - 1]?.response_rate ?? 0);
        if (index === 0 || change === 0) return 'flat';
        return change > 0 ? 'up' : 'down';
    };

    return (
        <SectionCard title={t('title')} description={t('subtitle')} flush>
            <StatStrip columns={4} compact className="border-y border-neutral-200">
                <Stat label={t('kpi.days')} value={total_days} />
                <Stat label={t('kpi.sent')} value={total_messages_sent} />
                <Stat label={t('kpi.received')} value={total_messages_received} />
                <Stat
                    label={t('kpi.response')}
                    value={`${summary.overall_response_rate.toFixed(1)}%`}
                />
            </StatStrip>
            <Tabs
                value={activeView}
                onValueChange={(v) => setActiveView(v as 'chart' | 'table')}
                className="p-5 pt-3"
            >
                <TabsList variant="line" className="mb-5">
                    <TabsTrigger value="chart">{t('tabs.chart')}</TabsTrigger>
                    <TabsTrigger value="table">{t('tabs.table')}</TabsTrigger>
                </TabsList>

                <TabsContent value="chart" className="mt-0">
                    <div className="grid gap-8 lg:grid-cols-2">
                        <div className="min-w-0">
                            <ChartHeading>{t('charts.responseRateTrend')}</ChartHeading>
                            <RateTrend data={chartData} label={t('charts.responseRateLabel')} />
                        </div>
                        <div className="min-w-0">
                            <ChartHeading>{t('charts.messagesByDay')}</ChartHeading>
                            <DayBars
                                data={chartData}
                                sent={t('charts.outgoingLabel')}
                                received={t('charts.incomingLabel')}
                                label={t('charts.messagesByDay')}
                                formatDay={describeDay}
                            />
                        </div>
                    </div>
                </TabsContent>

                <TabsContent value="table" className="mt-0">
                    <Table>
                        <TableHeader>
                            <TableRow>
                                <TableHead>{t('table.day')}</TableHead>
                                <TableHead>{t('table.label')}</TableHead>
                                <TableHead className="text-end">{t('table.outgoing')}</TableHead>
                                <TableHead className="text-end">{t('table.incoming')}</TableHead>
                                <TableHead className="text-end">
                                    {t('table.responseRate')}
                                </TableHead>
                                <TableHead>{t('table.status')}</TableHead>
                            </TableRow>
                        </TableHeader>
                        <TableBody>
                            {days.map((day, index) => {
                                const silent = day.outgoing.total_messages === 0;
                                const low = !silent && day.response_rate < 30;
                                const direction = trendOf(index);
                                return (
                                    <TableRow key={day.day_number}>
                                        <TableCell className="tabular-nums">
                                            {day.day_number}
                                        </TableCell>
                                        <TableCell className="font-medium text-neutral-900">
                                            {day.day_label}
                                        </TableCell>
                                        <CountCell
                                            messages={day.outgoing.total_messages}
                                            users={t('charts.usersCount', {
                                                count: day.outgoing.unique_users,
                                            })}
                                        />
                                        <CountCell
                                            messages={day.incoming.total_messages}
                                            users={t('charts.usersCount', {
                                                count: day.incoming.unique_users,
                                            })}
                                        />
                                        <TableCell className="text-end">
                                            <DeltaText
                                                delta={{
                                                    text: `${day.response_rate.toFixed(1)}%`,
                                                    direction,
                                                    good:
                                                        direction === 'flat'
                                                            ? undefined
                                                            : direction === 'up',
                                                    title: t('table.trend'),
                                                }}
                                            />
                                        </TableCell>
                                        <TableCell>
                                            <StatusPill
                                                tone={
                                                    silent ? 'danger' : low ? 'warning' : 'success'
                                                }
                                            >
                                                {silent
                                                    ? t('status.noMessages')
                                                    : low
                                                      ? t('status.lowEngagement')
                                                      : t('status.good')}
                                            </StatusPill>
                                        </TableCell>
                                    </TableRow>
                                );
                            })}
                        </TableBody>
                    </Table>

                    <h4 className="mb-1 mt-6 text-body font-semibold text-neutral-900">
                        {t('templates.breakdown')}
                    </h4>
                    <div className="divide-y divide-neutral-100">
                        {days
                            .filter(
                                (day) =>
                                    day.outgoing.templates.length > 0 ||
                                    day.incoming.templates.length > 0
                            )
                            .slice(0, 5)
                            .map((day) => (
                                <div key={day.day_number} className="py-3">
                                    <div className="text-body font-medium text-neutral-900">
                                        {t('templates.dayHeading', {
                                            day: day.day_number,
                                            label: day.day_label,
                                        })}
                                    </div>
                                    <div className="mt-2 grid gap-4 md:grid-cols-2">
                                        {[
                                            {
                                                key: 'out',
                                                title: t('templates.outgoing'),
                                                rows: day.outgoing.templates,
                                            },
                                            {
                                                key: 'in',
                                                title: t('templates.incoming'),
                                                rows: day.incoming.templates,
                                            },
                                        ]
                                            .filter((side) => side.rows.length > 0)
                                            .map((side) => (
                                                <div key={side.key}>
                                                    <span className="text-caption text-neutral-600">
                                                        {side.title}
                                                    </span>
                                                    <ul className="mt-1 space-y-1 text-body text-neutral-900">
                                                        {side.rows.map((tpl, i) => (
                                                            <li
                                                                key={i}
                                                                className="flex justify-between gap-3"
                                                            >
                                                                <span className="min-w-0 truncate">
                                                                    {tpl.template_identifier}
                                                                </span>
                                                                <span className="shrink-0 tabular-nums text-neutral-600">
                                                                    {t('charts.messagesCount', {
                                                                        count: tpl.total_messages,
                                                                    })}
                                                                </span>
                                                            </li>
                                                        ))}
                                                    </ul>
                                                </div>
                                            ))}
                                    </div>
                                </div>
                            ))}
                    </div>
                </TabsContent>
            </Tabs>
        </SectionCard>
    );
}

const CountCell = ({ messages, users }: { messages: number; users: string }) => (
    <TableCell className="text-end tabular-nums">
        <div className="text-neutral-900">{formatNumber(messages)}</div>
        <div className="text-caption text-neutral-600">{users}</div>
    </TableCell>
);
