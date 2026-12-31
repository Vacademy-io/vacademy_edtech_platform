import { Fragment, useState, useMemo } from 'react';
import { useTranslation } from 'react-i18next';
import { Card, CardContent, CardHeader } from '@/components/ui/card';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { CaretDown, CaretUp } from '@phosphor-icons/react';
import type { DailyParticipationResponse } from '@/types/challenge-analytics';
import { SectionCard } from '@/components/design-system/section-card';
import { Segmented } from '@/components/design-system/segmented';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { DayBars, RateTrend } from './day-charts';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';

interface TemplateAnalyticsProps {
    data: DailyParticipationResponse | undefined;
    isLoading: boolean;
}

export function TemplateAnalytics({ data, isLoading }: TemplateAnalyticsProps) {
    const { t } = useTranslation('challengeAnalyticsTemplateAnalytics');
    const [expandedDays, setExpandedDays] = useState<number[]>([]);
    const [viewMode, setViewMode] = useState<'chart' | 'table'>('chart');

    const toggleDay = (dayNumber: number) => {
        setExpandedDays((prev) =>
            prev.includes(dayNumber) ? prev.filter((d) => d !== dayNumber) : [...prev, dayNumber]
        );
    };

    // Prepare chart data
    const chartData = useMemo(
        () =>
            (data?.daily_participation?.days ?? []).map((day) => {
                const name = t('dayLabel', { number: day.day_number });
                return {
                    messages: {
                        name,
                        sent: day.outgoing.total_messages,
                        received: day.incoming.total_messages,
                    },
                    users: {
                        name,
                        sent: day.outgoing.unique_users,
                        received: day.incoming.unique_users,
                    },
                    rate: { name, rate: day.response_rate },
                };
            }),
        [data, t]
    );

    // Flatten all templates for detailed view
    const allTemplates = useMemo(() => {
        if (!data?.daily_participation?.days) return [];
        return data.daily_participation.days.flatMap((day) => [
            ...day.outgoing.templates.map((t) => ({
                ...t,
                day_number: day.day_number,
                day_label: day.day_label,
                type: 'outgoing' as const,
            })),
            ...day.incoming.templates.map((t) => ({
                ...t,
                day_number: day.day_number,
                day_label: day.day_label,
                type: 'incoming' as const,
            })),
        ]);
    }, [data]);

    if (isLoading) {
        return (
            <Card className="shadow-sm">
                <CardHeader>
                    <div className="h-6 w-48 animate-pulse rounded bg-gray-200" />
                </CardHeader>
                <CardContent>
                    <div className="h-[400px] animate-pulse rounded bg-gray-100" />
                </CardContent>
            </Card>
        );
    }

    if (!data?.daily_participation?.days || data.daily_participation.days.length === 0) {
        return (
            <SectionCard
                title={t('emptyState.title')}
            >
                    <div className="flex h-[200px] items-center justify-center text-gray-500">
                        {t('emptyState.message')}
                    </div>
                </SectionCard>
        );
    }

    const { daily_participation } = data;
    const summary = daily_participation.summary;

    return (
        <SectionCard
            title={t('header.title')}
            description={t('header.subtitle')}
            actions={
                <Segmented
                    label={t('header.title')}
                    value={viewMode}
                    onChange={setViewMode}
                    options={[
                        { value: 'chart', label: t('viewToggle.chart') },
                        { value: 'table', label: t('viewToggle.table') },
                    ]}
                />
            }
        >
                <StatStrip columns={5} compact className="mb-6">
                    <Stat label={t('summary.totalDays')} value={daily_participation.total_days} />
                    <Stat
                        label={t('summary.messagesSent')}
                        value={daily_participation.total_messages_sent}
                    />
                    <Stat
                        label={t('summary.responses')}
                        value={daily_participation.total_messages_received}
                    />
                    <Stat
                        label={t('summary.usersReached')}
                        value={summary.total_unique_users_reached}
                    />
                    <Stat
                        label={t('summary.responseRate')}
                        value={`${summary.overall_response_rate}%`}
                    />
                </StatStrip>

                {viewMode === 'chart' ? (
                    <Tabs defaultValue="messages">
                        <TabsList variant="line" className="mb-5">
                            <TabsTrigger value="messages">{t('tabs.messagesByDay')}</TabsTrigger>
                            <TabsTrigger value="users">{t('tabs.usersByDay')}</TabsTrigger>
                            <TabsTrigger value="rate">{t('summary.responseRate')}</TabsTrigger>
                        </TabsList>
                        <TabsContent value="messages" className="mt-0">
                            <DayBars
                                data={chartData.map((day) => day.messages)}
                                sent={t('series.messagesSent')}
                                received={t('series.responses')}
                                label={t('tabs.messagesByDay')}
                            />
                        </TabsContent>
                        <TabsContent value="users" className="mt-0">
                            <DayBars
                                data={chartData.map((day) => day.users)}
                                sent={t('series.uniqueUsersOutgoing')}
                                received={t('series.uniqueUsersIncoming')}
                                label={t('tabs.usersByDay')}
                            />
                        </TabsContent>
                        <TabsContent value="rate" className="mt-0">
                            <RateTrend
                                data={chartData.map((day) => day.rate)}
                                label={t('summary.responseRate')}
                            />
                        </TabsContent>
                    </Tabs>
                ) : (
                    /* Table View - Day-wise breakdown with expandable templates */
                    <Table flush>
                            <TableHeader>
                                <TableRow>
                                    <TableHead>
                                        {t('table.day')}
                                    </TableHead>
                                    <TableHead className="text-end">
                                        {t('table.outgoingUsers')}
                                    </TableHead>
                                    <TableHead className="text-end">
                                        {t('table.outgoingMessages')}
                                    </TableHead>
                                    <TableHead className="text-end">
                                        {t('table.incomingUsers')}
                                    </TableHead>
                                    <TableHead className="text-end">
                                        {t('table.incomingMessages')}
                                    </TableHead>
                                    <TableHead className="text-end">
                                        {t('table.responseRate')}
                                    </TableHead>
                                    <TableHead className="text-center">
                                        {t('table.templates')}
                                    </TableHead>
                                </TableRow>
                            </TableHeader>
                            <TableBody>
                                {daily_participation.days.map((day) => (
                                    <Fragment key={day.day_number}>
                                        <TableRow
                                            key={day.day_number}
                                            className="cursor-pointer"
                                            onClick={() => toggleDay(day.day_number)}
                                        >
                                            <TableCell>
                                                <div className="flex items-center gap-2">
                                                    {expandedDays.includes(day.day_number) ? (
                                                        <CaretUp className="h-4 w-4 text-gray-500" />
                                                    ) : (
                                                        <CaretDown className="h-4 w-4 text-gray-500" />
                                                    )}
                                                    <div>
                                                        <p className="font-medium text-gray-800">
                                                            {t('dayLabel', {
                                                                number: day.day_number,
                                                            })}
                                                        </p>
                                                        <p className="text-xs text-gray-500">
                                                            {day.day_label}
                                                        </p>
                                                    </div>
                                                </div>
                                            </TableCell>
                                            <TableCell className="text-end font-medium">
                                                {day.outgoing.unique_users}
                                            </TableCell>
                                            <TableCell className="text-end">
                                                {day.outgoing.total_messages}
                                            </TableCell>
                                            <TableCell className="text-end font-medium">
                                                {day.incoming.unique_users}
                                            </TableCell>
                                            <TableCell className="text-end">
                                                {day.incoming.total_messages}
                                            </TableCell>
                                            <TableCell className="text-end">
                                                <span
                                                    className={`inline-flex rounded-full px-2 py-0.5 text-caption font-medium ${
                                                        day.response_rate > 20
                                                            ? 'bg-success-50 text-success-700'
                                                            : day.response_rate > 0
                                                              ? 'bg-warning-50 text-warning-700'
                                                              : 'bg-neutral-100 text-neutral-700'
                                                    }`}
                                                >
                                                    {day.response_rate}%
                                                </span>
                                            </TableCell>
                                            <TableCell className="text-center">
                                                <span className="inline-flex rounded-full bg-neutral-100 px-2 py-0.5 text-caption font-medium text-neutral-700">
                                                    {day.outgoing.templates.length +
                                                        day.incoming.templates.length}
                                                </span>
                                            </TableCell>
                                        </TableRow>
                                        {expandedDays.includes(day.day_number) && (
                                            <TableRow key={`${day.day_number}-templates`}>
                                                <TableCell colSpan={7} className="bg-gray-50">
                                                    <div className="space-y-3">
                                                        {/* Outgoing Templates */}
                                                        {day.outgoing.templates.length > 0 && (
                                                            <div>
                                                                <p className="mb-2 text-caption font-medium text-neutral-600">{t('outgoingTemplates')}</p>
                                                                <div className="grid gap-2 md:grid-cols-2 lg:grid-cols-3">
                                                                    {day.outgoing.templates.map(
                                                                        (template, idx) => (
                                                                            <div
                                                                                key={idx}
                                                                                className="rounded-lg border bg-white p-3"
                                                                            >
                                                                                <p className="font-medium text-gray-800 text-sm truncate">
                                                                                    {
                                                                                        template.template_identifier
                                                                                    }
                                                                                </p>
                                                                                {template.sub_template_label !==
                                                                                    template.template_identifier && (
                                                                                    <p className="text-xs text-gray-500 truncate">
                                                                                        {
                                                                                            template.sub_template_label
                                                                                        }
                                                                                    </p>
                                                                                )}
                                                                                <div className="mt-2 flex gap-4 text-xs">
                                                                                    <span className="text-neutral-700">
                                                                                        {t(
                                                                                            'usersCount',
                                                                                            {
                                                                                                count: template.unique_users,
                                                                                            }
                                                                                        )}
                                                                                    </span>
                                                                                    <span className="text-gray-600">
                                                                                        {t(
                                                                                            'messagesCount',
                                                                                            {
                                                                                                count: template.total_messages,
                                                                                            }
                                                                                        )}
                                                                                    </span>
                                                                                </div>
                                                                            </div>
                                                                        )
                                                                    )}
                                                                </div>
                                                            </div>
                                                        )}
                                                        {/* Incoming Templates */}
                                                        {day.incoming.templates.length > 0 && (
                                                            <div>
                                                                <p className="mb-2 text-caption font-medium text-neutral-600">{t('incomingTemplatesResponses')}</p>
                                                                <div className="grid gap-2 md:grid-cols-2 lg:grid-cols-3">
                                                                    {day.incoming.templates.map(
                                                                        (template, idx) => (
                                                                            <div
                                                                                key={idx}
                                                                                className="rounded-lg border bg-white p-3"
                                                                            >
                                                                                <p className="font-medium text-gray-800 text-sm truncate">
                                                                                    {
                                                                                        template.template_identifier
                                                                                    }
                                                                                </p>
                                                                                {template.sub_template_label !==
                                                                                    template.template_identifier && (
                                                                                    <p className="text-xs text-gray-500 truncate">
                                                                                        {
                                                                                            template.sub_template_label
                                                                                        }
                                                                                    </p>
                                                                                )}
                                                                                <div className="mt-2 flex gap-4 text-xs">
                                                                                    <span className="text-neutral-700">
                                                                                        {t(
                                                                                            'usersCount',
                                                                                            {
                                                                                                count: template.unique_users,
                                                                                            }
                                                                                        )}
                                                                                    </span>
                                                                                    <span className="text-gray-600">
                                                                                        {t(
                                                                                            'messagesCount',
                                                                                            {
                                                                                                count: template.total_messages,
                                                                                            }
                                                                                        )}
                                                                                    </span>
                                                                                </div>
                                                                            </div>
                                                                        )
                                                                    )}
                                                                </div>
                                                            </div>
                                                        )}
                                                    </div>
                                                </TableCell>
                                            </TableRow>
                                        )}
                                    </Fragment>
                                ))}
                            </TableBody>
                        </Table>
                )}
            </SectionCard>
    );
}
