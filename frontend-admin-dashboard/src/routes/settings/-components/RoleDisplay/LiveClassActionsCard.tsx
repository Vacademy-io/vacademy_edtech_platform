import { Switch } from '@/components/ui/switch';
import { useTranslation } from 'react-i18next';
import {
    DEFAULT_LIVE_CLASS_SCHEDULING_SETTINGS,
    type LiveClassActionSettings,
    type LiveClassSchedulingSettings,
} from '@/types/display-settings';
import { SectionCard } from '@/components/design-system/section-card';

interface LiveClassActionsCardProps {
    settings: LiveClassActionSettings | undefined;
    onChange: (next: LiveClassActionSettings) => void;
    scheduling: LiveClassSchedulingSettings | undefined;
    onSchedulingChange: (next: LiveClassSchedulingSettings) => void;
    /** The role's default when the flag is absent — true for admin, false otherwise. */
    defaultAllowDeletePastSessions: boolean;
}

export const LiveClassActionsCard = ({
    settings,
    onChange,
    scheduling,
    onSchedulingChange,
    defaultAllowDeletePastSessions,
}: LiveClassActionsCardProps) => {
    const { t } = useTranslation('settingsLiveClassActionsCard');
    const schedule = scheduling ?? DEFAULT_LIVE_CLASS_SCHEDULING_SETTINGS;

    const rows = [
        {
            id: 'singleScheduleEnabled',
            checked: schedule.singleScheduleEnabled,
            set: (checked: boolean) =>
                onSchedulingChange({ ...schedule, singleScheduleEnabled: checked }),
        },
        {
            id: 'bulkScheduleEnabled',
            checked: schedule.bulkScheduleEnabled,
            set: (checked: boolean) =>
                onSchedulingChange({ ...schedule, bulkScheduleEnabled: checked }),
        },
        {
            id: 'allowEditSessions',
            checked: settings?.allowEditSessions ?? true,
            set: (checked: boolean) => onChange({ ...settings, allowEditSessions: checked }),
        },
        {
            id: 'allowDeleteSessions',
            checked: settings?.allowDeleteSessions ?? true,
            set: (checked: boolean) => onChange({ ...settings, allowDeleteSessions: checked }),
        },
        {
            id: 'allowDeletePastSessions',
            checked: settings?.allowDeletePastSessions ?? defaultAllowDeletePastSessions,
            set: (checked: boolean) => onChange({ ...settings, allowDeletePastSessions: checked }),
        },
    ];

    return (
        <SectionCard
            title={t('header.title')}
            description={t('header.description')}
            bodyClassName="space-y-2"
        >
            {rows.map((row) => (
                <div key={row.id} className="flex items-center justify-between gap-4 py-3.5">
                    <div>
                        <div className="text-sm font-medium text-neutral-800">
                            {t(`rows.${row.id}.label`)}
                        </div>
                        <div className="mt-0.5 text-caption text-neutral-500">
                            {t(`rows.${row.id}.hint`)}
                        </div>
                    </div>
                    <Switch
                        aria-label={t(`rows.${row.id}.label`)}
                        checked={row.checked}
                        onCheckedChange={row.set}
                    />
                </div>
            ))}
        </SectionCard>
    );
};

export default LiveClassActionsCard;
