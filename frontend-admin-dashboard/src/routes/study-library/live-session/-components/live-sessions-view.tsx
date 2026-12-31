import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Plus } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import SessionListPage from './sessions-list-page';
import LiveClassesCalendar from './calendar/live-classes-calendar';
import { PageHeader } from '@/components/design-system/page-header';
import { Segmented } from '@/components/design-system/segmented';
import { useNavigate } from '@tanstack/react-router';
import { SettingsQuickAccessButton } from '@/components/settings/quick-access/SettingsQuickAccessButton';
import { SettingsTabs } from '@/routes/settings/-constants/terms';
import { useLiveSessionSettings } from '@/hooks/useLiveSessionSettings';
import { getTerminologyPlural } from '@/components/common/layout-container/sidebar/utils';
import { ContentTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';

type ViewMode = 'list' | 'calendar';

const STORAGE_KEY = 'liveSessionsViewMode';

const readViewMode = (): ViewMode =>
    localStorage.getItem(STORAGE_KEY) === 'calendar' ? 'calendar' : 'list';

/** The live class page: the same classes as a list or on a calendar. */
export default function LiveSessionsView() {
    const { t } = useTranslation('studyLibraryLiveClassesCalendar');
    const { t: tList } = useTranslation('studyLibrarySessionsListPage');
    const navigate = useNavigate();
    const { settings: scheduling, isLoading: schedulingLoading } = useLiveSessionSettings();
    const canSchedule =
        !schedulingLoading && (scheduling.singleScheduleEnabled || scheduling.bulkScheduleEnabled);
    const [view, setView] = useState<ViewMode>(readViewMode);

    const select = (next: ViewMode) => {
        localStorage.setItem(STORAGE_KEY, next);
        setView(next);
    };

    return (
        <div className="flex flex-col gap-4">
            <PageHeader
                title={getTerminologyPlural(ContentTerms.LiveSession, SystemTerms.LiveSession)}
                actions={
                    <>
                        <Segmented
                            label={t('view.label', { defaultValue: 'View' })}
                            value={view}
                            onChange={select}
                            options={[
                                { value: 'list', label: t('view.list') },
                                { value: 'calendar', label: t('view.calendar') },
                            ]}
                        />
                        <SettingsQuickAccessButton
                            settingsKey={SettingsTabs.LiveSession}
                            label={tList('settingsButtonLabel')}
                        />
                        {canSchedule && (
                            <MyButton
                                buttonType="primary"
                                onClick={() =>
                                    navigate({ to: '/study-library/live-session/schedule' })
                                }
                            >
                                <Plus size={16} />
                                {tList('scheduleButton')}
                            </MyButton>
                        )}
                    </>
                }
            />
            {view === 'list' ? <SessionListPage /> : <LiveClassesCalendar />}
        </div>
    );
}
