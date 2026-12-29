import { useMemo } from 'react';
import { type Control } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { Eye } from '@phosphor-icons/react';
import { FormControl, FormField, FormItem, FormLabel } from '@/components/ui/form';
import { Switch } from '@/components/ui/switch';
import { type LiveSessionSettings } from '@/services/live-session-settings';
import { isUserAdmin } from '@/utils/userDetails';

type HostViewField = 'bbbHostShowParticipantList' | 'bbbHostShowParticipantCount';

const ROWS: Array<{
    name: HostViewField;
    setting: keyof Pick<
        LiveSessionSettings,
        'defaultBbbHostShowParticipantList' | 'defaultBbbHostShowParticipantCount'
    >;
    label: string;
    hint: string;
}> = [
    {
        name: 'bbbHostShowParticipantList',
        setting: 'defaultBbbHostShowParticipantList',
        label: 'bbb.hostView.participantList',
        hint: 'bbb.hostView.participantListHint',
    },
    {
        name: 'bbbHostShowParticipantCount',
        setting: 'defaultBbbHostShowParticipantCount',
        label: 'bbb.hostView.participantCount',
        hint: 'bbb.hostView.participantCountHint',
    },
];

interface BbbHostViewFieldsProps {
    // eslint-disable-next-line @typescript-eslint/no-explicit-any
    control: Control<any>;
    liveSessionSettings: LiveSessionSettings;
}

/**
 * Vacademy Meet: whether the host (teacher) sees students' names and count in this class. An untouched
 * switch shows and follows the Live Class setting (the value stays undefined and is not saved);
 * toggling it stores this class's own choice. Shown to institute admins only: the backend keeps the stored
 * values when anyone else saves the class.
 */
export function BbbHostViewFields({ control, liveSessionSettings }: BbbHostViewFieldsProps) {
    const { t } = useTranslation('studyLibraryScheduleStep1');
    const isAdmin = useMemo(() => isUserAdmin(), []);

    if (!isAdmin) return null;

    return (
        <div className="rounded-lg border border-primary-200 bg-primary-50/30 p-4">
            <div className="flex items-center gap-2">
                <Eye size={16} className="text-primary-500" />
                <h4 className="text-sm font-semibold">{t('bbb.hostView.title')}</h4>
            </div>
            <p className="mb-3 mt-0.5 text-xs text-neutral-500">{t('bbb.hostView.hint')}</p>
            <div className="flex flex-col gap-2">
                {ROWS.map((row) => (
                    <FormField
                        key={row.name}
                        control={control}
                        name={row.name}
                        render={({ field }) => (
                            <FormItem className="flex items-start justify-between gap-3 space-y-0 rounded-md border border-neutral-200 bg-white px-3 py-2">
                                <div>
                                    <FormLabel className="text-sm font-normal">
                                        {t(row.label)}
                                    </FormLabel>
                                    <p className="mt-0.5 text-xs text-neutral-500">{t(row.hint)}</p>
                                </div>
                                <FormControl>
                                    <Switch
                                        checked={
                                            (field.value as boolean | undefined) ??
                                            liveSessionSettings[row.setting] ??
                                            true
                                        }
                                        onCheckedChange={field.onChange}
                                    />
                                </FormControl>
                            </FormItem>
                        )}
                    />
                ))}
            </div>
            <p className="mt-3 text-xs text-neutral-500">{t('bbb.hostView.chatNote')}</p>
        </div>
    );
}
