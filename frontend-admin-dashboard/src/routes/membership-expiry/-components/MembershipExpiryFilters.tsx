import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import PackageSelector from '@/components/design-system/PackageSelector';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { Funnel } from '@phosphor-icons/react';
import type { BatchForSession, PackageSessionFilter } from '@/types/payment-logs';
import { MyButton } from '@/components/design-system/button';
import { format } from 'date-fns';
import { PeriodSwitch } from '@/routes/membership-stats/-components/period-switch';

interface MembershipExpiryFiltersProps {
    startDate: string;
    endDate: string;
    onStartDateChange: (date: string) => void;
    onEndDateChange: (date: string) => void;
    packageSessionFilter: PackageSessionFilter;
    onPackageSessionFilterChange: (filter: PackageSessionFilter) => void;
    batchesForSessions: BatchForSession[];
    onQuickFilterSelect: (range: { start: string; end: string }) => void;
}

export function MembershipExpiryFilters({
    startDate,
    endDate,
    onStartDateChange,
    onEndDateChange,
    packageSessionFilter,
    onPackageSessionFilterChange,
    batchesForSessions,
    onQuickFilterSelect,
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

    const hasActiveFilters =
        startDate ||
        endDate ||
        !!packageSessionFilter.packageId;

    return (
        <div className="space-y-4">
            {/* Filter Toggle & Quick Filters */}
            <div className="flex flex-wrap items-center gap-3">
                <MyButton
                    buttonType="secondary"
                    scale="medium"
                    aria-expanded={showFilters}
                    onClick={() => setShowFilters(!showFilters)}
                >
                    <Funnel size={16} />
                    {t('filters')}
                    {hasActiveFilters && (
                        <span className="tabular-nums text-neutral-600">
                            {(startDate ? 1 : 0) +
                                (endDate ? 1 : 0) +
                                (packageSessionFilter.packageSessionIds?.length || (packageSessionFilter.packageId ? 1 : 0))}
                        </span>
                    )}
                </MyButton>

                <PeriodSwitch
                    label={t('quick')}
                    start={startDate}
                    end={endDate}
                    onPick={onQuickFilterSelect}
                    names={{
                        '1h': t('last1Hour'),
                        today: t('today'),
                        '7d': t('last7Days'),
                        '30d': t('last30Days'),
                        all: t('allTime'),
                    }}
                />

            </div>

            {/* Expanded Filter Panel */}
            {showFilters && (
                <div className="rounded-xl border border-neutral-200 p-4 md:px-5">
                    {/* Package Session Filter Section */}
                    <div className="mb-4 border-b border-neutral-200 pb-4">
                        <Label className="mb-2 block text-body font-medium text-neutral-700">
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

                    {/* Other Filters */}
                    <div className="grid grid-cols-1 gap-4 md:grid-cols-2 lg:grid-cols-4">
                        {/* Start Date */}
                        <div className="space-y-2">
                            <Label>
                                {t('startDate')}
                            </Label>
                            <Input aria-label={t('startDate')}
                                type="datetime-local"
                                value={
                                    startDate ? format(new Date(startDate), "yyyy-MM-dd'T'HH:mm") : ''
                                }
                                onChange={(e) =>
                                    onStartDateChange(
                                        e.target.value ? new Date(e.target.value).toISOString() : ''
                                    )
                                }
                                className="h-9"
                            />
                        </div>

                        {/* End Date */}
                        <div className="space-y-2">
                            <Label>
                                {t('endDate')}
                            </Label>
                            <Input aria-label={t('endDate')}
                                type="datetime-local"
                                value={endDate ? format(new Date(endDate), "yyyy-MM-dd'T'HH:mm") : ''}
                                onChange={(e) =>
                                    onEndDateChange(
                                        e.target.value ? new Date(e.target.value).toISOString() : ''
                                    )
                                }
                                className="h-9"
                            />
                        </div>
                    </div>
                </div>
            )}
        </div>
    );
}
