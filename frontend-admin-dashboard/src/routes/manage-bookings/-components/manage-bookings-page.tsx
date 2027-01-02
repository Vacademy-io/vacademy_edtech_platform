import { useState } from 'react';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { BookingTypeList } from './booking-type-list';
import { BookingView } from './booking-view';
import { BookingType } from '../-types/booking-types';

const ManageBookingsPage = () => {
    const [selectedType, setSelectedType] = useState<BookingType | null>(null);

    return (
        <LayoutContainer>
            {selectedType ? (
                <BookingView bookingType={selectedType} onBack={() => setSelectedType(null)} />
            ) : (
                <BookingTypeList onSelect={setSelectedType} />
            )}
        </LayoutContainer>
    );
};

export default ManageBookingsPage;
