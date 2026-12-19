import { DateRangeBar, type DateRangeChange } from '@/components/design-system/date-range-bar';
import { dayRangeToIso, hourPresetBetween, toDay } from '@/lib/date-range-presets';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Button } from '@/components/ui/button';
import { Label } from '@/components/ui/label';
import PackageSelector from '@/components/design-system/PackageSelector';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { Funnel, X } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import type { BatchForSession, PackageSessionFilter } from '@/types/payment-logs';

interface MembershipExpiryFiltersProps {
    startDate: string;
    endDate: string;
    packageSessionFilter: PackageSessionFilter;
    onPackageSessionFilterChange: (filter: PackageSessionFilter) => void;
    batchesForSessions: BatchForSession[];
    onQuickFilterSelect: (range: { start: string; end: string }) => void;
    onClearFilters: () => void;
}

export function MembershipExpiryFilters({
    startDate,
    endDate,
    packageSessionFilter,
    onPackageSessionFilterChange,
    batchesForSessions,
    onQuickFilterSelect,
    onClearFilters,
}: MembershipExpiryFiltersProps) {
    const { t } = useTranslation('membershipExpiryMembershipExpiryFilters');
    const [showFilters, setShowFilters] = useState(false);

    // Simplified package session ID logic
    const handlePackageSessionChange = (selection: {
        packageSessionId: string | null;
        levelId: string;
        sessionId: string;
        packageId: string;
        packageSessionIds?: string[];
    }) => {
        onPackageSessionFilterChange({
            ...packageSessionFilter,
            packageSessionId: selection.packageSessionId || '',
            levelId: selection.levelId,
            sessionId: selection.sessionId,
            packageId: selection.packageId,
            packageSessionIds: selection.packageSessionIds,
        });
    };

    const handleDateRange = (next: DateRangeChange) => onQuickFilterSelect(dayRangeToIso(next));

    const hasActiveFilters =
        startDate ||
        endDate ||
        !!packageSessionFilter.packageId;

    return (
        <div className="space-y-4">
            {/* Filter Toggle & Quick Filters */}
            <div className="flex flex-wrap items-center gap-3">
                <Button
                    variant="outline"
                    size="sm"
                    onClick={() => setShowFilters(!showFilters)}
                    className={cn('gap-2', hasActiveFilters && 'border-primary-500 bg-primary-50')}
                >
                    <Funnel size={16} weight={hasActiveFilters ? 'fill' : 'regular'} />
                    {t('filters')}
                    {hasActiveFilters && (
                        <span className="ms-1 flex size-5 items-center justify-center rounded-full bg-primary-500 text-xs text-white">
                            {(startDate || endDate ? 1 : 0) +
                                (packageSessionFilter.packageSessionIds?.length || (packageSessionFilter.packageId ? 1 : 0))}
                        </span>
                    )}
                </Button>

                <DateRangeBar
                    value={{
                        start: startDate ? toDay(new Date(startDate)) : '',
                        end: endDate ? toDay(new Date(endDate)) : '',
                    }}
                    preset={hourPresetBetween(startDate, endDate)}
                    exactHours
                    extraPresets={['today', 'hour1', 'all']}
                    openEnded
                    onChange={handleDateRange}
                />

                {hasActiveFilters && (
                    <Button
                        variant="ghost"
                        size="sm"
                        onClick={onClearFilters}
                        className="ms-auto gap-2 text-red-600 hover:text-red-700"
                    >
                        <X size={16} />
                        {t('clearAll')}
                    </Button>
                )}
            </div>

            {/* Expanded Filter Panel */}
            {showFilters && (
                <div className="rounded-lg border border-gray-200 bg-gray-50 p-4">
                    {/* Package Session Filter Section */}
                    <div className="rounded-md border border-blue-200 bg-blue-50 p-3">
                        <Label className="mb-2 block text-sm font-semibold text-blue-900">
                            {t('filterByCourseSession')}
                        </Label>

                        <PackageSelector
                            instituteId={getCurrentInstituteId() || ''}
                            onChange={handlePackageSessionChange}
                            initialLevelId={packageSessionFilter.levelId}
                            initialSessionId={packageSessionFilter.sessionId}
                            initialPackageId={packageSessionFilter.packageId}
                            multiSelect={true}
                            batchesForSessions={batchesForSessions}
                        />
                    </div>

                </div>
            )}
        </div>
    );
}
