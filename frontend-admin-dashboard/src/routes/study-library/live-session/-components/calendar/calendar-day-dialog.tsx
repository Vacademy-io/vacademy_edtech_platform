import { format, type Locale } from 'date-fns';
import { MyDialog } from '@/components/design-system/dialog';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { CalendarClassCard } from './calendar-class-card';
import type { CalendarClass } from './calendar-utils';

interface DayDialogProps {
    day: Date | null;
    classes: CalendarClass[];
    locale: Locale;
    onClose: () => void;
}

/** Every class of one day. */
export const CalendarDayDialog = ({ day, classes, locale, onClose }: DayDialogProps) => {
    const { instituteDetails } = useInstituteDetailsStore();

    return (
        <MyDialog
            heading={day ? format(day, 'EEEE, d MMMM yyyy', { locale }) : ''}
            open={!!day}
            onOpenChange={(open) => {
                if (!open) onClose();
            }}
            // A width, not a max-width: a global rule overrides every dialog's max-width.
            className="sm:w-dialog-md"
        >
            <div className="flex flex-col gap-3">
                {classes.map((entry) => (
                    <CalendarClassCard
                        key={entry.item.schedule_id}
                        entry={entry}
                        locale={locale}
                        portalUrl={instituteDetails?.learner_portal_base_url ?? ''}
                    />
                ))}
            </div>
        </MyDialog>
    );
};
