import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { BarRow } from '@/components/design-system/bar-row';
import { EmptyState } from '@/components/design-system/empty-state';
import { SectionCard } from '@/components/design-system/section-card';
import { Skeleton } from '@/components/ui/skeleton';
import { formatNumber } from '@/lib/formatters';
import { fetchAnalyticsEngagementTrends } from '../../-services/dashboard-services';
import { DEVICE_ICON, DEVICE_LABEL, deviceOf } from './activity-parts';

interface DeviceUsageWidgetProps {
    instituteId: string;
}

interface DeviceUse {
    device_type: string;
    usage_count: number;
    unique_users: number;
}

/** What people sign in on: the share of each kind of device. */
export default function DeviceUsageWidget({ instituteId }: DeviceUsageWidgetProps) {
    const { t } = useTranslation('dashboardDeviceUsageWidget');
    const { data, isLoading, error } = useQuery({
        queryKey: ['analytics-device-usage', instituteId],
        queryFn: () => fetchAnalyticsEngagementTrends(instituteId),
        staleTime: 300000, // 5 minutes - data considered fresh
        gcTime: 600000, // 10 minutes - keep in cache after becoming unused
    });

    const devices: DeviceUse[] = [...(data?.device_usage_stats ?? [])].sort(
        (a: DeviceUse, b: DeviceUse) => b.usage_count - a.usage_count
    );
    const total = devices.reduce((sum, device) => sum + device.usage_count, 0);

    return (
        <SectionCard
            title={t('header.title')}
            description={t('header.subtitle')}
            className="h-full"
        >
            {isLoading ? (
                <div className="flex flex-col gap-4 py-1">
                    <Skeleton className="h-8 w-full" />
                    <Skeleton className="h-8 w-full" />
                </div>
            ) : error ? (
                <EmptyState compact tone="danger" title={t('error.message')} />
            ) : devices.length === 0 ? (
                <EmptyState compact title={t('empty.message')} />
            ) : (
                <div className="flex flex-col gap-2">
                    {devices.map((use) => {
                        const device = deviceOf(use.device_type);
                        const Icon = device && DEVICE_ICON[device];
                        const share = total > 0 ? Math.round((use.usage_count / total) * 100) : 0;
                        return (
                            <div
                                key={use.device_type}
                                title={t('tooltip.usage', { value: formatNumber(use.usage_count) })}
                            >
                                <BarRow
                                    stacked
                                    label={
                                        <span className="flex items-center gap-2">
                                            {Icon && (
                                                <Icon size={16} className="text-neutral-500" />
                                            )}
                                            {device ? t(DEVICE_LABEL[device]) : use.device_type}
                                        </span>
                                    }
                                    value={use.usage_count}
                                    max={total}
                                    display={`${share}%`}
                                    hint={t('stats.users', { count: use.unique_users })}
                                />
                            </div>
                        );
                    })}
                </div>
            )}
        </SectionCard>
    );
}
