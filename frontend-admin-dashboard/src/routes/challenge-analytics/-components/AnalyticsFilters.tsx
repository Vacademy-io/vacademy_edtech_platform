import { format } from 'date-fns';
import { dayRangeToDates, hourPresetBetween } from '@/lib/date-range-presets';
import { DateRangeBar } from '@/components/design-system/date-range-bar';
import { Button } from '@/components/ui/button';
import { Card } from '@/components/ui/card';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { ArrowsClockwise, FacebookLogo, MapPin } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import type { DayTemplates } from '@/types/challenge-analytics';

type LeadSource = 'zoho' | 'facebook';

interface AnalyticsFiltersProps {
    startDate: string;
    endDate: string;
    onStartDateChange: (date: string) => void;
    onEndDateChange: (date: string) => void;
    templates: DayTemplates[];
    selectedTemplates: string[];
    onTemplatesChange: (templates: string[]) => void;
    isLoading: boolean;
    onRefresh: () => void;
    /** Optional global lead-source switch (Zoho challenge vs Facebook leads). */
    source?: LeadSource;
    onSourceChange?: (source: LeadSource) => void;
}

export function AnalyticsFilters({
    startDate,
    endDate,
    onStartDateChange,
    onEndDateChange,
    isLoading,
    onRefresh,
    source,
    onSourceChange,
}: AnalyticsFiltersProps) {
    const { t } = useTranslation('challengeAnalyticsAnalyticsFilters');
    return (
        <Card className="mb-4 border border-gray-200 bg-white p-4 shadow-sm">
            <div className="flex flex-col gap-4">
                {/* Row 1: Lead source, Date Range and Quick Filters */}
                <div className="flex flex-wrap items-center gap-3">
                    {/* Lead source switch */}
                    {onSourceChange && (
                        <div className="flex items-center gap-2">
                            <span className="text-xs font-medium text-gray-500">{t('leadSourceLabel')}</span>
                            <Select
                                value={source}
                                onValueChange={(v) => onSourceChange(v as LeadSource)}
                            >
                                <SelectTrigger className="w-44">
                                    <SelectValue placeholder={t('selectSourcePlaceholder')} />
                                </SelectTrigger>
                                <SelectContent>
                                    <SelectItem value="zoho">
                                        <span className="flex items-center gap-2">
                                            <MapPin className="size-4" />
                                            {t('zohoForms')}
                                        </span>
                                    </SelectItem>
                                    <SelectItem value="facebook">
                                        <span className="flex items-center gap-2">
                                            <FacebookLogo className="size-4" />
                                            {t('facebookLeads')}
                                        </span>
                                    </SelectItem>
                                </SelectContent>
                            </Select>
                        </div>
                    )}

                    <DateRangeBar
                        value={{ start: startDate.slice(0, 10), end: endDate.slice(0, 10) }}
                        preset={hourPresetBetween(startDate, endDate)}
                        onChange={(next) => {
                            const { from, to } = dayRangeToDates(next);
                            if (from) onStartDateChange(format(from, "yyyy-MM-dd'T'HH:mm:ss"));
                            if (to) onEndDateChange(format(to, "yyyy-MM-dd'T'HH:mm:ss"));
                        }}
                        exactHours
                        extraPresets={['last90', 'thisMonth', 'lastMonth']}
                        disableFuture
                    />

                    {/* Refresh Button */}
                    <Button
                        variant="outline"
                        size="sm"
                        onClick={onRefresh}
                        disabled={isLoading}
                        className="ml-auto gap-2"
                    >
                        <ArrowsClockwise className={`size-4 ${isLoading ? 'animate-spin' : ''}`} />
                        {t('refresh')}
                    </Button>
                </div>
            </div>
        </Card>
    );
}
