import { useEffect, useState } from 'react';
import { SessionsEnhancedCounts, type SessionStatusView } from './SessionsEnhancedCounts';
import { useTranslation } from 'react-i18next';
import SessionHeader from './sessionHeader';
import { useSessionData } from '@/services/study-library/session-management/getSessionData';
import { SessionsResponse } from '@/types/study-library/session-types';
import { SessionCard } from './sessionCard';
import { SessionsMatrix } from './SessionsMatrix';
import { useQuery } from '@tanstack/react-query';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import { NoCourseDialog } from '@/components/common/students/no-course-dialog';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { MyButton } from '@/components/design-system/button';
import { DownloadSimple, Info, SquaresFour, Table } from '@phosphor-icons/react';
import {
    getTerminology,
    getTerminologyPlural,
} from '@/components/common/layout-container/sidebar/utils';
import { ContentTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { buildCsv, downloadCsv } from '@/routes/manage-custom-teams/-utils/list-export';
import { EmptyState, ErrorState } from '@/components/design-system/empty-state';
import { SearchField } from '@/components/design-system/search-field';
import { Segmented } from '@/components/design-system/segmented';

type SessionsView = 'cards' | 'matrix';

export function SessionsPage() {
    const { t } = useTranslation('manageInstituteSessionsPage');
    const { data, isLoading, isError } = useQuery({
        ...useSessionData(),
    });
    const [isOpen, setIsOpen] = useState(false);
    const [sessionData, setSessionData] = useState<SessionsResponse>();
    const { getCourseFromPackage, instituteDetails } = useInstituteDetailsStore();
    const [status, setStatus] = useState<SessionStatusView>('all');
    const [search, setSearch] = useState('');
    const [view, setView] = useState<SessionsView>('cards');

    useEffect(() => {
        const courseList = getCourseFromPackage();
        if (courseList.length === 0) {
            setIsOpen(true);
        }
    }, [instituteDetails]);

    useEffect(() => {
        setSessionData(data);
    }, [data]);

    if (isLoading) {
        return <DashboardLoader />;
    }

    const sessionTerm = getTerminology(ContentTerms.Session, SystemTerms.Session);
    const sessionsTerm = getTerminologyPlural(ContentTerms.Session, SystemTerms.Session);
    const courseTerm = getTerminology(ContentTerms.Course, SystemTerms.Course);
    const levelTerm = getTerminology(ContentTerms.Level, SystemTerms.Level);

    // Status + search over the list already loaded; matching a course or level
    // name keeps the whole session card (its other courses stay visible).
    const query = search.trim().toLowerCase();
    const visibleSessions = (sessionData ?? []).filter((s) => {
        if (status === 'active' && s.session.status !== 'ACTIVE') return false;
        if (status === 'inactive' && s.session.status === 'ACTIVE') return false;
        if (!query) return true;
        return (
            s.session.session_name?.toLowerCase().includes(query) ||
            s.packages.some(
                (p) =>
                    p.package_dto.package_name?.toLowerCase().includes(query) ||
                    p.level.some((l) => l.level_dto.level_name?.toLowerCase().includes(query))
            )
        );
    });

    /** One row per course × level × session, from the loaded list (no request). */
    const exportSessions = () => {
        const rows = visibleSessions.flatMap((s) =>
            s.packages.flatMap((p) =>
                p.level.map((l) => [
                    s.session.session_name,
                    s.session.status,
                    s.session.start_date ?? '',
                    p.package_dto.package_name,
                    l.level_dto.level_name,
                    l.package_session_status,
                ])
            )
        );
        downloadCsv(
            buildCsv(
                [
                    sessionTerm,
                    t('csv.status'),
                    t('csv.startDate'),
                    courseTerm,
                    levelTerm,
                    t('csv.levelStatus'),
                ],
                rows
            ),
            `${sessionsTerm}.csv`.replace(/\s+/g, '-')
        );
    };

    const views: Array<[SessionsView, typeof SquaresFour, string]> = [
        ['cards', SquaresFour, t('view.cards')],
        ['matrix', Table, t('view.matrix', { course: courseTerm, session: sessionTerm })],
    ];

    return (
        <div className="flex flex-col gap-5">
            <SessionHeader
                actions={
                    sessionData?.length ? (
                        <MyButton
                            buttonType="secondary"
                            scale="large"
                            className="gap-2"
                            onClick={exportSessions}
                        >
                            <DownloadSimple size={18} />
                            {t('export')}
                        </MyButton>
                    ) : null
                }
            />
            <SessionsEnhancedCounts sessions={sessionData} status={status} onStatus={setStatus} />
            {isError ? (
                <ErrorState title={t('fetchError')} />
            ) : sessionData?.length ? (
                <>
                    <div className="flex flex-col gap-3 lg:flex-row lg:items-center">
                        <SearchField
                            value={search}
                            onChange={(e) => setSearch(e.target.value)}
                            placeholder={t('searchPlaceholder', {
                                session: sessionTerm.toLocaleLowerCase(),
                                course: courseTerm.toLocaleLowerCase(),
                                level: levelTerm.toLocaleLowerCase(),
                            })}
                        />
                        <Segmented
                            size="small"
                            value={view}
                            onChange={setView}
                            options={views.map(([value, ViewIcon, label]) => ({
                                value: value,
                                label: label,
                                icon: ViewIcon,
                            }))}
                        />
                    </div>
                    {visibleSessions.length === 0 ? (
                        <EmptyState
                            title={t('noMatches', { sessions: sessionsTerm.toLocaleLowerCase() })}
                            action={
                                <MyButton
                                    buttonType="secondary"
                                    scale="medium"
                                    onClick={() => {
                                        setSearch('');
                                        setStatus('all');
                                    }}
                                >
                                    {t('clearFilters')}
                                </MyButton>
                            }
                        />
                    ) : view === 'matrix' ? (
                        <SessionsMatrix sessions={visibleSessions} />
                    ) : (
                        <div className="flex flex-col gap-4 text-neutral-600">
                            {visibleSessions.map((session) => (
                                <SessionCard key={session.session.id} data={session} />
                            ))}
                        </div>
                    )}
                    <div className="flex items-start gap-2 text-neutral-600">
                        <Info size={16} className="mt-px shrink-0" />
                        <p className="text-caption">
                            {t('deleteNote', {
                                session: sessionTerm.toLocaleLowerCase(),
                                batches: getTerminologyPlural(
                                    ContentTerms.Batch,
                                    SystemTerms.Batch
                                ).toLocaleLowerCase(),
                            })}
                        </p>
                    </div>
                </>
            ) : (
                <EmptyState title={t('noSessionsFound')} />
            )}
            <NoCourseDialog
                isOpen={isOpen}
                setIsOpen={setIsOpen}
                type={t('noCourseDialog.type')}
                content={t('noCourseDialog.content')}
            />
        </div>
    );
}
