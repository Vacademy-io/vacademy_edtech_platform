import { addWeeks, endOfWeek, startOfWeek } from 'date-fns';
import { useTranslation } from 'react-i18next';
import { CaretLeft, CaretRight } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { formatDayRange } from '@/lib/formatters';
import { isoDay } from '@/routes/dashboard/-utils/crm-dashboard';

export const weekBoundsFor = (anchor: Date) => {
    const start = startOfWeek(anchor, { weekStartsOn: 1 });
    const end = endOfWeek(anchor, { weekStartsOn: 1 });
    return { start, end };
};

interface WeekNavigatorProps {
    weekStart: Date;
    onChange: (newAnchor: Date) => void;
}

export const WeekNavigator = ({ weekStart, onChange }: WeekNavigatorProps) => {
    const { t } = useTranslation('meetingsWeekNavigator');
    const { start, end } = weekBoundsFor(weekStart);

    return (
        <div className="flex flex-wrap items-center gap-2">
            <MyButton
                type="button"
                buttonType="secondary"
                scale="medium"
                layoutVariant="icon"
                title={t('previousWeek')}
                aria-label={t('previousWeek')}
                onClick={() => onChange(addWeeks(start, -1))}
            >
                <CaretLeft className="size-4 rtl:-scale-x-100" />
            </MyButton>
            <MyButton
                type="button"
                buttonType="secondary"
                scale="medium"
                className="sm:min-w-0"
                onClick={() => onChange(new Date())}
            >
                {t('today')}
            </MyButton>
            <MyButton
                type="button"
                buttonType="secondary"
                scale="medium"
                layoutVariant="icon"
                title={t('nextWeek')}
                aria-label={t('nextWeek')}
                onClick={() => onChange(addWeeks(start, 1))}
            >
                <CaretRight className="size-4 rtl:-scale-x-100" />
            </MyButton>
            <span className="ms-1 text-body font-semibold text-neutral-900">
                {formatDayRange(isoDay(start), isoDay(end))}
            </span>
        </div>
    );
};
