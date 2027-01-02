import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { BarRow } from '@/components/design-system/bar-row';
import { EmptyState } from '@/components/design-system/empty-state';
import { SectionCard } from '@/components/design-system/section-card';
import { Skeleton } from '@/components/ui/skeleton';
import { fetchAnalyticsServiceUsage } from '../../-services/dashboard-services';
import { AnalyticsErrorDisplay } from './AnalyticsErrorDisplay';
import { serviceLabel } from './activity-parts';

interface ServiceUsageWidgetProps {
    instituteId: string;
}

interface ServiceUse {
    service_name: string;
    usage_count: number;
    unique_users: number;
    average_response_time: number;
}

/** The six parts of the platform used most, and how fast they answer. */
export default function ServiceUsageWidget({ instituteId }: ServiceUsageWidgetProps) {
    const { t } = useTranslation('dashboardServiceUsageWidget');
    const { data, isLoading, error, refetch } = useQuery({
        queryKey: ['analytics-service-usage', instituteId],
        queryFn: () => fetchAnalyticsServiceUsage(instituteId),
        staleTime: 300000, // 5 minutes - data considered fresh
        gcTime: 600000, // 10 minutes - keep in cache after becoming unused
    });

    const services: ServiceUse[] = (
        data?.serviceUsageStats ||
        data?.service_usage_stats ||
        []
    ).slice(0, 6);
    const most = Math.max(0, ...services.map((service) => service.usage_count));
    const averageResponse =
        services.reduce((sum, service) => sum + service.average_response_time, 0) /
        (services.length || 1);

    return (
        <SectionCard
            title={t('header.title')}
            description={t('header.subtitle')}
            className="h-full"
            footer={
                services.length > 0 && (
                    <>
                        {t('footer.avgResponseTime')}{' '}
                        <span className="font-medium text-neutral-900">
                            {t('footer.ms', { value: Math.round(averageResponse) })}
                        </span>
                    </>
                )
            }
        >
            {isLoading ? (
                <div className="flex flex-col gap-3">
                    {Array.from({ length: 5 }, (_, i) => (
                        <Skeleton key={i} className="h-5 w-full" />
                    ))}
                </div>
            ) : error ? (
                <AnalyticsErrorDisplay
                    error={error}
                    widgetName={t('error.widgetName')}
                    onRetry={() => refetch()}
                />
            ) : services.length === 0 ? (
                <EmptyState compact title={t('empty.message')} />
            ) : (
                <div className="flex flex-col gap-1">
                    {services.map((service) => (
                        <BarRow
                            key={service.service_name}
                            stacked
                            label={serviceLabel(service.service_name)}
                            value={service.usage_count}
                            max={most}
                            hint={`${t('list.users', { count: service.unique_users })} · ${t(
                                'list.responseTime',
                                { value: Math.round(service.average_response_time) }
                            )}`}
                        />
                    ))}
                </div>
            )}
        </SectionCard>
    );
}
