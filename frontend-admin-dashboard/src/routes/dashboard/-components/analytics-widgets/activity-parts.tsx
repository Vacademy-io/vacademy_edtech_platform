import {
    Desktop,
    DeviceMobile,
    DeviceTablet,
    type Icon as PhosphorIcon,
} from '@phosphor-icons/react';
import { Skeleton } from '@/components/ui/skeleton';

/** What the activity cards share: how a device, a length of time and a service are written. */

export type Device = 'desktop' | 'mobile' | 'tablet';

export const deviceOf = (type: string | null | undefined): Device | null => {
    const device = type?.toLowerCase();
    return device === 'desktop' || device === 'mobile' || device === 'tablet' ? device : null;
};

export const DEVICE_LABEL: Record<Device, string> = {
    desktop: 'device.desktop',
    mobile: 'device.mobile',
    tablet: 'device.tablet',
};

export const DEVICE_ICON: Record<Device, PhosphorIcon> = {
    desktop: Desktop,
    mobile: DeviceMobile,
    tablet: DeviceTablet,
};

/** 95 minutes is "1h 35m". */
export const spentTime = (minutes: number | null | undefined): string => {
    const total = Math.round(minutes ?? 0);
    return total < 60 ? `${total}m` : `${Math.floor(total / 60)}h ${total % 60}m`;
};

/** "admin_core_service" is "Admin", "assessment-service" is "Assessment". */
export const serviceLabel = (service: string | null | undefined): string => {
    const words = (service ?? '')
        .replace(/[-_]service$/, '')
        .replace(/admin[-_]core/, 'admin')
        .replace(/[-_]/g, ' ')
        .trim();
    return words.charAt(0).toUpperCase() + words.slice(1);
};

/** People still loading: the height of the list, so the page does not jump. */
export const PeopleSkeleton = ({ rows = 4 }: { rows?: number }) => (
    <ul className="divide-y divide-neutral-100">
        {Array.from({ length: rows }, (_, i) => (
            <li key={i} className="flex items-center gap-3 px-4 py-2.5 md:px-5">
                <Skeleton className="size-9 rounded-full" />
                <span className="flex flex-1 flex-col gap-1.5">
                    <Skeleton className="h-3.5 w-32" />
                    <Skeleton className="h-3 w-48" />
                </span>
            </li>
        ))}
    </ul>
);
