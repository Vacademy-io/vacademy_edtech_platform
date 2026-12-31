import { useMemo, useState } from 'react';
import dayjs from 'dayjs';
import { useTranslation } from 'react-i18next';
import { Input } from '@/components/ui/input';
import { Segmented } from '@/components/design-system/segmented';

interface DateRangePresetsProps {
    startDate: string; // yyyy-MM-dd
    endDate: string; // yyyy-MM-dd
    onChange: (start: string, end: string) => void;
}

const PRESETS: Array<{ id: 'today' | 'week' | 'fortnight' | 'month'; days: number }> = [
    { id: 'today', days: 1 },
    { id: 'week', days: 7 },
    { id: 'fortnight', days: 15 },
    { id: 'month', days: 30 },
];

const rangeForDays = (days: number) => ({
    start: dayjs().subtract(days - 1, 'day').format('YYYY-MM-DD'),
    end: dayjs().format('YYYY-MM-DD'),
});

/** The feedback page's period: a few usual ones, or two dates of your own. */
export function DateRangePresets({ startDate, endDate, onChange }: DateRangePresetsProps) {
    const { t } = useTranslation('studyLibraryDateRangePresets');

    const matchedPreset = useMemo(() => {
        for (const p of PRESETS) {
            const r = rangeForDays(p.days);
            if (r.start === startDate && r.end === endDate) return p.id;
        }
        return null;
    }, [startDate, endDate]);

    const [customOpen, setCustomOpen] = useState(matchedPreset === null);

    return (
        <div className="flex flex-wrap items-end gap-3">
            <Segmented
                label={t('custom')}
                value={customOpen ? 'custom' : matchedPreset}
                onChange={(id) => {
                    const preset = PRESETS.find((p) => p.id === id);
                    setCustomOpen(!preset);
                    if (preset) {
                        const r = rangeForDays(preset.days);
                        onChange(r.start, r.end);
                    }
                }}
                options={[
                    ...PRESETS.map((p) => ({ value: p.id, label: t(`presets.${p.id}`) })),
                    { value: 'custom' as const, label: t('custom') },
                ]}
            />

            {customOpen && (
                <>
                    <label className="flex flex-col gap-1">
                        <span className="text-caption text-neutral-600">{t('startDate')}</span>
                        <Input
                            type="date"
                            value={startDate}
                            max={endDate || undefined}
                            onChange={(e) => e.target.value && onChange(e.target.value, endDate)}
                            className="w-40"
                        />
                    </label>
                    <label className="flex flex-col gap-1">
                        <span className="text-caption text-neutral-600">{t('endDate')}</span>
                        <Input
                            type="date"
                            value={endDate}
                            min={startDate || undefined}
                            onChange={(e) => e.target.value && onChange(startDate, e.target.value)}
                            className="w-40"
                        />
                    </label>
                </>
            )}
        </div>
    );
}
