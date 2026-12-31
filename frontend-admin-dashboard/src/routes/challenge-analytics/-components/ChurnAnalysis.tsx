import { Card, CardContent, CardHeader } from '@/components/ui/card';
import { CheckCircle } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import type { DailyParticipationResponse, ChurnAlert } from '@/types/challenge-analytics';
import { BarRow } from '@/components/design-system/bar-row';
import { SectionCard } from '@/components/design-system/section-card';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { cn } from '@/lib/utils';
import { ChartHeading } from './day-charts';

interface ChurnAnalysisProps {
    data: DailyParticipationResponse | undefined;
    isLoading: boolean;
}

export function ChurnAnalysis({ data, isLoading }: ChurnAnalysisProps) {
    const { t } = useTranslation('challengeAnalyticsChurnAnalysis');

    if (isLoading) {
        return (
            <Card className="shadow-sm">
                <CardHeader>
                    <div className="h-6 w-48 animate-pulse rounded bg-gray-200" />
                </CardHeader>
                <CardContent>
                    <div className="h-[250px] animate-pulse rounded bg-gray-100" />
                </CardContent>
            </Card>
        );
    }

    if (!data || !data.daily_participation || !data.daily_participation.days.length) {
        return (
            <SectionCard
                title={t('title')}
            >
                    <div className="flex h-[200px] items-center justify-center text-gray-500">
                        {t('noData')}
                    </div>
                </SectionCard>
        );
    }

    const { days, summary } = data.daily_participation;

    // Analyze churn patterns
    const analyzeChurn = (): ChurnAlert[] => {
        const alerts: ChurnAlert[] = [];

        days.forEach((day, index) => {
            // No outgoing messages
            if (day.outgoing.total_messages === 0) {
                alerts.push({
                    type: 'critical',
                    message: t('alerts.noOutgoingMessages', { dayNumber: day.day_number }),
                    action: t('actions.scheduleContentImmediately'),
                    day_number: day.day_number,
                    day_label: day.day_label,
                });
            }
            // Low response rate
            else if (day.response_rate < 30 && day.outgoing.total_messages > 0) {
                alerts.push({
                    type: 'warning',
                    message: t('alerts.lowResponseRate', {
                        dayNumber: day.day_number,
                        rate: day.response_rate.toFixed(1),
                    }),
                    action: t('actions.reviewAndOptimizeContent'),
                    day_number: day.day_number,
                    day_label: day.day_label,
                });
            }

            // Sudden drop (50%+ decline)
            if (index > 0) {
                const previousDay = days[index - 1];
                if (previousDay && previousDay.response_rate > 0) {
                    const dropPercentage = ((previousDay.response_rate - day.response_rate) / previousDay.response_rate) * 100;
                    if (dropPercentage >= 50) {
                        alerts.push({
                            type: 'urgent',
                            message: t('alerts.suddenDrop', {
                                dropPercentage: dropPercentage.toFixed(0),
                                previousDay: day.day_number - 1,
                                dayNumber: day.day_number,
                            }),
                            action: t('actions.investigateContentChange'),
                            day_number: day.day_number,
                            day_label: day.day_label,
                        });
                    }
                }
            }
        });

        return alerts;
    };

    const alerts = analyzeChurn();
    const criticalAlerts = alerts.filter((a) => a.type === 'critical');
    const urgentAlerts = alerts.filter((a) => a.type === 'urgent');
    const warningAlerts = alerts.filter((a) => a.type === 'warning');

    // The first seven days that reached somebody.
    const funnelDays = days.filter((day) => day.outgoing.unique_users > 0).slice(0, 7);
    const mostUsers = Math.max(1, ...funnelDays.map((day) => day.outgoing.unique_users));

    // Calculate overall churn rate
    const firstDayUsers = days[0]?.outgoing.unique_users || 0;
    const lastDayUsers = days[days.length - 1]?.incoming.unique_users || 0;
    const churnRate = firstDayUsers > 0
        ? (((firstDayUsers - lastDayUsers) / firstDayUsers) * 100).toFixed(1)
        : '0';
    const retentionRate = (100 - parseFloat(churnRate)).toFixed(1);

    // Get recommendations
    const getRecommendations = () => {
        const recommendations: string[] = [];

        if (criticalAlerts.length > 0) {
            recommendations.push(t('recommendations.scheduleAutomatedMessages'));
        }
        if (urgentAlerts.length > 0) {
            recommendations.push(t('recommendations.reviewContentStrategy'));
        }
        if (parseFloat(churnRate) > 50) {
            recommendations.push(t('recommendations.addIncentives'));
        }
        if (summary.overall_response_rate < 50) {
            recommendations.push(t('recommendations.abTestFormats'));
        }
        if (recommendations.length === 0) {
            recommendations.push(t('recommendations.healthyEngagement'));
        }

        return recommendations;
    };

    const churn = parseFloat(churnRate);
    const retention = parseFloat(retentionRate);
    const dotOf = { critical: 'bg-danger-600', urgent: 'bg-warning-600', warning: 'bg-warning-400' };

    return (
        <SectionCard title={t('title')} description={t('subtitle')} flush>
            <StatStrip columns={5} compact className="border-y border-neutral-200">
                <Stat
                    label={t('churnRate')}
                    value={`${churnRate}%`}
                    tone={churn > 50 ? 'danger' : churn > 30 ? 'warning' : 'neutral'}
                />
                <Stat
                    label={t('retention')}
                    value={`${retentionRate}%`}
                    tone={retention >= 70 ? 'success' : 'neutral'}
                />
                <Stat label={t('critical')} value={criticalAlerts.length} tone="danger" />
                <Stat label={t('urgent')} value={urgentAlerts.length} tone="warning" />
                <Stat label={t('warning')} value={warningAlerts.length} />
            </StatStrip>
            <div className="grid gap-8 p-5 lg:grid-cols-2">
                <div className="min-w-0">
                    <ChartHeading>{t('funnelHeading')}</ChartHeading>
                    {funnelDays.length > 0 ? (
                        funnelDays.map((day) => (
                            <BarRow
                                key={day.day_number}
                                label={`${day.day_number}. ${day.day_label}`}
                                value={day.outgoing.unique_users}
                                max={mostUsers}
                            />
                        ))
                    ) : (
                        <p className="text-body text-neutral-600">{t('funnelInsufficientData')}</p>
                    )}
                </div>
                <div className="min-w-0">
                    {alerts.length > 0 ? (
                        <ul className="divide-y divide-neutral-100">
                            {alerts.slice(0, 5).map((alert, index) => (
                                <li key={index} className="flex items-start gap-3 py-2.5 first:pt-0">
                                    <span
                                        aria-hidden
                                        className={cn(
                                            'mt-1.5 size-2 shrink-0 rounded-full',
                                            dotOf[alert.type]
                                        )}
                                    />
                                    <div className="min-w-0">
                                        <p className="text-body font-medium text-neutral-900">
                                            {alert.message}
                                        </p>
                                        <p className="text-caption text-neutral-600">
                                            {[alert.day_label, alert.action]
                                                .filter(Boolean)
                                                .join(' · ')}
                                        </p>
                                    </div>
                                </li>
                            ))}
                        </ul>
                    ) : (
                        <p className="flex items-center gap-2 text-body text-neutral-900">
                            <CheckCircle className="size-4 text-success-600" weight="fill" />
                            {t('noCriticalIssues')}
                        </p>
                    )}
                    <h4 className="mb-2 mt-6 text-body font-semibold text-neutral-900">
                        {t('recommendationsHeading')}
                    </h4>
                    <ul className="list-disc space-y-1 ps-4 text-body text-neutral-700">
                        {getRecommendations().map((rec, index) => (
                            <li key={index}>{rec}</li>
                        ))}
                    </ul>
                </div>
            </div>
        </SectionCard>
    );
}
