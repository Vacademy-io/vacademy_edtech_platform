import { useQuery } from '@tanstack/react-query';
import { MapPin, Warning } from '@phosphor-icons/react';
import { Controller, useFormContext } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { MyRadioButton } from '@/components/design-system/radio';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Label } from '@/components/ui/label';
import { getChangedDates, type DeliveryMode } from '@/services/class-timetable';
import { SectionCard } from '../../schedule/-components/SectionCard';
import { RoomSelect } from './RoomSelect';
import { shortDate } from './timetable-utils';

const MODES: DeliveryMode[] = ['IN_PERSON', 'ONLINE', 'BOTH'];

/** Where a class is held. Shown only to institutes that teach in person. */
export function PlaceFields({ editingSessionId }: { editingSessionId?: string }) {
    const { t } = useTranslation('classTimetable');
    const { control, watch } = useFormContext();
    const mode = watch('deliveryMode') as DeliveryMode | undefined;

    const changed = useQuery({
        queryKey: ['class-changed-dates', editingSessionId],
        queryFn: () => getChangedDates(editingSessionId ?? ''),
        enabled: !!editingSessionId,
    });

    return (
        <SectionCard
            icon={<MapPin size={18} />}
            title={t('place.title')}
            description={t('place.description')}
        >
            <div className="flex flex-col gap-4">
                <Controller
                    control={control}
                    name="deliveryMode"
                    render={({ field }) => (
                        <MyRadioButton
                            name="deliveryMode"
                            value={field.value ?? 'ONLINE'}
                            onChange={field.onChange}
                            options={MODES.map((value) => ({ value, label: t(`mode.${value}`) }))}
                            className="flex flex-col gap-4 sm:flex-row"
                        />
                    )}
                />
                {mode && mode !== 'ONLINE' && (
                    <Controller
                        control={control}
                        name="venueId"
                        render={({ field }) => (
                            <div className="flex flex-col gap-1">
                                <Label>{t('place.room')}</Label>
                                <RoomSelect
                                    value={field.value ?? ''}
                                    onChange={field.onChange}
                                    clearLabel={t('place.roomLater')}
                                />
                            </div>
                        )}
                    />
                )}
                {!!changed.data?.length && (
                    <Alert>
                        <Warning />
                        <AlertDescription>
                            {t('place.changedDates', {
                                count: changed.data.length,
                                dates: changed.data
                                    .slice(0, 5)
                                    .map((d) => shortDate(d.date))
                                    .join(', '),
                            })}
                        </AlertDescription>
                    </Alert>
                )}
            </div>
        </SectionCard>
    );
}
