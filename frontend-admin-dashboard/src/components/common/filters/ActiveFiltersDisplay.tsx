import { X } from '@phosphor-icons/react';
import type { SelectOption } from '@/components/design-system/SelectChips';
import type { PackageSessionFilter, BatchForSession } from '@/types/payment-logs';
import { format } from 'date-fns';

interface ActiveFiltersDisplayProps {
    startDate: string;
    endDate: string;
    packageSessionFilter: PackageSessionFilter;
    batchesForSessions: BatchForSession[];
    onClearFilter: (filterType: string, value?: string) => void;
    // Optional payment-specific filters
    selectedPaymentStatuses?: SelectOption[];
    selectedUserPlanStatuses?: SelectOption[];
    selectedPaymentSources?: SelectOption[];
    selectedPaymentTypes?: SelectOption[];
    // Optional membership-specific filters
    selectedUserTypes?: SelectOption[];
}

export function ActiveFiltersDisplay({
    startDate,
    endDate,
    packageSessionFilter,
    batchesForSessions,
    onClearFilter,
    selectedPaymentStatuses = [],
    selectedUserPlanStatuses = [],
    selectedPaymentSources = [],
    selectedPaymentTypes = [],
    selectedUserTypes = [],
}: ActiveFiltersDisplayProps) {
    const hasActiveFilters =
        startDate ||
        endDate ||
        selectedPaymentStatuses.length > 0 ||
        selectedUserPlanStatuses.length > 0 ||
        selectedPaymentSources.length > 0 ||
        selectedPaymentTypes.length > 0 ||
        selectedUserTypes.length > 0 ||
        !!packageSessionFilter.packageId ||
        !!packageSessionFilter.packageSessionId ||
        (packageSessionFilter.packageSessionIds && packageSessionFilter.packageSessionIds.length > 0);

    if (!hasActiveFilters) {
        return null;
    }

    const getPackageSessionDisplay = () => {
        if (!packageSessionFilter.packageId && !packageSessionFilter.packageSessionId) return null;

        const batch = batchesForSessions.find((b) => {
            if (packageSessionFilter.packageSessionId) {
                return b.id === packageSessionFilter.packageSessionId;
            }
            return (
                b.package_dto.id === packageSessionFilter.packageId &&
                (!packageSessionFilter.sessionId || b.session.id === packageSessionFilter.sessionId) &&
                (!packageSessionFilter.levelId || b.level.id === packageSessionFilter.levelId)
            );
        });

        if (!batch) return null;

        const parts = [batch.package_dto.package_name];
        if (packageSessionFilter.sessionId) {
            parts.push(batch.session.session_name);
        }
        if (packageSessionFilter.levelId) {
            parts.push(batch.level.level_name);
        }

        return parts.join(' · ');
    };

    const formatDate = (dateString: string) => {
        try {
            return format(new Date(dateString), 'd MMM yyyy, HH:mm');
        } catch {
            return dateString;
        }
    };

    const pickedBatches = packageSessionFilter.packageSessionIds ?? [];
    const oneBatch = packageSessionFilter.packageId || packageSessionFilter.packageSessionId;
    const chips: Array<{ text: string; type: string; value?: string }> = [
        ...(startDate ? [{ text: `From ${formatDate(startDate)}`, type: 'startDate' }] : []),
        ...(endDate ? [{ text: `To ${formatDate(endDate)}`, type: 'endDate' }] : []),
        ...selectedUserTypes.map((o) => ({ text: o.label, type: 'userType', value: o.value })),
        ...selectedPaymentStatuses.map((o) => ({
            text: `Payment: ${o.label}`,
            type: 'paymentStatus',
            value: o.value,
        })),
        ...selectedUserPlanStatuses.map((o) => ({
            text: `Plan: ${o.label}`,
            type: 'userPlanStatus',
            value: o.value,
        })),
        ...selectedPaymentSources.map((o) => ({
            text: `Source: ${o.label}`,
            type: 'paymentSource',
            value: o.value,
        })),
        ...selectedPaymentTypes.map((o) => ({
            text: `Type: ${o.label}`,
            type: 'paymentType',
            value: o.value,
        })),
        ...pickedBatches.map((id) => {
            const batch = batchesForSessions.find((b) => b.id === id);
            const parts = batch
                ? [batch.package_dto.package_name, batch.level.level_name, batch.session.session_name]
                : [id];
            return { text: parts.filter(Boolean).join(' · '), type: 'packageSession', value: id };
        }),
        ...(pickedBatches.length === 0 && oneBatch
            ? [{ text: getPackageSessionDisplay() || 'Selected', type: 'packageSession' }]
            : []),
    ];

    return (
        <div className="flex flex-wrap items-center gap-2">
            {chips.map(({ text, type, value }) => (
                <span
                    key={`${type}-${value ?? ''}`}
                    className="inline-flex h-7 max-w-full items-center gap-1 rounded-full border border-neutral-200 bg-card ps-3 text-caption text-neutral-700"
                >
                    <span className="truncate">{text}</span>
                    <button
                        type="button"
                        aria-label={`Remove ${text}`}
                        onClick={() => onClearFilter(type, value)}
                        className="flex size-7 shrink-0 items-center justify-center rounded-full text-neutral-500 hover:text-neutral-900"
                    >
                        <X size={12} weight="bold" />
                    </button>
                </span>
            ))}
            {chips.length > 1 && (
                <button
                    type="button"
                    onClick={() => onClearFilter('all')}
                    className="h-7 px-2 text-caption font-medium text-neutral-700 hover:text-neutral-900 hover:underline"
                >
                    Clear all
                </button>
            )}
        </div>
    );
}
