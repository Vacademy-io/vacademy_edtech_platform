import React from 'react';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { Plus, PencilSimpleLine, DownloadSimple } from '@phosphor-icons/react';
import { useNavigate } from '@tanstack/react-router';
import { useDashboardSessionsForRole } from '../-hooks/useDashboardSources';
import { getRolesForCurrentInstitute } from '@/lib/auth/instituteUtils';
import { useLiveSessionStore } from '@/routes/study-library/live-session/schedule/-store/sessionIdstore';
import {
    getSessionBySessionId,
    LiveSession,
    LiveSessionReport,
    UpcomingSessionDay,
} from '@/routes/study-library/live-session/-services/utils';
import {
    deleteLiveSession,
    createLiveSessionStep2,
} from '@/routes/study-library/live-session/schedule/-services/utils';
import { format } from 'date-fns';
import { useQueryClient } from '@tanstack/react-query';
import {
    fetchSessionDetails,
    SessionDetailsResponse,
} from '@/routes/study-library/live-session/-hooks/useSessionDetails';
import { AiClassBadge } from '@/routes/study-library/live-session/-components/ai-class/AiClassBits';
import { isAiClassLinkType } from '@/routes/study-library/live-session/-utils/ai-class';
import { useLiveSessionReport } from '@/routes/study-library/live-session/-hooks/useLiveSessionReport';
import {
    buildRegistrationColumns,
    REGISTRATION_WIDTH,
    RegistrationTableData,
} from '@/routes/study-library/live-session/-constants/reportTable';
import { MyTable } from '@/components/design-system/table';
import { MyDialog } from '@/components/design-system/dialog';
import {
    DropdownMenu,
    DropdownMenuTrigger,
    DropdownMenuContent,
    DropdownMenuItem,
} from '@/components/ui/dropdown-menu';
import { DotsThreeVertical } from '@phosphor-icons/react';
import Papa from 'papaparse';
import { toast } from 'sonner';
import { Tabs, TabsList, TabsTrigger, TabsContent } from '@/components/ui/tabs';
import {
    buildReportColumns,
    REPORT_WIDTH,
    ReportTableData,
} from '@/routes/study-library/live-session/-constants/reportTable';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import EditLiveLinkDialog from './EditLiveLinkDialog';
import { getTerminologyPlural } from '@/components/common/layout-container/sidebar/utils';
import { ContentTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { useLiveClassActionVisibility } from '@/lib/display-settings/live-class-actions';
import { useLiveSessionSettings } from '@/hooks/useLiveSessionSettings';
import { CardLink } from '@/components/design-system/card-link';
import { EmptyState } from '@/components/design-system/empty-state';
import { SectionCard } from '@/components/design-system/section-card';
import { formatDay } from '@/lib/formatters';

interface LiveClassesWidgetProps {
    instituteId: string;
}

const LiveClassesWidget: React.FC<LiveClassesWidgetProps> = ({ instituteId }) => {
    const { t } = useTranslation('dashboardLiveClassesWidget');
    const { t: tEditLink } = useTranslation('dashboardEditLiveLinkDialog');
    // Column headers are translated, so the definitions are built from the
    // report-table namespace (same pattern as live-session-card).
    const { t: tReportTable } = useTranslation('studyLibraryLiveSessionReportTable');
    const registrationColumns = buildRegistrationColumns(tReportTable);
    const reportColumns = buildReportColumns(tReportTable);
    const navigate = useNavigate();
    const { canEditSessions, canDeleteSessions } = useLiveClassActionVisibility();
    const { settings: schedulingSettings, isLoading: schedulingLoading } = useLiveSessionSettings();
    const canSchedule =
        !schedulingLoading &&
        (schedulingSettings.singleScheduleEnabled || schedulingSettings.bulkScheduleEnabled);
    // Shared with the KPI band's "classes today" so the list is fetched once per load.
    // A teacher (not an admin) sees their own classes here, not the whole institute's.
    const ownOnly = React.useMemo(() => {
        const roles = getRolesForCurrentInstitute();
        return roles.includes('TEACHER') && !roles.includes('ADMIN');
        // eslint-disable-next-line react-hooks/exhaustive-deps -- re-read on institute switch
    }, [instituteId]);
    const { data: upcomingData } = useDashboardSessionsForRole(instituteId, ownOnly);
    const queryClient = useQueryClient();
    const {
        mutateAsync: fetchReport,
        data: reportData,
        isPending: reportLoading,
        error: reportError,
    } = useLiveSessionReport();

    // State and handlers for two-tab participant details dialog
    const [selectedTab, setSelectedTab] = React.useState<string>('Registration');
    const [isRegistrationExporting, setIsRegistrationExporting] = React.useState<boolean>(false);
    const [isAttendanceExporting, setIsAttendanceExporting] = React.useState<boolean>(false);

    const handleTabChange = (value: string) => {
        setSelectedTab(value);
    };

    const convertToRegistrationTableData = (data: LiveSessionReport[]): RegistrationTableData[] =>
        data.map((item, idx) => ({
            index: idx + 1,
            username: item.fullName,
            phoneNumber: item.mobileNumber,
            email: item.email,
        }));

    const tableData = {
        content: reportData ? convertToRegistrationTableData(reportData) : [],
        total_pages: 0,
        page_no: 0,
        page_size: 10,
        total_elements: 0,
        last: true,
    };

    const convertToAttendanceTableData = (data: LiveSessionReport[]): ReportTableData[] =>
        data.map((item, idx) => ({
            index: idx + 1,
            username: item.fullName,
            attendanceStatus: item.attendanceStatus,
        }));

    const tableAttendanceData = {
        content: reportData ? convertToAttendanceTableData(reportData) : [],
        total_pages: 0,
        page_no: 0,
        page_size: 10,
        total_elements: 0,
        last: true,
    };

    const handleExportRegistration = () => {
        setIsRegistrationExporting(true);
        const csv = Papa.unparse(tableData.content);
        const blob = new Blob([csv], { type: 'text/csv;charset=utf-8;' });
        const url = URL.createObjectURL(blob);
        const link = document.createElement('a');
        link.href = url;
        link.setAttribute(
            'download',
            `registrations_session_${activeDetails?.sessionId || ''}.csv`
        );
        document.body.appendChild(link);
        link.click();
        document.body.removeChild(link);
        URL.revokeObjectURL(url);
        setIsRegistrationExporting(false);
        toast.success(t('csvExport.registrationsDownloaded'));
    };

    const handleExportAttendance = () => {
        setIsAttendanceExporting(true);
        const csvData = tableAttendanceData.content.map((item) => ({
            index: item.index,
            username: item.username,
            attendanceStatus:
                item.attendanceStatus === 'PRESENT'
                    ? t('csvExport.attendanceStatus.present')
                    : item.attendanceStatus === 'ABSENT'
                      ? t('csvExport.attendanceStatus.absent')
                      : t('csvExport.attendanceStatus.unmarked'),
        }));
        const csv = Papa.unparse(csvData);
        const blob = new Blob([csv], { type: 'text/csv;charset=utf-8;' });
        const url = URL.createObjectURL(blob);
        const link = document.createElement('a');
        link.href = url;
        link.setAttribute('download', `attendance_session_${activeDetails?.sessionId || ''}.csv`);
        document.body.appendChild(link);
        link.click();
        document.body.removeChild(link);
        URL.revokeObjectURL(url);
        setIsAttendanceExporting(false);
        toast.success(t('csvExport.attendanceDownloaded'));
    };

    const [dialogOpen, setDialogOpen] = React.useState(false);
    const [activeDetails, setActiveDetails] = React.useState<SessionDetailsResponse | null>(null);
    const sessions: LiveSession[] = upcomingData ? upcomingData.flatMap((day) => day.sessions) : [];
    const sessionsToShow = sessions.slice(0, 2);
    const remainingCount = sessions.length > 2 ? sessions.length - 2 : 0;
    const liveTerm = getTerminologyPlural(ContentTerms.LiveSession, SystemTerms.LiveSession);
    const iconButton =
        'flex size-8 shrink-0 items-center justify-center rounded-md text-neutral-500 transition-colors hover:bg-neutral-100 hover:text-neutral-900 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring';
    const { clearSessionId, clearStep1Data } = useLiveSessionStore();

    // Delete confirmation state
    const [openDeleteDialog, setOpenDeleteDialog] = React.useState(false);
    const [currentSession, setCurrentSession] = React.useState<LiveSession | null>(null);

    // Dialog state for editing link
    const [editLinkDialogOpen, setEditLinkDialogOpen] = React.useState(false);
    const [sessionToEdit, setSessionToEdit] = React.useState<LiveSession | null>(null);

    // Dropdown delete item -> open simple confirm
    const handleDeleteClick = (session: LiveSession, e: React.MouseEvent) => {
        e.stopPropagation();
        setCurrentSession(session);
        setOpenDeleteDialog(true);
    };

    const handleViewRegistrations = async (session: LiveSession) => {
        try {
            const details = await fetchSessionDetails(session.schedule_id);
            setActiveDetails(details);
            await fetchReport({
                sessionId: session.session_id,
                scheduleId: session.schedule_id,
                accessType: session.access_level,
            });
            setDialogOpen(true);
        } catch (error) {
            console.error('Error loading registration details:', error);
        }
    };

    const handleAdd = () => {
        clearSessionId();
        clearStep1Data();
        navigate({ to: '/study-library/live-session/schedule/step1' });
    };

    // Override handleEdit to open the edit link dialog
    const handleEdit = (session: LiveSession) => {
        setSessionToEdit(session);
        setEditLinkDialogOpen(true);
    };

    // Handler for link update
    const handleUpdateLink = async (newLink: string) => {
        if (!sessionToEdit) return;
        try {
            // Fetch full session details to get schedule info
            const details = await getSessionBySessionId(sessionToEdit.session_id);
            const schedule = details.schedule;
            // Call step2 API to update join_link
            await createLiveSessionStep2({
                session_id: sessionToEdit.session_id,
                access_type: schedule.access_type,
                package_session_ids: schedule.package_session_ids,
                deleted_package_session_ids: [],
                join_link: newLink,
                added_notification_actions: [],
                updated_notification_actions: [],
                deleted_notification_action_ids: [],
                added_fields: [],
                updated_fields: [],
                deleted_field_ids: [],
            });
            // Optimistically update upcoming sessions cache so the widget shows the new link immediately
            queryClient.setQueryData<UpcomingSessionDay[]>(
                ['upcomingSessions', instituteId],
                (oldData) => {
                    if (!oldData) return oldData;
                    return oldData.map((day: UpcomingSessionDay) => ({
                        ...day,
                        sessions: day.sessions.map((sess: LiveSession) =>
                            sess.session_id === sessionToEdit.session_id
                                ? { ...sess, meeting_link: newLink }
                                : sess
                        ),
                    }));
                }
            );
            setEditLinkDialogOpen(false);
            setSessionToEdit(null);
        } catch (error) {
            console.error('Error updating live class link:', error);
        }
    };

    const handleDelete = async (e: React.MouseEvent, type: 'session' | 'schedule') => {
        e.stopPropagation();
        if (currentSession) {
            try {
                await deleteLiveSession([currentSession.session_id], type);
                queryClient.invalidateQueries({ queryKey: ['liveSessions', instituteId] });
                queryClient.invalidateQueries({ queryKey: ['upcomingSessions', instituteId] });
                setOpenDeleteDialog(false);
                setCurrentSession(null);
            } catch (error) {
                console.error('Error deleting session:', error);
            }
        }
    };

    return (
        <SectionCard
            title={liveTerm}
            description={
                sessions.length > 0
                    ? t('header.upcomingSessionsCount', { count: sessions.length })
                    : t('header.noUpcomingSessions')
            }
            actions={
                canSchedule && (
                    <MyButton
                        type="button"
                        scale="small"
                        layoutVariant="default"
                        buttonType="secondary"
                        onClick={handleAdd}
                    >
                        <Plus size={14} />
                        {t('header.addButton')}
                    </MyButton>
                )
            }
            className="w-full"
        >
            {sessionsToShow.length === 0 ? (
                <EmptyState
                    compact
                    title={t('emptyState.noSessionsScheduledYet', { term: liveTerm.toLowerCase() })}
                />
            ) : (
                <ul className="-my-3 flex flex-col divide-y divide-neutral-100">
                    {sessionsToShow.map((session) => (
                        <li key={session.session_id} className="flex items-start gap-3 py-3">
                            <div className="flex w-20 shrink-0 flex-col">
                                <span className="text-body font-semibold tabular-nums text-neutral-900">
                                    {format(
                                        new Date(`${session.meeting_date}T${session.start_time}`),
                                        'h:mm a'
                                    )}
                                </span>
                                <span className="text-caption text-neutral-500">
                                    {formatDay(session.meeting_date, { short: true })}
                                </span>
                            </div>
                            <div className="flex min-w-0 flex-1 flex-col gap-0.5">
                                <span className="text-body font-medium text-neutral-900">
                                    {session.title}
                                </span>
                                {/* An AI class has no link to show or change. */}
                                {isAiClassLinkType(session.link_type) ? (
                                    <AiClassBadge linkType={session.link_type} />
                                ) : (
                                    <span
                                        className="select-all truncate text-caption text-neutral-500"
                                        title={session.meeting_link}
                                    >
                                        {session.meeting_link}
                                    </span>
                                )}
                            </div>
                            {canEditSessions && !isAiClassLinkType(session.link_type) && (
                                <button
                                    type="button"
                                    onClick={() => handleEdit(session)}
                                    aria-label={tEditLink('heading')}
                                    title={tEditLink('heading')}
                                    className={iconButton}
                                >
                                    <PencilSimpleLine size={16} />
                                </button>
                            )}
                            <DropdownMenu>
                                <DropdownMenuTrigger asChild>
                                    <button
                                        type="button"
                                        aria-label={session.title}
                                        className={iconButton}
                                    >
                                        <DotsThreeVertical size={18} />
                                    </button>
                                </DropdownMenuTrigger>
                                <DropdownMenuContent align="end">
                                    <DropdownMenuItem
                                        onClick={(e) => {
                                            e.stopPropagation();
                                            handleViewRegistrations(session);
                                        }}
                                    >
                                        {t('sessionCard.viewParticipantDetails')}
                                    </DropdownMenuItem>
                                    {canDeleteSessions && (
                                        <DropdownMenuItem
                                            className="text-danger-600 focus:text-danger-700"
                                            onClick={(e) => handleDeleteClick(session, e)}
                                        >
                                            {t('sessionCard.deleteSession')}
                                        </DropdownMenuItem>
                                    )}
                                </DropdownMenuContent>
                            </DropdownMenu>
                        </li>
                    ))}
                    {remainingCount > 0 && (
                        <li className="py-3">
                            <CardLink href="/study-library/live-session">
                                {t('moreCount', { count: remainingCount })}
                            </CardLink>
                        </li>
                    )}
                </ul>
            )}

            {/* Participant details dialog */}
            <MyDialog
                open={dialogOpen}
                onOpenChange={setDialogOpen}
                heading={t('participantDialog.heading')}
                className="w-dialog-xl"
            >
                <div className="flex h-full flex-col gap-3 p-2 text-sm sm:p-4">
                    <div className="mt-2 h-full rounded-lg sm:mt-4">
                        <Tabs value={selectedTab} onValueChange={handleTabChange}>
                            <div className="flex flex-row justify-between">
                                <TabsList variant="line">
                                    <TabsTrigger
                                        key={'Registration'}
                                        value={'Registration'} className="gap-1 sm:gap-1.5"
                                    >
                                        {t('participantDialog.tabs.registeredUsers')}
                                    </TabsTrigger>
                                    <TabsTrigger
                                        key={'Attendance'}
                                        value={'Attendance'} className="gap-1 sm:gap-1.5"
                                    >
                                        {t('participantDialog.tabs.attendance')}
                                    </TabsTrigger>
                                </TabsList>
                            </div>

                            <TabsContent value={'Registration'} className="space-y-2 sm:space-y-4">
                                {reportLoading ? (
                                    <DashboardLoader />
                                ) : (
                                    <>
                                        <div className="flex flex-col gap-2 sm:flex-row sm:items-center sm:justify-between">
                                            <h3 className="mb-1 text-base font-semibold sm:mb-2 sm:text-lg">
                                                {t('participantDialog.registration.title')}
                                            </h3>
                                            <MyButton
                                                type="button"
                                                scale="large"
                                                buttonType="secondary"
                                                className="flex w-full items-center justify-center font-medium sm:w-auto"
                                                onClick={handleExportRegistration}
                                            >
                                                {isRegistrationExporting ? (
                                                    <DashboardLoader />
                                                ) : (
                                                    <>
                                                        <DownloadSimple
                                                            size={16}
                                                            className="mr-1 sm:mr-2 sm:size-5"
                                                        />
                                                        {t('participantDialog.registration.exportButton')}
                                                    </>
                                                )}
                                            </MyButton>
                                        </div>
                                        <MyTable<RegistrationTableData>
                                            data={tableData}
                                            columns={registrationColumns}
                                            isLoading={reportLoading}
                                            error={reportError as Error | null}
                                            columnWidths={REGISTRATION_WIDTH}
                                            currentPage={1}
                                            className={`!h-[60vh] !w-full sm:!h-[70%]` /* design-lint-ignore: viewport-relative table height inside dialog tab, no fixed-size token fits a scrollable table area */}
                                        />
                                    </>
                                )}
                            </TabsContent>
                            <TabsContent value={'Attendance'} className="space-y-2 sm:space-y-4">
                                {reportLoading ? (
                                    <DashboardLoader />
                                ) : (
                                    <>
                                        <div className="flex flex-col gap-2 sm:flex-row sm:items-center sm:justify-between">
                                            <h3 className="mb-1 text-base font-semibold sm:mb-2 sm:text-lg">
                                                {t('participantDialog.attendance.title')}
                                            </h3>
                                            <MyButton
                                                type="button"
                                                scale="large"
                                                buttonType="secondary"
                                                className="flex w-full items-center justify-center font-medium sm:w-auto"
                                                onClick={handleExportAttendance}
                                            >
                                                {isAttendanceExporting ? (
                                                    <DashboardLoader />
                                                ) : (
                                                    <>
                                                        <DownloadSimple
                                                            size={16}
                                                            className="mr-1 sm:mr-2 sm:size-5"
                                                        />
                                                        {t('participantDialog.attendance.exportButton')}
                                                    </>
                                                )}
                                            </MyButton>
                                        </div>
                                        <MyTable<ReportTableData>
                                            data={tableAttendanceData}
                                            columns={reportColumns}
                                            isLoading={reportLoading}
                                            error={reportError as Error | null}
                                            columnWidths={REPORT_WIDTH}
                                            currentPage={1}
                                            className={`!h-[60vh] !w-full sm:!h-[70%]` /* design-lint-ignore: viewport-relative table height inside dialog tab, no fixed-size token fits a scrollable table area */}
                                        />
                                    </>
                                )}
                            </TabsContent>
                        </Tabs>
                    </div>
                </div>
            </MyDialog>

            {/* Confirm delete dialog */}
            <MyDialog
                heading={t('deleteDialog.heading')}
                open={openDeleteDialog}
                onOpenChange={() => setOpenDeleteDialog(!openDeleteDialog)}
                className="w-dialog-md max-w-md sm:w-fit sm:max-w-4xl"
            >
                <div className="flex h-full flex-col gap-3 p-3 sm:p-4">
                    <div className="text-sm sm:text-lg">
                        {t('deleteDialog.confirmMessage')}
                    </div>
                    <div className="flex flex-col gap-2 sm:flex-row sm:items-center sm:justify-between sm:gap-4">
                        <MyButton
                            onClick={(e) => {
                                handleDelete(e, 'session');
                            }}
                            className="w-full sm:w-auto"
                        >
                            {t('deleteDialog.yes')}
                        </MyButton>
                        <MyButton
                            onClick={(e) => {
                                handleDelete(e, 'schedule');
                            }}
                            className="w-full sm:w-auto"
                        >
                            {t('deleteDialog.no')}
                        </MyButton>
                    </div>
                </div>
            </MyDialog>

            <EditLiveLinkDialog
                open={editLinkDialogOpen}
                onOpenChange={setEditLinkDialogOpen}
                currentLink={sessionToEdit?.meeting_link || ''}
                onUpdate={handleUpdateLink}
            />
        </SectionCard>
    );
};

export default LiveClassesWidget;
