import { useState } from 'react';
import { BookingType } from '../-types/booking-types';
import { useSearchBookings, useUserBasicDetails } from '../-hooks/use-booking-data';
import { getInstituteId } from '@/constants/helper';
import {
    Table,
    TableBody,
    TableCell,
    TableHead,
    TableHeader,
    TableRow,
} from '@/components/ui/table';
import { EmptyState } from '@/components/design-system/empty-state';
import { MyPagination } from '@/components/design-system/pagination';
import { Segmented } from '@/components/design-system/segmented';
import { StatusPill } from '@/components/design-system/status-chips';
import { Skeleton } from '@/components/ui/skeleton';
import { codeToWords, formatDay } from '@/lib/formatters';

interface BookingListViewProps {
    bookingType: BookingType;
}

export const BookingListView = ({ bookingType }: BookingListViewProps) => {
    const [page, setPage] = useState(0);
    const [timeStatus, setTimeStatus] = useState<'UPCOMING' | 'PAST' | 'LIVE'>('UPCOMING');
    const pageSize = 20;
    const instituteId = getInstituteId();

    const { data, isLoading } = useSearchBookings({
        institute_id: instituteId || '',
        booking_type_ids: [bookingType.id],
        time_status: timeStatus,
        page,
        size: pageSize,
    });

    // Cast data response if needed, but assuming useSearchBookings returns matching shape
    const content = data?.content || [];
    const totalPages = data?.total_pages || 0;

    // Extract all participant IDs from visible bookings
    // Assuming structure: booking.participants = [{ source_id: 'user-id', source_type: 'USER' }]
    // Or booking.participant_user_ids = ['user-id']
    const allParticipantIds = new Set<string>();
    content.forEach((booking: any) => {
        if (booking.participant_user_ids) {
            booking.participant_user_ids.forEach((id: string) => allParticipantIds.add(id));
        } else if (booking.participants) {
            booking.participants.forEach((p: any) => {
                if (p.source_type === 'USER') {
                    allParticipantIds.add(p.source_id);
                }
            });
        }
    });

    const { data: userDetails } = useUserBasicDetails(Array.from(allParticipantIds));
    const userMap = new Map((userDetails || []).map((u) => [u.user_id, u]));

    const getParticipantNames = (booking: any) => {
        const ids: string[] = [];
        if (booking.participant_user_ids) {
            ids.push(...booking.participant_user_ids);
        } else if (booking.participants) {
            booking.participants.forEach((p: any) => {
                if (p.source_type === 'USER') ids.push(p.source_id);
            });
        }

        if (ids.length === 0) return '—';

        return ids
            .map((id) => {
                const user = userMap.get(id);
                return user ? `${user.first_name} ${user.last_name || ''}`.trim() : id;
            })
            .join(', ');
    };

    return (
        <div className="flex flex-col gap-4">
            <Segmented
                label="Which bookings"
                value={timeStatus}
                onChange={(next) => {
                    setTimeStatus(next);
                    setPage(0);
                }}
                options={[
                    { value: 'UPCOMING', label: 'Upcoming' },
                    { value: 'LIVE', label: 'Live now' },
                    { value: 'PAST', label: 'Past' },
                ]}
            />

            {isLoading ? (
                <Skeleton className="h-64 rounded-xl" />
            ) : content.length === 0 ? (
                <EmptyState title="No bookings here" />
            ) : (
                <div className="overflow-hidden rounded-xl border border-neutral-200">
                    <Table>
                        <TableHeader>
                            <TableRow>
                                <TableHead>Title</TableHead>
                                <TableHead>Date</TableHead>
                                <TableHead>Time</TableHead>
                                <TableHead>Status</TableHead>
                                <TableHead>Source</TableHead>
                                <TableHead>Participants</TableHead>
                            </TableRow>
                        </TableHeader>
                        <TableBody>
                            {content.map((booking: any) => {
                                const day = booking.date || booking.session_end_date;
                                return (
                                    <TableRow key={booking.schedule_id || booking.session_id}>
                                        <TableCell className="font-medium text-neutral-900">
                                            {booking.title}
                                        </TableCell>
                                        <TableCell>{day ? formatDay(day) : '—'}</TableCell>
                                        <TableCell className="tabular-nums">
                                            {booking.start_time?.slice(0, 5)} –{' '}
                                            {booking.end_time?.slice(0, 5)}
                                        </TableCell>
                                        <TableCell>
                                            {booking.status ? (
                                                <StatusPill
                                                    tone={
                                                        booking.status === 'LIVE'
                                                            ? 'success'
                                                            : 'neutral'
                                                    }
                                                >
                                                    {codeToWords(booking.status)}
                                                </StatusPill>
                                            ) : (
                                                '—'
                                            )}
                                        </TableCell>
                                        <TableCell>
                                            {booking.source ? codeToWords(booking.source) : '—'}
                                        </TableCell>
                                        <TableCell
                                            className="max-w-52 truncate"
                                            title={getParticipantNames(booking)}
                                        >
                                            {getParticipantNames(booking)}
                                        </TableCell>
                                    </TableRow>
                                );
                            })}
                        </TableBody>
                    </Table>
                </div>
            )}

            {totalPages > 1 && (
                <MyPagination currentPage={page} totalPages={totalPages} onPageChange={setPage} />
            )}
        </div>
    );
};
