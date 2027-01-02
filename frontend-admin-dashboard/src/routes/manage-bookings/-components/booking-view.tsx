import { useState } from 'react';
import { Plus } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { PageHeader } from '@/components/design-system/page-header';
import { Segmented } from '@/components/design-system/segmented';
import { BookingType } from '../-types/booking-types';
import { AddEventDialog } from './add-event-dialog';
import { BookingCalendarView } from './booking-calendar-view';
import { BookingListView } from './booking-list-view';

interface BookingViewProps {
    bookingType: BookingType;
    onBack: () => void;
}

export const BookingView = ({ bookingType, onBack }: BookingViewProps) => {
    const [isAddEventOpen, setIsAddEventOpen] = useState(false);
    const [view, setView] = useState<'calendar' | 'list'>('calendar');

    return (
        <div className="flex flex-col gap-5">
            <PageHeader
                title={bookingType.type}
                description={bookingType.description}
                onBack={onBack}
                actions={
                    <MyButton scale="medium" onClick={() => setIsAddEventOpen(true)}>
                        <Plus size={16} /> Add event
                    </MyButton>
                }
            />

            <Segmented
                asTabs
                label="View"
                value={view}
                onChange={setView}
                options={[
                    { value: 'calendar', label: 'Calendar' },
                    { value: 'list', label: 'List' },
                ]}
            />
            {view === 'calendar' ? (
                <BookingCalendarView bookingType={bookingType} />
            ) : (
                <BookingListView bookingType={bookingType} />
            )}

            <AddEventDialog
                open={isAddEventOpen}
                onOpenChange={setIsAddEventOpen}
                bookingType={bookingType}
            />
        </div>
    );
};
