import { useState } from 'react';
import { Plus } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { EmptyState } from '@/components/design-system/empty-state';
import { PageHeader } from '@/components/design-system/page-header';
import { MyPagination } from '@/components/design-system/pagination';
import { StartCard } from '@/components/design-system/start-card';
import { Skeleton } from '@/components/ui/skeleton';
import { getInstituteId } from '@/constants/helper';
import { useBookingTypes } from '../-hooks/use-booking-data';
import { BookingType } from '../-types/booking-types';
import { AddBookingTypeDialog } from './add-booking-type-dialog';

const PAGE_SIZE = 20;

interface BookingTypeListProps {
    onSelect: (type: BookingType) => void;
}

export const BookingTypeList = ({ onSelect }: BookingTypeListProps) => {
    const [page, setPage] = useState(0);
    const [isAddOpen, setIsAddOpen] = useState(false);
    const { data, isLoading } = useBookingTypes(getInstituteId(), page, PAGE_SIZE);

    const types: BookingType[] = data?.content || [];
    const totalPages = data?.total_pages || 0;

    return (
        <div className="flex flex-col gap-5">
            <PageHeader
                title="Manage bookings"
                description="Pick a booking type to see its calendar and add events."
                actions={
                    <MyButton scale="medium" onClick={() => setIsAddOpen(true)}>
                        <Plus size={16} /> Add booking type
                    </MyButton>
                }
            />

            {isLoading ? (
                <div className="grid grid-cols-1 gap-3 md:grid-cols-2 lg:grid-cols-3">
                    {Array.from({ length: 6 }, (_, i) => (
                        <Skeleton key={i} className="h-20 rounded-xl" />
                    ))}
                </div>
            ) : types.length === 0 ? (
                <EmptyState
                    title="No booking types yet"
                    description="A booking type is a kind of meeting, such as a campus visit or a counselling call."
                />
            ) : (
                <div className="grid grid-cols-1 gap-3 md:grid-cols-2 lg:grid-cols-3">
                    {types.map((type) => (
                        <StartCard
                            key={type.id}
                            title={type.type}
                            description={type.description || type.code}
                            onClick={() => onSelect(type)}
                        />
                    ))}
                </div>
            )}

            {totalPages > 1 && (
                <MyPagination currentPage={page} totalPages={totalPages} onPageChange={setPage} />
            )}

            <AddBookingTypeDialog open={isAddOpen} onOpenChange={setIsAddOpen} />
        </div>
    );
};
