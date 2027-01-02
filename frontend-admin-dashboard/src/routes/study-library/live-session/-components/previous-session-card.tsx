import { sanitizeContentHtml } from '@/lib/sanitize-content-html';
import { LiveSession } from '../schedule/-services/utils';
import React, { useMemo, useRef, useState } from 'react';
import { toast } from 'sonner';
import { useTranslation } from 'react-i18next';
import { useNavigate } from '@tanstack/react-router';
import {
    ArrowSquareOut,
    CalendarBlank,
    CircleNotch,
    ClipboardText,
    Clock,
    DotsThree,
    FilmSlate,
    GlobeHemisphereWest,
    ListChecks,
    Trash,
} from '@phosphor-icons/react';
import {
    DropdownMenu,
    DropdownMenuContent,
    DropdownMenuItem,
    DropdownMenuSeparator,
    DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import { MyDialog } from '@/components/design-system/dialog';
import { fetchSessionDetails, SessionDetailsResponse } from '../-hooks/useSessionDetails';
import { MyButton } from '@/components/design-system/button';
import { MyTable } from '@/components/design-system/table';
import { useLiveSessionReport } from '../-hooks/useLiveSessionReport';
import { AttendanceMarkingTable } from './AttendanceMarkingTable';
import {
    attendanceReportColumnsWithCheckbox,
    AttendanceReportTableData,
    ATTENDANCE_REPORT_WIDTH,
} from '../-constants/attendance-report-with-checkbox';
import { LiveSessionReport } from '../-services/utils';
import { codeToWords, formatPercent } from '@/lib/formatters';
import { Meter } from '@/components/design-system/meter';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import {
    getTerminology,
    getTerminologyPlural,
} from '@/components/common/layout-container/sidebar/utils';
import { ContentTerms, RoleTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { formatClockTime, formatMeetingDate, formatTimeRange } from '../-utils/live-sesstions';
import {
    AccessBadge,
    SessionBatches,
    SessionCardFooter,
    SessionCardHeading,
    SessionCardShell,
    SessionMetaItem,
    SessionMetaRow,
    SessionTeacher,
} from './session-card-shell';
import { AiClassBadge } from './ai-class/AiClassBits';
import { AttendanceBulkActions } from './attendance-bulk-actions';
import DeletePastSessionDialog from './delete-past-session-dialog';
import { SendMessageDialog } from '@/routes/manage-students/students-list/-components/students-list/student-list-section/bulk-actions/send-message-dialog';
import { SendEmailDialog } from '@/routes/manage-students/students-list/-components/students-list/student-list-section/bulk-actions/send-email-dialog';
import { useDialogStore } from '@/routes/manage-students/students-list/-hooks/useDialogStore';
import { StudentTable } from '@/types/student-table-types';
import { useSyllabusTrackingGate } from '@/services/syllabus-tracking';
import { ClassSheetDialog } from '@/routes/study-library/courses/course-details/-components/syllabus/ClassSheetDialog';
import { BulkActionInfo } from '@/routes/manage-students/students-list/-types/bulk-actions-types';

interface PreviousSessionCardProps {
    session: LiveSession;
    /** Resolved once per page by the list, so avatars cost one lookup, not one per card. */
    avatarUrlByFileId?: Record<string, string>;
    /** Display Settings → Live Class Actions; resolved once by the list for the viewer's role. */
    canDelete?: boolean;
}

export default function PreviousSessionCard({
    session,
    avatarUrlByFileId,
    canDelete = false,
}: PreviousSessionCardProps) {
    const { t } = useTranslation('studyLibraryPreviousSessionCard');
    const { t: tCard } = useTranslation('studyLibraryLiveSessionCard');
    const [openDialog, setOpenDialog] = useState<boolean>(false);
    const [openDeleteDialog, setOpenDeleteDialog] = useState<boolean>(false);
    // Syllabus tracking: "what did this class cover?" for every batch in it.
    const { enabled: syllabusOn } = useSyllabusTrackingGate();
    const [openCovered, setOpenCovered] = useState<boolean>(false);
    const [scheduledSessionDetails, setScheduleSessionDetails] =
        useState<SessionDetailsResponse | null>(null);
    const [selectedStudentIds, setSelectedStudentIds] = useState<string[]>([]);
    const [selectedStudents, setSelectedStudents] = useState<StudentTable[]>([]);
    // using Sonner toast for notifications
    const navigate = useNavigate();

    const { mutate: fetchReport, data: reportResponse, isPending, error } = useLiveSessionReport();
    const { openBulkSendMessageDialog, openBulkSendEmailDialog } = useDialogStore();

    const fetchSessionDetail = async () => {
        const response = await fetchSessionDetails(session.schedule_id);
        setScheduleSessionDetails(response);
        fetchReport({
            sessionId: session.session_id,
            scheduleId: session.schedule_id,
            accessType: session.access_level,
        });
    };
    const handleOpenDialog = () => {
        fetchSessionDetail();
        setOpenDialog(!openDialog);
    };

    // This card is only for classes that are over, so anyone not marked present counts as absent
    // (there is no "Unmarked" here).
    const attendanceSummary = useMemo(() => {
        if (!reportResponse) {
            return { present: 0, absent: 0, total: 0 };
        }
        const present = reportResponse.filter((r) => r.attendanceStatus === 'PRESENT').length;
        const total = reportResponse.length;
        return { present, absent: total - present, total };
    }, [reportResponse]);

    const presentShare =
        attendanceSummary.total > 0 ? attendanceSummary.present / attendanceSummary.total : 0;

    const convertToReportTableData = (data: LiveSessionReport[]): AttendanceReportTableData[] => {
        return data.map((item, idx) => ({
            index: idx + 1,
            username: item.fullName,
            attendanceStatus: item.attendanceStatus,
            studentId: item.studentId,
            isSelected: selectedStudentIds.includes(item.studentId),
        }));
    };

    const tableData = {
        content: reportResponse ? convertToReportTableData(reportResponse) : [],
        total_pages: 0,
        page_no: 0,
        page_size: 10,
        total_elements: 0,
        last: true,
    };

    // Calculate selection states
    const isAllSelected = reportResponse
        ? selectedStudentIds.length === reportResponse.length
        : false;
    const isIndeterminate =
        selectedStudentIds.length > 0 && selectedStudentIds.length < (reportResponse?.length || 0);

    // Convert LiveSessionReport to StudentTable format
    const convertToStudentTable = (reportData: LiveSessionReport[]): StudentTable[] => {
        return reportData.map((report) => ({
            id: report.studentId,
            username: report.instituteEnrollmentNumber || null,
            user_id: report.studentId,
            email: report.email,
            full_name: report.fullName,
            address_line: '',
            region: null,
            city: '',
            pin_code: '',
            mobile_number: report.mobileNumber,
            date_of_birth: '',
            gender: '',
            fathers_name: '',
            mothers_name: '',
            father_mobile_number: '',
            father_email: '',
            mother_mobile_number: '',
            mother_email: '',
            linked_institute_name: null,
            created_at: '',
            updated_at: '',
            package_session_id: '',
            institute_enrollment_id: report.instituteEnrollmentNumber || '',
            status: 'ACTIVE' as const,
            session_expiry_days: 0,
            institute_id: '',
            country: '',
            expiry_date: 0,
            face_file_id: null,
            parents_email: '',
            parents_mobile_number: '',
            parents_to_mother_email: '',
            parents_to_mother_mobile_number: '',
            destination_package_session_id: '',
            enroll_invite_id: '',
            payment_status: '',
            attendance_percent: 0,
            referral_count: 0,
            custom_fields: {},
        }));
    };

    // Checkbox selection handlers
    const handleSelectStudent = (studentId: string, isSelected: boolean) => {
        if (isSelected) {
            setSelectedStudentIds((prev) => [...prev, studentId]);
        } else {
            setSelectedStudentIds((prev) => prev.filter((id) => id !== studentId));
        }
    };

    const handleSelectAll = () => {
        if (!reportResponse) return;
        const allIds = reportResponse.map((report) => report.studentId);
        setSelectedStudentIds(allIds);
    };

    const handleClearAll = () => {
        setSelectedStudentIds([]);
    };

    const handleSendWhatsApp = () => {
        if (selectedStudents.length === 0) {
            toast.error(t('toast.selectAtLeastOneStudent'));
            return;
        }

        const bulkActionInfo: BulkActionInfo = {
            selectedStudentIds,
            selectedStudents,
            displayText: t('studentsCount', { count: selectedStudents.length }),
        };

        openBulkSendMessageDialog(bulkActionInfo);
    };

    const handleSendEmail = () => {
        if (selectedStudents.length === 0) {
            toast.error(t('toast.selectAtLeastOneStudent'));
            return;
        }

        // Store session ID and schedule ID for attendance context
        localStorage.setItem('currentSessionId', session.session_id);
        localStorage.setItem('currentScheduleId', session.schedule_id);
        console.log('📋 Stored session ID for attendance context:', session.session_id);
        console.log('📋 Stored schedule ID for attendance context:', session.schedule_id);

        const bulkActionInfo: BulkActionInfo = {
            selectedStudentIds,
            selectedStudents,
            displayText: t('studentsCount', { count: selectedStudents.length }),
        };

        openBulkSendEmailDialog(bulkActionInfo);
    };

    // Update selected students when selectedStudentIds changes
    React.useEffect(() => {
        if (reportResponse) {
            const studentTableData = convertToStudentTable(reportResponse);
            const filtered = studentTableData.filter((student) =>
                selectedStudentIds.includes(student.user_id)
            );
            setSelectedStudents(filtered);
        }
    }, [selectedStudentIds, reportResponse]);

    // Focus management for dialog
    React.useEffect(() => {
        if (openDialog && reportResponse && reportResponse.length > 0) {
            // Small delay to ensure the table is rendered
            setTimeout(() => {
                const firstCheckbox = document.querySelector('[role="checkbox"]') as HTMLElement;
                if (firstCheckbox) {
                    firstCheckbox.focus();
                }
            }, 100);
        }
    }, [openDialog, reportResponse]);

    const duration = useMemo(() => {
        if (
            !scheduledSessionDetails?.scheduleStartTime ||
            !scheduledSessionDetails?.scheduleLastEntryTime
        ) {
            return '';
        }

        try {
            const startTime = new Date(`1970-01-01T${scheduledSessionDetails.scheduleStartTime}`);
            const endTime = new Date(`1970-01-01T${scheduledSessionDetails.scheduleLastEntryTime}`);

            if (isNaN(startTime.getTime()) || isNaN(endTime.getTime())) {
                return '';
            }

            const diffMs = endTime.getTime() - startTime.getTime();

            if (diffMs < 0) return '';

            const hours = Math.floor(diffMs / 3600000);
            const minutes = Math.round((diffMs % 3600000) / 60000);

            const parts = [];
            if (hours > 0) {
                parts.push(`${hours} hr`);
            }
            if (minutes > 0) {
                parts.push(`${minutes} min`);
            }
            return parts.join(' ');
        } catch (error) {
            return '';
        }
    }, [scheduledSessionDetails]);

    const cardRef = useRef<HTMLDivElement>(null);

    // MyDialog portals to document.body, but Radix re-bubbles synthetic events
    // through the React tree — so clicks on the dialog's X button, header,
    // footer, or backdrop would otherwise fire this handler and navigate away.
    // Guard by checking the click's DOM target actually lives inside the card.
    const handleCardClick = (e: React.MouseEvent<HTMLDivElement>) => {
        if (!cardRef.current?.contains(e.target as Node)) return;
        navigate({
            to: '/study-library/live-session/view/$sessionId',
            params: { sessionId: session?.session_id || '' },
        });
    };

    const classFacts = [
        {
            label: t('dialog.session'),
            value:
                scheduledSessionDetails?.accessLevel === 'private'
                    ? t('dialog.paidMembers')
                    : t('dialog.openSession'),
        },
        {
            label: t('dialog.occurrence'),
            value: codeToWords(scheduledSessionDetails?.recurrenceType),
        },
        { label: t('dialog.type'), value: codeToWords(scheduledSessionDetails?.accessLevel) },
        { label: t('dialog.duration'), value: duration },
    ];

    const dateLabel = formatMeetingDate(session.meeting_date);
    const timeRangeLabel = formatTimeRange(session.start_time, session.last_entry_time);
    const batchesTerm = getTerminologyPlural(ContentTerms.Batch, SystemTerms.Batch);
    const teacherTerm = getTerminology(RoleTerms.Teacher, SystemTerms.Teacher);
    const liveSessionTerm = getTerminology(ContentTerms.LiveSession, SystemTerms.LiveSession);
    const batchNames = (session.package_session_details ?? [])
        .map((d) => `${d.level_name} ${d.package_name}`.trim())
        .filter(Boolean);
    const goToSession = () =>
        navigate({
            to: '/study-library/live-session/view/$sessionId',
            params: { sessionId: session?.session_id || '' },
        });

    return (
        <SessionCardShell cardRef={cardRef} onClick={handleCardClick}>
            <SessionCardHeading
                title={session.title}
                subtitle={session.subject || null}
                badge={
                    <>
                        <AiClassBadge linkType={session.link_type} />
                        <AccessBadge accessLevel={session.access_level} />
                    </>
                }
                actions={
                    <DropdownMenu>
                        <DropdownMenuTrigger asChild>
                            <MyButton
                                type="button"
                                scale="medium"
                                buttonType="secondary"
                                layoutVariant="icon"
                                aria-label={t('actions.viewDetails', {
                                    term: getTerminology(
                                        ContentTerms.LiveSession,
                                        SystemTerms.LiveSession
                                    ),
                                })}
                            >
                                <DotsThree size={20} />
                            </MyButton>
                        </DropdownMenuTrigger>
                        <DropdownMenuContent align="end" className="w-56">
                            <DropdownMenuItem
                                className="cursor-pointer gap-2"
                                onClick={goToSession}
                            >
                                <ArrowSquareOut size={16} />
                                {t('actions.viewDetails', {
                                    term: getTerminology(
                                        ContentTerms.LiveSession,
                                        SystemTerms.LiveSession
                                    ),
                                })}
                            </DropdownMenuItem>
                            <DropdownMenuItem
                                className="cursor-pointer gap-2"
                                onClick={goToSession}
                            >
                                <FilmSlate size={16} />
                                {t('actions.viewRecordings')}
                            </DropdownMenuItem>
                            {syllabusOn && session.schedule_id ? (
                                <DropdownMenuItem
                                    className="cursor-pointer gap-2"
                                    onClick={() => setOpenCovered(true)}
                                >
                                    <ListChecks size={16} />
                                    Mark what was covered
                                </DropdownMenuItem>
                            ) : null}
                            {canDelete && session.schedule_id ? (
                                <>
                                    <DropdownMenuSeparator />
                                    <DropdownMenuItem
                                        className="cursor-pointer gap-2 text-danger-600 focus:text-danger-600"
                                        onClick={() => setOpenDeleteDialog(true)}
                                    >
                                        <Trash size={16} />
                                        {tCard('actions.deleteSession', { term: liveSessionTerm })}
                                    </DropdownMenuItem>
                                </>
                            ) : null}
                        </DropdownMenuContent>
                    </DropdownMenu>
                }
            />

            <SessionMetaRow>
                <SessionMetaItem
                    icon={<CalendarBlank size={16} />}
                    value={dateLabel ?? session.meeting_date}
                />
                <SessionMetaItem
                    icon={<Clock size={16} />}
                    value={timeRangeLabel ?? session.start_time}
                />
                {session.timezone ? (
                    <SessionMetaItem
                        icon={<GlobeHemisphereWest size={16} />}
                        value={session.timezone}
                    />
                ) : null}
            </SessionMetaRow>

            <SessionCardFooter>
                <div className="flex min-w-0 flex-1 flex-wrap items-center gap-x-8 gap-y-3">
                    <SessionTeacher
                        instructors={session.instructors}
                        label={teacherTerm}
                        unassignedLabel={tCard('meta.teacherUnassigned')}
                        unknownLabel={tCard('meta.teacherUnknown')}
                        avatarUrlByFileId={avatarUrlByFileId}
                    />
                    {batchNames.length ? (
                        <SessionBatches
                            batches={batchNames}
                            maxVisible={2}
                            label={batchesTerm}
                            moreLabel={(count) => tCard('batches.more', { count })}
                            lessLabel={tCard('batches.less')}
                        />
                    ) : null}
                </div>
                <div
                    className="flex shrink-0 flex-col gap-2 sm:flex-row sm:items-center"
                    onClick={(e) => e.stopPropagation()}
                >
                    <MyButton
                        type="button"
                        scale="medium"
                        buttonType="secondary"
                        className="w-full sm:w-auto sm:!min-w-0 sm:px-4"
                        onClick={handleOpenDialog}
                    >
                        <ClipboardText size={16} />
                        {t('actions.viewAttendanceReport')}
                    </MyButton>
                    <MyButton
                        type="button"
                        scale="medium"
                        buttonType="secondary"
                        className="w-full sm:w-auto sm:!min-w-0 sm:px-5"
                        onClick={goToSession}
                    >
                        <ArrowSquareOut size={16} />
                        {tCard('actions.openSession')}
                    </MyButton>
                </div>
            </SessionCardFooter>

            {/* Attendance Report Dialog */}
            <MyDialog
                heading={t('dialog.heading')}
                open={openDialog}
                onOpenChange={handleOpenDialog}
                className="w-[95vw] max-w-4xl sm:w-[80vw]"
            >
                <div className="flex flex-col gap-6 p-4 text-body">
                    <div>
                        <h2 className="text-title text-neutral-900">
                            {scheduledSessionDetails?.title}
                        </h2>
                        <p className="mt-0.5 text-body text-neutral-600">
                            {[
                                formatMeetingDate(scheduledSessionDetails?.meetingDate),
                                formatClockTime(scheduledSessionDetails?.scheduleStartTime),
                            ]
                                .filter(Boolean)
                                .join(' · ')}
                        </p>
                    </div>

                    {/* Basic Details */}
                    <section>
                        <h3 className="mb-2 text-body font-semibold text-neutral-900">
                            {t('dialog.basicClassDetails')}
                        </h3>
                        <dl className="grid grid-cols-2 gap-x-6 gap-y-3 sm:grid-cols-4">
                            {classFacts.map(({ label, value }) => (
                                <div key={label}>
                                    <dt className="text-caption text-neutral-600">{label}</dt>
                                    <dd className="mt-0.5 text-body text-neutral-900 first-letter:uppercase">
                                        {value || '—'}
                                    </dd>
                                </div>
                            ))}
                        </dl>
                    </section>

                    {/* Description */}
                    <section>
                        <h3 className="mb-1 text-body font-semibold text-neutral-900">
                            {t('dialog.description')}
                        </h3>
                        <div className="prose prose-sm max-w-none text-neutral-600">
                            {scheduledSessionDetails?.descriptionHtml ? (
                                <div
                                    dangerouslySetInnerHTML={{
                                        __html: sanitizeContentHtml(
                                            scheduledSessionDetails?.descriptionHtml
                                        ),
                                    }}
                                />
                            ) : (
                                t('dialog.noDescriptionAvailable')
                            )}
                        </div>
                    </section>

                    <section className="flex flex-col gap-3">
                        <h3 className="text-body font-semibold text-neutral-900">
                            {t('dialog.attendance')}
                        </h3>
                        <StatStrip columns={4} compact>
                            <Stat
                                label={t('dialog.participants')}
                                value={attendanceSummary.total}
                            />
                            <Stat
                                label={t('dialog.attendees')}
                                value={attendanceSummary.present}
                                tone="success"
                            />
                            <Stat
                                label={t('dialog.notAttendees')}
                                value={attendanceSummary.absent}
                                tone="danger"
                            />
                            <Stat
                                label={t('dialog.attendancePercentage')}
                                value={formatPercent(presentShare)}
                            />
                        </StatStrip>
                        <Meter
                            value={attendanceSummary.present}
                            max={attendanceSummary.total}
                            tone="success"
                        />
                        {reportResponse && reportResponse.length > 0 && (
                            <AttendanceBulkActions
                                selectedCount={selectedStudentIds.length}
                                selectedStudentIds={selectedStudentIds}
                                selectedStudents={selectedStudents}
                                onReset={handleClearAll}
                                onSendWhatsApp={handleSendWhatsApp}
                                onSendEmail={handleSendEmail}
                            />
                        )}
                        {reportResponse ? (
                            <AttendanceMarkingTable
                                data={reportResponse}
                                sessionId={session.session_id}
                                scheduleId={session.schedule_id}
                                accessType={session.access_level}
                                packageSessionDetails={session.package_session_details}
                                hideSummary
                                unmarkedAsAbsent
                                onSaved={() => {
                                    fetchReport({
                                        sessionId: session.session_id,
                                        scheduleId: session.schedule_id,
                                        accessType: session.access_level,
                                    });
                                }}
                            />
                        ) : isPending ? (
                            <div className="flex items-center justify-center py-8 text-neutral-500">
                                <CircleNotch size={24} className="animate-spin" />
                            </div>
                        ) : null}
                    </section>
                </div>
            </MyDialog>

            {canDelete && session.schedule_id ? (
                <DeletePastSessionDialog
                    open={openDeleteDialog}
                    onOpenChange={setOpenDeleteDialog}
                    scheduleId={session.schedule_id}
                    title={session.title}
                    dateLabel={dateLabel ?? session.meeting_date}
                    timeRangeLabel={timeRangeLabel ?? session.start_time}
                    isRecurring={session.recurrence_type !== 'once'}
                    term={liveSessionTerm}
                />
            ) : null}

            {syllabusOn && session.schedule_id ? (
                <ClassSheetDialog
                    open={openCovered}
                    onOpenChange={setOpenCovered}
                    scheduleId={session.schedule_id}
                />
            ) : null}

            {/* Bulk Action Dialogs */}
            <SendMessageDialog />
            <SendEmailDialog />
        </SessionCardShell>
    );
}
