import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { SearchableSelect } from '@/components/design-system/searchable-select';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { getVenues, venuesKey } from '@/services/class-timetable';

interface Props {
    value: string;
    onChange: (venueId: string) => void;
    /** Inside a sheet or dialog. */
    inModal?: boolean;
    /** Adds a first choice that clears the room. */
    clearLabel?: string;
}

export function RoomSelect({ value, onChange, inModal, clearLabel }: Props) {
    const { t } = useTranslation('classTimetable');
    const instituteId = getCurrentInstituteId() ?? '';
    const { data = [], isLoading } = useQuery({
        queryKey: venuesKey(instituteId),
        queryFn: () => getVenues(instituteId),
        enabled: !!instituteId,
    });
    const options = data.map((room) => ({
        value: room.id ?? '',
        label: room.name,
        description: [room.building, room.capacity && t('rooms.seats', { count: room.capacity })]
            .filter(Boolean)
            .join(' · '),
    }));
    return (
        <SearchableSelect
            options={clearLabel ? [{ value: '', label: clearLabel }, ...options] : options}
            value={value}
            onChange={onChange}
            disabled={isLoading}
            modal={inModal}
            placeholder={t('place.pickRoom')}
            searchPlaceholder={t('place.searchRoom')}
            emptyText={t('place.noRooms')}
            className="w-full sm:w-72"
        />
    );
}
