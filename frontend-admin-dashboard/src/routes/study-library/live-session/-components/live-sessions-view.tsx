import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { CalendarBlank, ListBullets } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import SessionListPage from './sessions-list-page';
import LiveClassesCalendar from './calendar/live-classes-calendar';

type ViewMode = 'list' | 'calendar';

const STORAGE_KEY = 'liveSessionsViewMode';

const readViewMode = (): ViewMode =>
    localStorage.getItem(STORAGE_KEY) === 'calendar' ? 'calendar' : 'list';

/** The live class page: the same classes as a list or on a calendar. */
export default function LiveSessionsView() {
    const { t } = useTranslation('studyLibraryLiveClassesCalendar');
    const [view, setView] = useState<ViewMode>(readViewMode);

    const select = (next: ViewMode) => {
        localStorage.setItem(STORAGE_KEY, next);
        setView(next);
    };

    return (
        <>
            <div className="mb-3 flex justify-end gap-2">
                {(
                    [
                        { mode: 'list', Icon: ListBullets },
                        { mode: 'calendar', Icon: CalendarBlank },
                    ] as const
                ).map(({ mode, Icon }) => (
                    <MyButton
                        key={mode}
                        type="button"
                        scale="small"
                        buttonType={view === mode ? 'primary' : 'secondary'}
                        aria-pressed={view === mode}
                        onClick={() => select(mode)}
                    >
                        <Icon size={16} className="mr-1.5" />
                        {t(`view.${mode}`)}
                    </MyButton>
                ))}
            </div>
            {view === 'list' ? <SessionListPage /> : <LiveClassesCalendar />}
        </>
    );
}
