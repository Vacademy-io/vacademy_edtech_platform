import { sanitizeContentHtml } from '@/lib/sanitize-content-html';
import { createFileRoute, useNavigate } from '@tanstack/react-router';
import { useEffect, useState, useMemo, useCallback, useRef } from 'react';
import { useMutation, useQuery } from '@tanstack/react-query';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { BASE_URL } from '@/constants/urls';
import { getPublicUrl } from '@/services/upload_file';
import { useLiveSessionSettings } from '@/hooks/useLiveSessionSettings';
import { useLiveClassActionVisibility } from '@/lib/display-settings/live-class-actions';
import { getSessionBySessionId, getLiveSessionReport, getScheduleRecordings, syncRecordingsFromBbb, syncRecordingsToS3, syncGoogleRecordings, processRecording, getTranscriptionStatus, getZoomProvisionStatus, provisionZoomNow, type ZoomProvisionStatus } from '../-services/utils';
import type { SessionBySessionIdResponse, LiveSessionReport, MeetingRecording, RecordingTranscriptionStatus, TranscriptStatus, AssessmentArtifact } from '../-services/utils';
import { CreateAssessmentFromRecordingModal } from '../-components/CreateAssessmentFromRecordingModal';
import { TranscriptActionsDialog } from '../-components/TranscriptActionsDialog';
import { ToolCostConfirmDialog } from '@/components/common/ai-credits/ToolCostConfirmDialog';
import { useToolCostPreview } from '@/components/common/ai-credits/useToolCostPreview';
import { enqueueYoutubeUpload, getYoutubeDefaults } from '@/routes/settings/-services/youtube-integration-service';
import { AttendanceMarkingTable } from '../-components/AttendanceMarkingTable';
import { FeedbackStats } from './-components/FeedbackStats';
import { useTranslation } from 'react-i18next';
import { AiClassSection, MeetingAiClassSection } from './-components/ai-class/AiClassSection';
import { PlatformName } from '../-components/ai-class/AiClassBits';
import { isAiClassLinkType, meetingAiOf } from '../-utils/ai-class';
// Migrated from lucide-react to @phosphor-icons/react per design-system
// governance (`docs/design-system/06-governance.md` — banned-icon-library
// rule). Phosphor uses slightly different names for some glyphs, so
// `as`-aliases keep all existing usage sites untouched.
import {
    Link as Link2,
    MonitorPlay,
    WarningCircle,
    PencilSimple as Edit,
    Copy,
    ShareNetwork as Share2,
    List,
    Calendar as CalendarIcon,
    VideoCamera as Video,
    Play,
    DownloadSimple as Download,
    ArrowsClockwise as RefreshCw,
    CloudArrowDown as CloudDownload,
    Warning as AlertTriangle,
    FileAudio,
    Translate as Languages,
} from '@phosphor-icons/react';
import { AiMark } from '@/components/design-system/ai-mark';
import { cn } from '@/lib/utils';
import { SessionCalendarView } from '../-components/session-calendar-view';
import { format, addMinutes, isAfter, isBefore } from 'date-fns';
import { formatInTimeZone, fromZonedTime } from 'date-fns-tz';
import { MyButton } from '@/components/design-system/button';
import { useLiveSessionStore } from '../schedule/-store/sessionIdstore';
import { useSessionDetailsStore } from '../-store/useSessionDetailsStore';
import { toast } from 'sonner';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { Skeleton } from '@/components/ui/skeleton';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Textarea } from '@/components/ui/textarea';
import {
    Accordion,
    AccordionContent,
    AccordionItem,
    AccordionTrigger,
} from '@/components/ui/accordion';
import {
    Table,
    TableBody,
    TableCell,
    TableHead,
    TableHeader,
    TableRow,
} from '@/components/ui/table';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { StreamingPlatform } from '../-constants/enums';
import { useHostJoin } from '../-hooks/useHostJoin';
import { EarlyStartDialog, type EarlyStart } from '../-components/early-start-dialog';
import {
    classStartInstant,
    getSessionJoinLink,
    isTooEarlyToHost,
} from '../-utils/live-sesstions';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import {
    AssignedTeacherCard,
    AttendanceStatTiles,
    ClassTimeRow,
    DefaultClassFacts,
    Fact,
    LinkedBatchesCard,
    SessionTimePill,
} from './-components/SessionDetailCards';
import { hasAssignedTeacher } from '../-components/session-card-shell';
import { getTerminology, getTerminologyPlural } from '@/components/common/layout-container/sidebar/utils';
import { ContentTerms, RoleTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { AddRecordingToCourseCard } from '../-components/content-linking/AddRecordingToCourseCard';
import { ClassMaterialsCard } from '../-components/content-linking/ClassMaterialsCard';
import { RecordingDriveUploadAction } from '../-components/RecordingDriveUploadAction';
import type { DestinationBatch } from '../-components/content-linking/SessionContentDestinationPicker';
import { CardLink } from '@/components/design-system/card-link';
import { EmptyState } from '@/components/design-system/empty-state';
import { PageHeader } from '@/components/design-system/page-header';
import { MyPagination } from '@/components/design-system/pagination';
import { SectionCard } from '@/components/design-system/section-card';
import { Segmented } from '@/components/design-system/segmented';
import { StatStripSkeleton } from '@/components/design-system/stat-strip';
import { StatusPill } from '@/components/design-system/status-chips';
import { formatDate, formatDateTime, formatDay } from '@/lib/formatters';

export const Route = createFileRoute('/study-library/live-session/view/$sessionId')({
    component: ViewLiveSession,
});

interface GroupedSchedule {
    date: string;
    sessions: Array<{
        time: string;
        duration: string | number;
        link: string;
        id: string;
        status?: 'live' | 'upcoming' | 'past';
        startDate?: Date;
        default_class_link?: string | null;
        defaultClassName?: string | null;
        learner_button_config?: {
            text: string;
            url: string;
            background_color: string;
            text_color: string;
            visible: boolean;
        } | null;
        recordings?: MeetingRecording[];
    }>;
}

function ViewLiveSession() {
    const { sessionId } = Route.useParams();
    const navigate = useNavigate();
    // Institute-level "LMS Connection" toggles gate the recording→course and
    // class-materials entry points on this page.
    const { settings: instituteLiveSessionSettings } = useLiveSessionSettings();
    const { canEditSessions } = useLiveClassActionVisibility();
    const [sessionData, setSessionData] = useState<SessionBySessionIdResponse | null>(null);
    const [loading, setLoading] = useState(true);
    const [error, setError] = useState<string | null>(null);
    const [thumbnailUrl, setThumbnailUrl] = useState<string | null>(null);
    const [coverUrl, setCoverUrl] = useState<string | null>(null);
    const [viewMode, setViewMode] = useState<'list' | 'calendar'>('calendar');
    const [selectedDate, setSelectedDate] = useState<Date | undefined>(new Date());
    const [currentPage, setCurrentPage] = useState(1);
    const itemsPerPage = 10;

    const { setSessionId, setIsEdit } = useLiveSessionStore();
    const { setSessionDetails } = useSessionDetailsStore();
    const [attendanceData, setAttendanceData] = useState<LiveSessionReport[] | null>(null);
    const [attendanceLoading, setAttendanceLoading] = useState(false);
    const [selectedScheduleForAttendance, setSelectedScheduleForAttendance] = useState<string | null>(null);
    const [recordingUrls, setRecordingUrls] = useState<Record<string, string>>({});
    const [refreshedRecordings, setRefreshedRecordings] = useState<Record<string, MeetingRecording[]>>({});
    const [isRefreshing, setIsRefreshing] = useState(false);
    const [isSyncing, setIsSyncing] = useState(false);

    const instituteId = getCurrentInstituteId() ?? '';
    const { data: youtubeDefaults } = useQuery({
        queryKey: ['youtube-defaults', instituteId],
        queryFn: () => getYoutubeDefaults(instituteId),
        enabled: !!instituteId,
    });
    const youtubeFeatureEnabled = youtubeDefaults?.featureEnabled ?? false;

    useEffect(() => {
        const fetchSessionDetails = async () => {
            try {
                setLoading(true);
                const data = await getSessionBySessionId(sessionId);
                setSessionData(data);
            } catch (err) {
                console.error('Error fetching session details:', err);
                setError('Failed to load session details');
            } finally {
                setLoading(false);
            }
        };

        fetchSessionDetails();
    }, [sessionId]);

    useEffect(() => {
        const fetchMediaUrls = async () => {
            if (sessionData?.schedule) {
                if (sessionData.schedule.thumbnail_file_id) {
                    try {
                        const url = await getPublicUrl(sessionData.schedule.thumbnail_file_id);
                        setThumbnailUrl(url);
                    } catch (e) {
                        console.error('Failed to load thumbnail url', e);
                    }
                }
                if (sessionData.schedule.cover_file_id) {
                    try {
                        const url = await getPublicUrl(sessionData.schedule.cover_file_id);
                        setCoverUrl(url);
                    } catch (e) {
                        console.error('Failed to load cover url', e);
                    }
                }
            }
        };
        fetchMediaUrls();
    }, [sessionData]);

    const isBbbSession = sessionData?.schedule?.link_type === StreamingPlatform.BBB
        || sessionData?.schedule?.link_type === 'BBB_MEETING';
    const isZoomSession = sessionData?.schedule?.link_type === StreamingPlatform.ZOOM
        || sessionData?.schedule?.link_type === 'zoom';
    const isMeetSession = sessionData?.schedule?.link_type === StreamingPlatform.MEET
        || sessionData?.schedule?.link_type === 'google meet'
        || sessionData?.schedule?.link_type === 'GOOGLE_MEET';

    // Zoom / Google Meet provisioning status — surfaces the otherwise-silent async
    // provisioning failures so the admin can re-create the meeting in one click.
    const { instituteDetails } = useInstituteDetailsStore();
    const [showAttendanceDetail, setShowAttendanceDetail] = useState(false);
    const [provision, setProvision] = useState<ZoomProvisionStatus | null>(null);
    const [provisioning, setProvisioning] = useState(false);
    const provisionedPlatform = isZoomSession ? 'Zoom' : 'Google Meet';
    const provisionedItem = isZoomSession ? 'Zoom meeting' : 'Google Meet link';
    const providerAccount = isZoomSession ? 'Zoom account' : 'Google account';

    const loadProvision = useCallback(async () => {
        if (!(isZoomSession || isMeetSession) || !sessionId) return;
        try {
            setProvision(await getZoomProvisionStatus(sessionId));
        } catch {
            /* status is advisory — ignore fetch errors */
        }
    }, [isZoomSession, isMeetSession, sessionId]);

    useEffect(() => {
        loadProvision();
    }, [loadProvision]);

    const handleProvisionNow = async () => {
        setProvisioning(true);
        try {
            const res = await provisionZoomNow(sessionId);
            setProvision(res);
            if (res.pending === 0) {
                toast.success(`${provisionedItem} provisioned.`);
            } else {
                toast.error(
                    `Still ${res.pending} not set up — check the ${providerAccount} is connected (Settings → Live Session → Test Connection).`
                );
            }
            try {
                setSessionData(await getSessionBySessionId(sessionId));
            } catch {
                /* refresh is best-effort */
            }
        } catch {
            toast.error(
                `Could not provision the ${provisionedPlatform} meeting. Check the ${providerAccount} credentials.`
            );
        } finally {
            setProvisioning(false);
        }
    };

    // Reusable provisioning badge — rendered in both the one-time and recurring views.
    // Google Meet only when we create its links (a stored account); a pasted Meet link has
    // no provider meeting on any row and would otherwise read as "N of N not set up".
    const showProvisionBadge =
        (isZoomSession || (isMeetSession && provision?.managed === true)) &&
        !!provision &&
        provision.total > 0;
    const provisionBadge =
        showProvisionBadge && provision ? (
            provision.pending > 0 ? (
                <div className="flex flex-wrap items-center justify-between gap-x-3 gap-y-1">
                    <div className="flex items-center gap-2 text-body text-warning-700">
                        <WarningCircle className="size-4 shrink-0" />
                        <span>
                            {provision.pending} of {provision.total} {provisionedItem}
                            {provision.total === 1 ? '' : 's'} not set up yet.
                        </span>
                    </div>
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="small"
                        onClick={handleProvisionNow}
                        disable={provisioning}
                    >
                        {provisioning ? 'Provisioning…' : 'Provision now'}
                    </MyButton>
                </div>
            ) : (
                <p className="text-body text-neutral-600">{provisionedItem} ready</p>
            )
        ) : null;

    // Host entry points live in useHostJoin so this page and the list cards
    // cannot disagree about how a provider is started. Kept as local aliases so
    // the call sites below read unchanged.
    const { startBbb, startZoom, startMeet, startZoho, runAiClass } = useHostJoin();
    const { t: tAi } = useTranslation('studyLibraryAiClass');

    const handleEditSession = async () => {
        try {
            // If sessionData is already loaded, use it. Otherwise fetch it.
            const details = sessionData || (await getSessionBySessionId(sessionId));
            setSessionId(details.schedule.session_id);
            setSessionDetails(details);
            setIsEdit(true);
            navigate({ to: '/study-library/live-session/schedule/step1' });
        } catch (err) {
            console.error('Failed to load session for editing:', err);
            toast.error('Failed to load session for editing');
        }
    };

    const handleViewAttendance = useCallback(async (scheduleId: string) => {
        if (selectedScheduleForAttendance === scheduleId && attendanceData) {
            // Toggle off
            setSelectedScheduleForAttendance(null);
            setAttendanceData(null);
            return;
        }
        setSelectedScheduleForAttendance(scheduleId);
        setAttendanceLoading(true);
        try {
            const data = await getLiveSessionReport(
                sessionId,
                scheduleId,
                sessionData?.schedule?.access_type || 'private'
            );
            setAttendanceData(data);
        } catch (err) {
            console.error('Failed to fetch attendance:', err);
            toast.error('Failed to load attendance report');
        } finally {
            setAttendanceLoading(false);
        }
    }, [sessionId, sessionData, selectedScheduleForAttendance, attendanceData]);

    const copyToClipboard = (text: string) => {
        navigator.clipboard.writeText(text);
        toast.success('Copied to clipboard');
    };

    // Group schedules by date for calendar view
    /**
     * Single source of truth for "which host entry point does this schedule
     * get?", so the list and calendar views of a recurring session cannot
     * disagree. Returns null for platforms we cannot host into (the caller
     * falls back to the participant join link).
     */
    /**
     * Live / Upcoming / Past for the header chip. Derived from the session's own
     * window rather than the list's tab, because this page is reachable by URL
     * and has no tab context.
     */
    const sessionTimeStatus = useMemo(() => {
        const schedule = sessionData?.schedule;
        if (!schedule?.start_time) return null;
        const start = new Date(schedule.start_time);
        const end = schedule.last_entry_time ? new Date(schedule.last_entry_time) : null;
        if (Number.isNaN(start.getTime())) return null;
        const now = new Date();
        if (now < start) return 'Upcoming';
        if (end && !Number.isNaN(end.getTime()) && now > end) return 'Past';
        return 'Live';
    }, [sessionData]);

    /** Duration lives on the occurrence, not the session. For a one-time class
     *  that is the only occurrence; for a recurring one they share a duration. */
    const sessionDurationMins = useMemo(() => {
        const first = sessionData?.schedule?.added_schedules?.[0];
        const raw = first?.duration;
        const mins = typeof raw === 'string' ? Number(raw) : raw;
        return typeof mins === 'number' && Number.isFinite(mins) && mins > 0 ? mins : null;
    }, [sessionData]);

    const instructorTerm = getTerminology(RoleTerms.Teacher, SystemTerms.Teacher);
    const batchesTerm = getTerminologyPlural(ContentTerms.Batch, SystemTerms.Batch);

    const [earlyStart, setEarlyStart] = useState<EarlyStart | null>(null);
    /** Opening a class creates its room, so well before its time the host is asked first. */
    const startOrAsk = useCallback(
        (scheduleId: string, run: () => unknown) => {
            const schedule = sessionData?.schedule;
            const slot = schedule?.added_schedules?.find((s) => s.id === scheduleId);
            const start = classStartInstant(slot?.meetingDate, slot?.startTime, schedule?.timezone);
            if (start && isTooEarlyToHost(start, schedule?.waiting_room_time)) {
                setEarlyStart({ start, run });
                return;
            }
            void run();
        },
        [sessionData]
    );

    const hostActionOf = useCallback(
        (session: { id: string; linkType?: string | null }) => {
            // The session-level link_type is the fallback for occurrences that
            // do not carry their own (ss.link_type is nullable).
            const linkType = session.linkType ?? sessionData?.schedule?.link_type;
            const norm = (linkType ?? '').trim().toLowerCase();
            if (isAiClassLinkType(norm)) {
                return () => runAiClass(session.id);
            }
            if (isBbbSession || norm === 'bbb' || norm === 'bbb_meeting') {
                return () => startBbb(session.id);
            }
            if (norm === 'zoom' || norm === 'zoom_meeting') {
                const slot = sessionData?.schedule?.added_schedules?.find(
                    (s) => s.id === session.id
                );
                return () =>
                    startZoom(
                        sessionId,
                        session.id,
                        slot?.link || sessionData?.schedule?.default_meet_link
                    );
            }
            if (norm === 'google meet' || norm === 'google_meet' || norm === 'googlemeet') {
                return () => startMeet(session.id);
            }
            if (norm === 'zoho' || norm === 'zoho_meeting') {
                return () => startZoho(session.id, sessionData?.schedule?.default_meet_link);
            }
            return null;
        },
        [isBbbSession, sessionId, sessionData, startBbb, startZoom, startMeet, startZoho, runAiClass]
    );
    const resolveHostAction = useCallback(
        (session: { id: string; linkType?: string | null }) => {
            const run = hostActionOf(session);
            return run ? () => startOrAsk(session.id, run) : null;
        },
        [hostActionOf, startOrAsk]
    );

    const groupedSchedules = useMemo(() => {
        if (!sessionData?.schedule?.added_schedules) return [];

        const grouped = new Map<string, GroupedSchedule['sessions']>();

        sessionData.schedule.added_schedules.forEach((schedule) => {
            const date = schedule.meetingDate || '';
            if (!date) return;

            if (!grouped.has(date)) {
                grouped.set(date, []);
            }

            // Calculate status
            const now = new Date();
            // Assuming startTime is in HH:mm format and date is YYYY-MM-DD
            const startDateTime = new Date(`${date}T${schedule.startTime}`);
            const endDateTime = addMinutes(startDateTime, Number(schedule.duration));

            let status: 'live' | 'upcoming' | 'past' = 'past';
            if (isAfter(now, startDateTime) && isBefore(now, endDateTime)) {
                status = 'live';
            } else if (isBefore(now, startDateTime)) {
                status = 'upcoming';
            }

            let recordings: MeetingRecording[] = [];
            if (schedule.providerRecordingsJson) {
                try {
                    recordings = JSON.parse(schedule.providerRecordingsJson);
                } catch {
                    // ignore parse errors
                }
            }

            grouped.get(date)!.push({
                time: schedule.startTime,
                duration: schedule.duration,
                link: schedule.link,
                id: schedule.id,
                status,
                startDate: startDateTime,
                default_class_link: schedule.default_class_link,
                defaultClassName: schedule.default_class_name,
                learner_button_config: schedule.learner_button_config,
                recordings,
                // Per-schedule Zoom data so the UI can render "Start as Host" for
                // each Zoom schedule independently (admin opens host_url straight
                // into the meeting with no name/passcode prompts).
                linkType: (schedule as any).linkType ?? (schedule as any).link_type ?? null,
                providerHostUrl: (schedule as any).providerHostUrl ?? (schedule as any).provider_host_url ?? null,
            } as any);
        });

        // Convert to array and sort by date
        return Array.from(grouped.entries())
            .map(([date, sessions]) => ({
                date,
                sessions: sessions.sort((a, b) => a.time.localeCompare(b.time)),
            }))
            .sort((a, b) => a.date.localeCompare(b.date));
    }, [sessionData]);

    /**
     * Occurrences of a recurring session whose attendance can be opened: every
     * class that has STARTED, judged in the session's own timezone, newest first.
     *
     * Deliberately separate from the `status` above (browser clock, used by the
     * recording sync and host buttons). Waiting for `past` hid an offline class's
     * register until the class had ended, and an IST class viewed from London
     * turned `past` 4.5 hours late. Not opened before the start: saving notifies
     * the learner, so an early "absent" would land before the class even began.
     */
    const attendanceOccurrences = useMemo(() => {
        const tz = sessionData?.schedule?.timezone;
        const now = new Date();
        const startOf = (date: string, time: string): Date => {
            const local = `${date}T${time}`;
            if (tz) {
                try {
                    // An unknown zone string yields Invalid Date rather than throwing.
                    const zoned = fromZonedTime(local, tz);
                    if (!isNaN(zoned.getTime())) return zoned;
                } catch {
                    // Fall through to the browser's clock.
                }
            }
            return new Date(local);
        };
        let today = format(now, 'yyyy-MM-dd');
        if (tz) {
            try {
                today = formatInTimeZone(now, tz, 'yyyy-MM-dd');
            } catch {
                // Same fallback as above.
            }
        }
        return groupedSchedules
            .flatMap((day) =>
                day.sessions.map((s) => ({
                    id: s.id,
                    date: day.date,
                    time: s.time,
                    duration: s.duration,
                    start: startOf(day.date, s.time),
                    isToday: day.date === today,
                }))
            )
            .filter((occ) => !isNaN(occ.start.getTime()) && occ.start <= now)
            .sort((a, b) => b.start.getTime() - a.start.getTime());
    }, [groupedSchedules, sessionData]);
    /**
     * The class picked for attendance has ended (session timezone), so the table shows anyone
     * not marked present as Absent. Before / during the class it still shows Unmarked.
     */
    const attendanceClassIsOver = useMemo(() => {
        const occ = attendanceOccurrences.find((o) => o.id === selectedScheduleForAttendance);
        // A missing / blank / odd duration (Number(null) is 0) keeps the old Unmarked view.
        const minutes = Number(occ?.duration);
        if (!occ || !(minutes > 0)) return false;
        return addMinutes(occ.start, minutes) <= new Date();
    }, [attendanceOccurrences, selectedScheduleForAttendance]);
    const [showAllAttendanceDates, setShowAllAttendanceDates] = useState(false);
    /** First occurrence not yet started, for the empty-picker hint. */
    const nextAttendanceDate = useMemo(() => {
        const opened = new Set(attendanceOccurrences.map((o) => o.id));
        for (const day of groupedSchedules) {
            if (day.sessions.some((s) => !opened.has(s.id))) return day.date;
        }
        return null;
    }, [groupedSchedules, attendanceOccurrences]);

    /**
     * A one-time session has exactly one occurrence, so its attendance needs no
     * date picker — load it up front and let the tiles render with the page.
     * Worth the call even before the class runs: "Registered" is meaningful on
     * an upcoming session, which is the case the design shows.
     *
     * Recurring sessions keep the picker: there is no single occurrence to
     * summarise, and pre-fetching every date would be far more expensive.
     *
     * Recurrence is read off `sessionData` rather than the `isRecurring` const,
     * which is declared below the loading guards and so is out of reach here.
     */
    useEffect(() => {
        if (sessionData?.schedule?.recurrence_type === 'weekly') return;
        if (attendanceData || selectedScheduleForAttendance) return;
        const onlyScheduleId = groupedSchedules[0]?.sessions?.[0]?.id;
        if (!onlyScheduleId) return;
        void handleViewAttendance(onlyScheduleId);
    }, [
        sessionData,
        attendanceData,
        selectedScheduleForAttendance,
        groupedSchedules,
        handleViewAttendance,
    ]);

    /**
     * The occurrence a host would actually want to start right now: the one in
     * progress, else the next upcoming one. A recurring session has no single
     * meeting, which is why the details card offered no host entry point at all
     * and left the teacher holding only the participant join link.
     */
    /** The single occurrence of a one-time session, for the meeting strip. */
    const soleSession = useMemo(
        () => groupedSchedules.flatMap((day) => day.sessions)[0] ?? null,
        [groupedSchedules]
    );

    /** Link an admin can hand to a learner: whatever the session stored, else the
     *  same link the list cards build from access level + ids. */
    const shareableLink = useMemo(() => {
        const sch = sessionData?.schedule;
        if (!sch) return '';
        if (sch.join_link) return sch.join_link;
        if (sch.default_meet_link) return sch.default_meet_link;
        const scheduleId = sch.added_schedules?.[0]?.id ?? '';
        if (!scheduleId) return '';
        return getSessionJoinLink(
            {
                access_level: sch.access_type,
                session_id: sessionId,
                schedule_id: scheduleId,
            } as never,
            instituteDetails?.learner_portal_base_url ?? ''
        );
    }, [sessionData, sessionId, instituteDetails]);

    const currentOrNextSession = useMemo(() => {
        const all = groupedSchedules.flatMap((day) => day.sessions);
        const live = all.find((s) => s.status === 'live');
        if (live) return live;
        const upcoming = all
            .filter((s) => s.status === 'upcoming')
            .sort((a, b) => (a.startDate?.getTime() ?? 0) - (b.startDate?.getTime() ?? 0));
        return upcoming[0] ?? null;
    }, [groupedSchedules]);

    // Collect all recordings across all schedules
    const allRecordings = useMemo(() => {
        const recordings: Array<MeetingRecording & { date: string; scheduleId: string }> = [];
        groupedSchedules.forEach((day) => {
            day.sessions.forEach((session) => {
                // Prefer manually refreshed recordings over session-loaded ones
                const recs = refreshedRecordings[session.id] ?? session.recordings ?? [];
                recs.forEach((rec) => {
                    recordings.push({ ...rec, date: day.date, scheduleId: session.id });
                });
            });
        });
        return recordings;
    }, [groupedSchedules, refreshedRecordings]);

    // Track B — the live class's linked batches, pre-known from the session so
    // the teacher only picks Subject → Module → Chapter, never course/level/session.
    const contentLinkBatches = useMemo<DestinationBatch[]>(() => {
        const details = sessionData?.schedule?.package_session_details ?? [];
        return details.map((d) => ({
            packageSessionId: d.package_session_id,
            displayName: [d.package_name, d.level_name, d.session_name]
                .filter(Boolean)
                .join(' · '),
        }));
    }, [sessionData]);

    /** Batches on the session. Ids are the source of truth: the details
     *  array is an enrichment and can be empty while ids are populated. */
    const batchCount = Math.max(
        sessionData?.schedule?.package_session_ids?.length ?? 0,
        sessionData?.schedule?.package_session_details?.length ?? 0
    );

    /** Whether Class Materials shares the row with Attendance. When it does not,
     *  Attendance takes the full width rather than leaving a dead 2/5 gap. */
    const showClassMaterials =
        contentLinkBatches.length > 0 &&
        instituteLiveSessionSettings.lmsConnection.classMaterialsEnabled;

    // A single-schedule (non-recurring) session has one unambiguous scheduleId
    // to stamp on session-level materials; recurring sessions omit it.
    const soleScheduleId =
        groupedSchedules.length === 1 && groupedSchedules[0]?.sessions.length === 1
            ? groupedSchedules[0].sessions[0]!.id
            : undefined;

    // Resolve fileId to public URLs for recordings that have no playbackUrl
    useEffect(() => {
        const resolve = async () => {
            const toResolve = allRecordings.filter(
                (rec) => !rec.playbackUrl && !rec.downloadUrl && rec.fileId
            );
            if (toResolve.length === 0) return;

            const urls: Record<string, string> = {};
            for (const rec of toResolve) {
                try {
                    const url = await getPublicUrl(rec.fileId!);
                    urls[rec.fileId!] = url;
                } catch {
                    // ignore
                }
            }
            setRecordingUrls((prev) => ({ ...prev, ...urls }));
        };
        resolve();
    }, [allRecordings]);

    const formatDuration = (seconds: number) => {
        const hrs = Math.floor(seconds / 3600);
        const mins = Math.floor((seconds % 3600) / 60);
        if (hrs > 0) return `${hrs}h ${mins}m`;
        return `${mins}m`;
    };

    const RECORDING_LABELS: Record<string, string> = {
        content: 'Presenter View',
        webcams: 'Webcam View',
        full: 'Full Recording',
        presentation: 'Presentation',
        video: 'Video',
    };

    // Sync from BBB: only available 2 hours after the earliest past session start time.
    const canShowSyncButton = useMemo(() => {
        const pastSessions = groupedSchedules.flatMap((day) =>
            day.sessions
                .filter((s) => s.status === 'past')
                .map((s) => {
                    try {
                        const dt = new Date(`${day.date}T${s.time ?? '00:00:00'}`);
                        return dt;
                    } catch {
                        return null;
                    }
                })
                .filter(Boolean) as Date[]
        );
        if (pastSessions.length === 0) return false;
        const earliest = pastSessions.reduce((a, b) => (a < b ? a : b));
        const twoHoursAfter = new Date(earliest.getTime() + 2 * 60 * 60 * 1000);
        return new Date() >= twoHoursAfter;
    }, [groupedSchedules]);

    const handleSyncFromBbb = useCallback(async () => {
        const instituteId = sessionData?.schedule?.institute_id;
        if (!instituteId) return;
        setIsSyncing(true);
        try {
            const pastScheduleIds = groupedSchedules.flatMap((day) =>
                day.sessions.filter((s) => s.status === 'past').map((s) => s.id)
            );
            const uniqueIds = [...new Set(pastScheduleIds)];
            // Collect per-schedule results sequentially to avoid concurrent writes
            // to shared status/message variables (race condition with Promise.all).
            const results: Record<string, MeetingRecording[]> = {};
            let overallStatus = 'OK';
            let totalNew = 0;
            let totalFail = 0;
            let anySucceeded = false;
            let anyRecovering = false;
            let anyReprocessing = false;
            let anyNotFound = false;

            await Promise.all(
                uniqueIds.map(async (scheduleId) => {
                    try {
                        const result = await syncRecordingsFromBbb(scheduleId, instituteId);
                        results[scheduleId] = result.recordings;
                        anySucceeded = true;
                        // Severity ladder: BBB_OFFLINE > PARTIAL > REPROCESSING > RECOVERING > NOT_FOUND > OK
                        if (result.status === 'BBB_OFFLINE') overallStatus = 'BBB_OFFLINE';
                        else if (result.status === 'PARTIAL' && overallStatus !== 'BBB_OFFLINE')
                            overallStatus = 'PARTIAL';
                        if (result.status === 'REPROCESSING') anyReprocessing = true;
                        if (result.status === 'RECOVERING') anyRecovering = true;
                        if (result.status === 'NOT_FOUND') anyNotFound = true;
                        // Parse counts from the structured message to aggregate across schedules
                        const newMatch = result.message.match(/found (\d+) new/);
                        const failMatch = result.message.match(/(\d+) could not/);
                        if (newMatch) totalNew += parseInt(newMatch[1]!, 10);
                        if (failMatch) totalFail += parseInt(failMatch[1]!, 10);
                    } catch {
                        // Network/5xx — keep existing recordings for this schedule, don't alter status
                    }
                })
            );

            setRefreshedRecordings((prev) => ({ ...prev, ...results }));

            if (!anySucceeded) {
                // Every API call threw — network down or all 5xx
                toast.error('Sync failed. Recordings will appear automatically after the server processes them.');
            } else if (overallStatus === 'BBB_OFFLINE') {
                toast.warning('BBB server is currently offline. Recordings will appear once it\'s back online.');
            } else if (overallStatus === 'PARTIAL') {
                const msg = `Partially synced — ${totalNew} recording(s) synced, ${totalFail} could not be retrieved.`;
                toast.warning(msg);
            } else if (anyReprocessing) {
                toast.info(
                    'Recording is being re-uploaded from the meeting server. It should appear in 2–5 minutes — click Refresh to check.',
                    { duration: 8000 }
                );
            } else if (anyRecovering) {
                toast.info(
                    'Recording is being rebuilt on the meeting server. It should appear in about 10 minutes — click Refresh to check.',
                    { duration: 8000 }
                );
            } else if (totalNew > 0) {
                toast.success(`Sync complete — found ${totalNew} new recording(s).`);
            } else if (anyNotFound) {
                toast.warning('No recording was captured for this session.');
            } else {
                toast.success('Already up to date.');
            }
        } catch {
            toast.error('Sync failed. Recordings will appear automatically after the server processes them.');
        } finally {
            setIsSyncing(false);
        }
    }, [sessionData, groupedSchedules]);

    const handleRefreshRecordings = useCallback(async () => {
        const instituteId = sessionData?.schedule?.institute_id;
        if (!instituteId) return;
        setIsRefreshing(true);
        try {
            const allScheduleIds = groupedSchedules.flatMap((day) =>
                day.sessions.map((s) => s.id)
            );
            const uniqueIds = [...new Set(allScheduleIds)];
            const results: Record<string, MeetingRecording[]> = {};
            await Promise.all(
                uniqueIds.map(async (scheduleId) => {
                    try {
                        results[scheduleId] = await getScheduleRecordings(scheduleId, instituteId);
                    } catch {
                        // keep existing for this schedule on error
                    }
                })
            );
            setRefreshedRecordings((prev) => ({ ...prev, ...results }));
        } catch {
            toast.error('Failed to refresh recordings');
        } finally {
            setIsRefreshing(false);
        }
    }, [sessionData, groupedSchedules]);

    // "Save to library" — mirror a schedule's Zoom cloud recordings to Vacademy S3
    // so they survive Zoom's ~30-day auto-delete. Idempotent on the backend.
    const [syncingS3Schedules, setSyncingS3Schedules] = useState<Set<string>>(new Set());
    const handleSyncToS3 = useCallback(async (scheduleId: string) => {
        const instituteId = sessionData?.schedule?.institute_id;
        if (!instituteId || syncingS3Schedules.has(scheduleId)) return;
        setSyncingS3Schedules((prev) => new Set(prev).add(scheduleId));
        try {
            const result = await syncRecordingsToS3(scheduleId, instituteId);
            if (result?.recordings) {
                setRefreshedRecordings((prev) => ({ ...prev, [scheduleId]: result.recordings }));
            }
            toast.success('Saving recording to library — it will stay available after Zoom expiry.');
        } catch {
            toast.error('Could not save to library. Please try again.');
        } finally {
            setSyncingS3Schedules((prev) => {
                const next = new Set(prev);
                next.delete(scheduleId);
                return next;
            });
        }
    }, [sessionData, syncingS3Schedules]);

    // Google Meet: pull recordings on demand (bypasses the hourly poll). Google needs
    // ~10–30 min after a session ends to finish processing the Drive file.
    const handleSyncGoogleRecordings = useCallback(async () => {
        const instituteId = sessionData?.schedule?.institute_id;
        if (!instituteId) return;
        setIsSyncing(true);
        try {
            const pastScheduleIds = groupedSchedules.flatMap((day) =>
                day.sessions.filter((s) => s.status === 'past').map((s) => s.id)
            );
            const uniqueIds = [...new Set(pastScheduleIds)];
            const results: Record<string, MeetingRecording[]> = {};
            let totalNew = 0;
            let anySucceeded = false;
            await Promise.all(
                uniqueIds.map(async (scheduleId) => {
                    try {
                        const result = await syncGoogleRecordings(scheduleId, instituteId);
                        results[scheduleId] = result.recordings ?? [];
                        totalNew += result.synced ?? 0;
                        anySucceeded = true;
                    } catch {
                        // Network/5xx — keep existing recordings for this schedule.
                    }
                })
            );
            setRefreshedRecordings((prev) => ({ ...prev, ...results }));

            if (!anySucceeded) {
                toast.error('Sync failed. Recordings appear automatically once Google finishes processing.');
            } else if (totalNew > 0) {
                toast.success(`Sync complete — found ${totalNew} new recording(s).`);
            } else if (Object.values(results).some((r) => r.length > 0)) {
                toast.success('Recordings are up to date.');
            } else {
                toast.info(
                    'No recording is ready yet — Google can take 10–30 min after the session ends. Click Refresh to check again.',
                    { duration: 8000 }
                );
            }
        } catch {
            toast.error('Sync failed. Recordings appear automatically once Google finishes processing.');
        } finally {
            setIsSyncing(false);
        }
    }, [sessionData, groupedSchedules]);

    const uniqueNotifications = useMemo(() => {
        if (!sessionData?.notifications?.addedNotificationActions) return [];
        const seen = new Set();
        return sessionData.notifications.addedNotificationActions.filter((notification) => {
            if (!notification.notify) return false;

            // Create a unique key based on type and time of day (HH:mm)
            // We ignore the date/month/year to deduplicate recurring sessions at the same time
            let timeKey = 'no-time';
            if (notification.time) {
                const date = new Date(notification.time);
                timeKey = `${date.getHours()}:${date.getMinutes()}`;
            }
            const key = `${notification.type}-${timeKey}`;

            if (seen.has(key)) {
                return false;
            }
            seen.add(key);
            return true;
        });
    }, [sessionData]);

    if (loading) {
        return (
            <LayoutContainer>
                <div className="space-y-6">
                    <div className="flex items-center justify-between">
                        <Skeleton className="h-8 w-1/2" />
                        <Skeleton className="h-9 w-28" />
                    </div>
                    <div className="grid grid-cols-1 gap-6 lg:grid-cols-3">
                        <div className="space-y-6 lg:col-span-2">
                            <Skeleton className="h-64 w-full rounded-xl" />
                            <Skeleton className="h-32 w-full rounded-xl" />
                        </div>
                        <div className="space-y-6">
                            <Skeleton className="h-48 w-full rounded-xl" />
                            <Skeleton className="h-32 w-full rounded-xl" />
                        </div>
                    </div>
                </div>
            </LayoutContainer>
        );
    }

    if (error || !sessionData) {
        return (
            <LayoutContainer>
                <EmptyState
                    tone={error ? 'danger' : 'neutral'}
                    title={error || 'Session not found'}
                    action={
                        <MyButton
                            onClick={() => navigate({ to: '/study-library/live-session' })}
                            buttonType="secondary"
                        >
                            Go Back to Sessions
                        </MyButton>
                    }
                />
            </LayoutContainer>
        );
    }

    const { schedule, notifications } = sessionData;
    const hostLabel = isAiClassLinkType(schedule.link_type) ? tAi('run.action') : 'Start as Host';
    const isRecurring = schedule.recurrence_type === 'weekly';
    const backToSessions = () => navigate({ to: '/study-library/live-session' });

    /* The class a host would start from here: the only one of a one-time session, or the one
       running or coming up next in a weekly one. Declared here because resolveHostAction and
       the render body both live below the loading guards. */
    const classToStart = isRecurring ? currentOrNextSession : soleSession;
    const startClass = classToStart
        ? resolveHostAction(classToStart as { id: string; linkType?: string | null })
        : null;
    const classIsLive = isRecurring
        ? classToStart?.status === 'live'
        : sessionTimeStatus === 'Live' || classToStart?.status === 'live';
    /* A one-time session can hold more than one meeting; each then starts on its own. */
    const oneTimeClasses = isRecurring ? [] : groupedSchedules.flatMap((day) => day.sessions);
    const canAddRecordings =
        contentLinkBatches.length > 0 &&
        (instituteLiveSessionSettings.lmsConnection.recordingAddToCourseEnabled ||
            instituteLiveSessionSettings.lmsConnection.autoUploadRecordingsEnabled);
    const dayPages = Math.ceil(groupedSchedules.length / itemsPerPage);

    return (
        <LayoutContainer className="overflow-x-clip">
            <EarlyStartDialog early={earlyStart} onClose={() => setEarlyStart(null)} />
            <div className="flex w-full min-w-0 flex-col gap-6">
                <PageHeader
                    title={schedule.title}
                    description={
                        schedule.subject && schedule.subject !== 'none'
                            ? `Subject: ${schedule.subject}`
                            : undefined
                    }
                    meta={<SessionTimePill status={sessionTimeStatus} />}
                    onBack={backToSessions}
                    actions={
                        canEditSessions && (
                            <MyButton
                                buttonType="secondary"
                                onClick={handleEditSession}
                                scale="medium"
                            >
                                <Edit />
                                Edit Session
                            </MyButton>
                        )
                    }
                />

                <div className="flex flex-col gap-6 lg:flex-row">
                    <div className="min-w-0 flex-1 space-y-6">
                        {/* The way into the class comes first: it is why most people open this
                            page while a class is running or about to. */}
                        {(!isRecurring || startClass) && (
                            <SectionCard
                                title={
                                    isRecurring ? (
                                        classIsLive ? (
                                            'Class in progress'
                                        ) : (
                                            'Next class'
                                        )
                                    ) : (
                                        <span className="capitalize">
                                            <PlatformName
                                                linkType={schedule.link_type}
                                                fallback="Meeting"
                                            />
                                        </span>
                                    )
                                }
                                actions={
                                    <>
                                        {!isRecurring && shareableLink ? (
                                            <MyButton
                                                type="button"
                                                buttonType="secondary"
                                                onClick={() => copyToClipboard(shareableLink)}
                                            >
                                                <Link2 />
                                                Copy Join Link
                                            </MyButton>
                                        ) : null}
                                        {startClass ? (
                                            <MyButton type="button" onClick={startClass}>
                                                <MonitorPlay />
                                                {hostLabel}
                                            </MyButton>
                                        ) : null}
                                    </>
                                }
                                bodyClassName="space-y-3"
                            >
                                {oneTimeClasses.length > 1 ? (
                                    <div className="divide-y divide-neutral-100">
                                        {oneTimeClasses.map((session) => {
                                            const start = resolveHostAction(session);
                                            return (
                                                <div key={session.id} className="py-2.5 first:pt-0">
                                                    <ClassTimeRow
                                                        when={classDayAndTime(session)}
                                                        minutes={session.duration}
                                                        live={session.status === 'live'}
                                                        action={
                                                            start && (
                                                                <CardLink onClick={start}>
                                                                    {hostLabel}
                                                                </CardLink>
                                                            )
                                                        }
                                                    />
                                                </div>
                                            );
                                        })}
                                    </div>
                                ) : (
                                    <ClassTimeRow
                                        when={
                                            classToStart
                                                ? classDayAndTime(classToStart)
                                                : formatDateTime(schedule.start_time)
                                        }
                                        minutes={classToStart?.duration ?? sessionDurationMins}
                                        live={classIsLive}
                                    />
                                )}
                                {provisionBadge}
                            </SectionCard>
                        )}

                        {/* Who teaches it and who attends it — the two questions
                            asked most often about a session, answered before the
                            scheduling detail. */}
                        <div
                            className={cn(
                                'grid gap-6 empty:hidden',
                                // Only split the row when both cards are there;
                                // otherwise the survivor sits at half width with
                                // a hole beside it.
                                hasAssignedTeacher(sessionData?.instructors) &&
                                    batchCount > 0 &&
                                    'sm:grid-cols-2'
                            )}
                        >
                            <AssignedTeacherCard
                                instructors={sessionData?.instructors}
                                label={`Assigned ${instructorTerm}`}
                                unknownLabel={`Unnamed ${instructorTerm.toLowerCase()}`}
                            />
                            {batchCount > 0 ? (
                                /* Counts off the ids, not the details: the rail
                                   card this replaced fell back to a bare count
                                   when the backend sent ids without details, and
                                   dropping that would blank the section out. */
                                <LinkedBatchesCard
                                    batches={schedule.package_session_details ?? []}
                                    label={`Associated ${batchesTerm}`}
                                    linkedLabel={`${batchCount} ${
                                        batchCount === 1
                                            ? batchesTerm.replace(/es$|s$/i, '')
                                            : batchesTerm
                                    } linked`.toLowerCase()}
                                />
                            ) : null}
                        </div>

                        <SectionCard title="Session Overview">
                            <dl className="grid gap-x-8 gap-y-4 sm:grid-cols-2 lg:grid-cols-3">
                                <Fact label="Session Type">
                                    {isRecurring ? 'Weekly Recurring' : 'One-Time Session'}
                                </Fact>
                                <Fact label="Start Date & Time">
                                    {formatDateTime(schedule.start_time)}
                                </Fact>
                                {schedule.last_entry_time && (
                                    <Fact label="Last Entry Time">
                                        {formatDateTime(schedule.last_entry_time)}
                                    </Fact>
                                )}
                                {isRecurring && schedule.session_end_date && (
                                    <Fact label="End Date">
                                        {formatDate(schedule.session_end_date)}
                                    </Fact>
                                )}
                                {sessionDurationMins ? (
                                    <Fact label="Duration">{`${sessionDurationMins} mins`}</Fact>
                                ) : null}
                                <Fact label="Timezone">{schedule.timezone || 'Not specified'}</Fact>
                                <Fact label="Platform" className="capitalize">
                                    <PlatformName linkType={schedule.link_type} fallback="Other" />
                                </Fact>
                                <Fact label="Access Type" className="capitalize">
                                    {schedule.access_type}
                                </Fact>
                            </dl>
                        </SectionCard>

                        {isAiClassLinkType(schedule.link_type) && (
                            <AiClassSection
                                sessionId={sessionId}
                                timezone={schedule.timezone}
                                scheduleIds={groupedSchedules.flatMap((day) =>
                                    day.sessions.map((session) => session.id)
                                )}
                            />
                        )}
                        {isBbbSession && (
                            <MeetingAiClassSection
                                sessionId={sessionId}
                                timezone={schedule.timezone}
                                inMeeting={meetingAiOf(schedule.bbb_config?.ai_class) !== 'OFF'}
                            />
                        )}

                        {schedule.description_html &&
                            schedule.description_html.replace(/<[^>]*>/g, '').trim().length > 0 && (
                                <SectionCard title="Description">
                                    <div
                                        className="prose prose-sm max-w-none text-neutral-800 prose-headings:font-semibold prose-headings:text-neutral-900 prose-a:text-primary-600 prose-a:no-underline hover:prose-a:underline"
                                        dangerouslySetInnerHTML={{
                                            __html: sanitizeContentHtml(schedule.description_html),
                                        }}
                                    />
                                </SectionCard>
                            )}

                        {notifications?.addedFields && notifications.addedFields.length > 0 && (
                            <SectionCard title="Registration Form Details" flush>
                                <Table>
                                    <TableHeader>
                                        <TableRow>
                                            <TableHead className="w-1/2">Field Label</TableHead>
                                            <TableHead>Type</TableHead>
                                            <TableHead>Required</TableHead>
                                        </TableRow>
                                    </TableHeader>
                                    <TableBody>
                                        {notifications.addedFields.map((field) => (
                                            <TableRow key={field.id}>
                                                <TableCell className="font-medium text-neutral-900">
                                                    {field.label}
                                                </TableCell>
                                                <TableCell className="capitalize">
                                                    {field.type}
                                                </TableCell>
                                                <TableCell>
                                                    {field.required ? 'Required' : 'Optional'}
                                                </TableCell>
                                            </TableRow>
                                        ))}
                                    </TableBody>
                                </Table>
                            </SectionCard>
                        )}

                        <SectionCard
                            title="Attendance"
                            description={
                                isRecurring
                                    ? 'Select a session date to view attendance'
                                    : 'View attendance for this session'
                            }
                            flush
                            actions={
                                attendanceData &&
                                !attendanceLoading && (
                                    <MyButton
                                        type="button"
                                        buttonType="secondary"
                                        scale="small"
                                        onClick={() => setShowAttendanceDetail((v) => !v)}
                                    >
                                        {showAttendanceDetail
                                            ? 'Hide detailed attendance'
                                            : 'Mark / view detailed attendance'}
                                    </MyButton>
                                )
                            }
                        >
                            {isRecurring ? (
                                <div className="space-y-3 border-b border-neutral-200 p-4 last:border-b-0 md:px-5">
                                    {attendanceOccurrences.length === 0 ? (
                                        <p className="text-body text-neutral-600">
                                            {nextAttendanceDate
                                                ? `Attendance opens when the first class starts (${formatDay(nextAttendanceDate)}).`
                                                : 'No classes scheduled yet.'}
                                        </p>
                                    ) : (
                                        <div className="grid gap-2 sm:grid-cols-2 lg:grid-cols-3">
                                            {(showAllAttendanceDates
                                                ? attendanceOccurrences
                                                : attendanceOccurrences.slice(0, 12)
                                            ).map((occ) => {
                                                const isSelected =
                                                    selectedScheduleForAttendance === occ.id;
                                                return (
                                                    <button
                                                        key={occ.id}
                                                        type="button"
                                                        aria-pressed={isSelected}
                                                        onClick={() => handleViewAttendance(occ.id)}
                                                        className={cn(
                                                            'flex flex-col rounded-lg border border-neutral-200 px-3 py-2 text-start transition-colors hover:border-neutral-300 hover:bg-neutral-50',
                                                            isSelected &&
                                                                'border-primary-300 bg-primary-50 hover:border-primary-300 hover:bg-primary-50'
                                                        )}
                                                    >
                                                        <span className="flex items-center gap-2 text-body font-medium text-neutral-900">
                                                            {formatDay(occ.date)}
                                                            {occ.isToday && (
                                                                <StatusPill dot={false}>
                                                                    Today
                                                                </StatusPill>
                                                            )}
                                                        </span>
                                                        <span className="text-caption tabular-nums text-neutral-600">
                                                            {classClock(occ.date, occ.time)},{' '}
                                                            {occ.duration} mins
                                                        </span>
                                                    </button>
                                                );
                                            })}
                                        </div>
                                    )}
                                    {attendanceOccurrences.length > 12 && (
                                        <CardLink
                                            onClick={() => setShowAllAttendanceDates((v) => !v)}
                                        >
                                            {showAllAttendanceDates
                                                ? 'Show recent dates only'
                                                : `Show all ${attendanceOccurrences.length} dates`}
                                        </CardLink>
                                    )}
                                </div>
                            ) : null}

                            {attendanceLoading ? (
                                <div role="status" aria-label="Loading attendance...">
                                    <StatStripSkeleton count={3} compact />
                                </div>
                            ) : attendanceData ? (
                                <AttendanceStatTiles
                                    registered={attendanceData.length}
                                    attended={
                                        attendanceData.filter(
                                            (r) => r.attendanceStatus === 'PRESENT'
                                        ).length
                                    }
                                    labels={{
                                        registered: 'Registered',
                                        attended: 'Attended',
                                        rate: 'Attendance Rate',
                                    }}
                                />
                            ) : (
                                !isRecurring && (
                                    <p className="p-4 text-body text-neutral-600 md:px-5">
                                        No attendance to show yet.
                                    </p>
                                )
                            )}
                        </SectionCard>

                        {showAttendanceDetail && attendanceData && !attendanceLoading ? (
                            <div className="space-y-6">
                                <FeedbackStats
                                    data={attendanceData}
                                    feedbackConfig={sessionData?.schedule?.feedback_config}
                                />
                                <AttendanceMarkingTable
                                    data={attendanceData}
                                    sessionId={sessionId}
                                    scheduleId={selectedScheduleForAttendance!}
                                    accessType={sessionData?.schedule?.access_type || 'private'}
                                    sessionTitle={sessionData?.schedule?.title}
                                    packageSessionDetails={
                                        sessionData?.schedule?.package_session_details
                                    }
                                    unmarkedAsAbsent={attendanceClassIsOver}
                                    onSaved={async () => {
                                        if (selectedScheduleForAttendance) {
                                            const data = await getLiveSessionReport(
                                                sessionId,
                                                selectedScheduleForAttendance,
                                                sessionData?.schedule?.access_type || 'private'
                                            );
                                            setAttendanceData(data);
                                        }
                                    }}
                                />
                            </div>
                        ) : null}

                        {/* Class Materials — always visible, not tied to a recording */}
                        {showClassMaterials ? (
                            <ClassMaterialsCard
                                sessionId={sessionId}
                                scheduleId={soleScheduleId}
                                sessionTitle={sessionData?.schedule?.title}
                                batches={contentLinkBatches}
                            />
                        ) : null}

                        {allRecordings.length > 0 ? (
                            <SectionCard
                                title={
                                    <>
                                        Recordings
                                        <span className="ms-2 font-normal text-neutral-500">
                                            {allRecordings.length}
                                        </span>
                                    </>
                                }
                                actions={
                                    <MyButton
                                        type="button"
                                        buttonType="secondary"
                                        scale="small"
                                        onClick={handleRefreshRecordings}
                                        disable={isRefreshing}
                                        title="Refresh recordings"
                                    >
                                        <RefreshCw className={cn(isRefreshing && 'animate-spin')} />
                                        Refresh
                                    </MyButton>
                                }
                                flush
                                bodyClassName="divide-y divide-neutral-200"
                            >
                                {allRecordings.map((rec, idx) => {
                                    const url =
                                        rec.playbackUrl ||
                                        (rec.fileId && recordingUrls[rec.fileId]) ||
                                        null;
                                    const onS3 =
                                        rec.recordingStorage === 'S3' ||
                                        (!!rec.fileId && !!rec.recordingStorage);
                                    const expiresInDays = rec.expiresAt
                                        ? Math.ceil(
                                              (new Date(rec.expiresAt).getTime() - Date.now()) /
                                                  86_400_000
                                          )
                                        : null;
                                    const canSaveToLibrary =
                                        rec.recordingStorage === 'ZOOM_CLOUD' && !rec.fileId;
                                    // Meet recordings stay in the organiser's Drive until saved
                                    // (server download, or a manual upload as fallback).
                                    const needsDriveUpload =
                                        rec.recordingStorage === 'GOOGLE_DRIVE' && !rec.fileId;
                                    return (
                                        <div
                                            key={rec.recordingId || idx}
                                            className="flex flex-col gap-3 px-4 py-3.5 md:px-5"
                                        >
                                            <div className="flex flex-wrap items-center gap-x-3 gap-y-1">
                                                <span className="text-body font-medium text-neutral-900">
                                                    {RECORDING_LABELS[rec.type ?? ''] ??
                                                        `Recording ${idx + 1}`}
                                                </span>
                                                <span className="text-caption tabular-nums text-neutral-600">
                                                    {[
                                                        isRecurring && formatDay(rec.date),
                                                        rec.startTime && clockOf(rec.startTime),
                                                        rec.durationSeconds > 0 &&
                                                            formatDuration(rec.durationSeconds),
                                                    ]
                                                        .filter(Boolean)
                                                        .join(' · ')}
                                                </span>
                                                {onS3 ? (
                                                    <StatusPill tone="success">
                                                        Saved to library
                                                    </StatusPill>
                                                ) : rec.recordingStorage === 'ZOOM_CLOUD' ? (
                                                    <StatusPill tone="warning">
                                                        Zoom Cloud
                                                        {expiresInDays !== null
                                                            ? ` · expires in ${Math.max(0, expiresInDays)}d`
                                                            : ''}
                                                    </StatusPill>
                                                ) : needsDriveUpload ? (
                                                    <StatusPill tone="warning">
                                                        Google Drive
                                                    </StatusPill>
                                                ) : null}
                                            </div>

                                            <div className="flex flex-wrap items-center gap-2">
                                                {!url ? (
                                                    <span className="text-caption text-neutral-600">
                                                        {rec.fileId ? 'Loading…' : 'No URL available'}
                                                    </span>
                                                ) : (
                                                    <>
                                                        <MyButton
                                                            asChild
                                                            buttonType="secondary"
                                                            scale="small"
                                                        >
                                                            <a
                                                                href={url}
                                                                target="_blank"
                                                                rel="noopener noreferrer"
                                                            >
                                                                <Play />
                                                                Play
                                                            </a>
                                                        </MyButton>
                                                        <MyButton
                                                            asChild
                                                            buttonType="secondary"
                                                            scale="small"
                                                        >
                                                            <a
                                                                href={url}
                                                                target="_blank"
                                                                rel="noopener noreferrer"
                                                            >
                                                                <Download />
                                                                Download
                                                            </a>
                                                        </MyButton>
                                                        {rec.passcode && (
                                                            <MyButton
                                                                type="button"
                                                                buttonType="secondary"
                                                                scale="small"
                                                                onClick={() => {
                                                                    navigator.clipboard
                                                                        .writeText(rec.passcode!)
                                                                        .then(() =>
                                                                            toast.success(
                                                                                'Passcode copied'
                                                                            )
                                                                        )
                                                                        .catch(() =>
                                                                            toast.error(
                                                                                'Could not copy'
                                                                            )
                                                                        );
                                                                }}
                                                                title={`Recording passcode: ${rec.passcode}. Click to copy in case Zoom prompts.`}
                                                            >
                                                                <Copy />
                                                                Passcode
                                                            </MyButton>
                                                        )}
                                                    </>
                                                )}
                                                {canSaveToLibrary && (
                                                    <MyButton
                                                        type="button"
                                                        buttonType="secondary"
                                                        scale="small"
                                                        onClick={() => handleSyncToS3(rec.scheduleId)}
                                                        disable={syncingS3Schedules.has(
                                                            rec.scheduleId
                                                        )}
                                                        title="Save this recording to the Vacademy library so it stays available after Zoom's ~30-day auto-delete"
                                                    >
                                                        <CloudDownload />
                                                        {syncingS3Schedules.has(rec.scheduleId)
                                                            ? 'Saving…'
                                                            : 'Save to library'}
                                                    </MyButton>
                                                )}
                                                {needsDriveUpload && (
                                                    <RecordingDriveUploadAction
                                                        rec={rec}
                                                        onAttached={(scheduleId, recordings) =>
                                                            setRefreshedRecordings((prev) => ({
                                                                ...prev,
                                                                [scheduleId]: recordings,
                                                            }))
                                                        }
                                                    />
                                                )}
                                                <RecordingYoutubeAction
                                                    rec={rec}
                                                    featureEnabled={youtubeFeatureEnabled}
                                                />
                                                <RecordingTranscribeAction
                                                    rec={rec}
                                                    batches={
                                                        sessionData?.schedule
                                                            ?.package_session_details ?? undefined
                                                    }
                                                />
                                            </div>

                                            {canAddRecordings && (
                                                <AddRecordingToCourseCard
                                                    sessionId={sessionId}
                                                    scheduleId={rec.scheduleId}
                                                    sessionTitle={sessionData?.schedule?.title}
                                                    recording={rec}
                                                    batches={contentLinkBatches}
                                                    needsSaveToLibraryFirst={canSaveToLibrary}
                                                    onSaveToLibrary={() =>
                                                        handleSyncToS3(rec.scheduleId)
                                                    }
                                                    showAddAction={
                                                        instituteLiveSessionSettings.lmsConnection
                                                            .recordingAddToCourseEnabled
                                                    }
                                                />
                                            )}
                                        </div>
                                    );
                                })}
                            </SectionCard>
                        ) : (
                            groupedSchedules.some((day) =>
                                day.sessions.some((s) => s.status === 'past')
                            ) && (
                                <SectionCard title="Recordings">
                                    <EmptyState
                                        compact
                                        title="No recordings yet"
                                        description="Recordings are usually ready 10–20 min after the session ends."
                                        action={
                                            <>
                                                <MyButton
                                                    type="button"
                                                    buttonType="secondary"
                                                    onClick={handleRefreshRecordings}
                                                    disable={isRefreshing || isSyncing}
                                                >
                                                    <RefreshCw
                                                        className={cn(isRefreshing && 'animate-spin')}
                                                    />
                                                    {isRefreshing ? 'Checking...' : 'Refresh'}
                                                </MyButton>
                                                {isBbbSession && canShowSyncButton && (
                                                    <MyButton
                                                        type="button"
                                                        buttonType="secondary"
                                                        onClick={handleSyncFromBbb}
                                                        disable={isSyncing || isRefreshing}
                                                    >
                                                        <CloudDownload />
                                                        {isSyncing
                                                            ? 'Syncing...'
                                                            : 'Sync from Vacademy Meet Platform'}
                                                    </MyButton>
                                                )}
                                                {isMeetSession && (
                                                    <MyButton
                                                        type="button"
                                                        buttonType="secondary"
                                                        onClick={handleSyncGoogleRecordings}
                                                        disable={isSyncing || isRefreshing}
                                                    >
                                                        <CloudDownload />
                                                        {isSyncing ? 'Syncing…' : 'Sync recordings now'}
                                                    </MyButton>
                                                )}
                                            </>
                                        }
                                    >
                                        {isBbbSession && canShowSyncButton && (
                                            <p className="max-w-md text-pretty text-caption text-neutral-600">
                                                Fetching recordings directly from the meeting server
                                                may temporarily increase its load. Use only if
                                                recordings haven&apos;t appeared after 2 hours.
                                            </p>
                                        )}
                                        {isMeetSession && (
                                            <p className="max-w-md text-pretty text-caption text-neutral-600">
                                                Google Meet recordings are saved to the
                                                organizer&apos;s Google Drive and usually appear
                                                10–30 min after the session ends.
                                            </p>
                                        )}
                                    </EmptyState>
                                </SectionCard>
                            )
                        )}

                        {isRecurring && groupedSchedules.length > 0 && (
                            <SectionCard
                                title={
                                    <>
                                        Scheduled Sessions
                                        <span className="ms-2 font-normal text-neutral-500">
                                            {groupedSchedules.length} days
                                        </span>
                                    </>
                                }
                                actions={
                                    <Segmented
                                        size="small"
                                        label="View"
                                        value={viewMode}
                                        onChange={setViewMode}
                                        options={[
                                            { value: 'list', label: 'List', icon: List },
                                            {
                                                value: 'calendar',
                                                label: 'Calendar',
                                                icon: CalendarIcon,
                                            },
                                        ]}
                                    />
                                }
                                bodyClassName="space-y-4"
                            >
                                {/* With no class left to start, the card above is not there to say
                                    whether the meetings are set up. */}
                                {!startClass && provisionBadge}
                                {viewMode === 'list' ? (
                                    <>
                                        <Accordion type="multiple" className="w-full">
                                            {groupedSchedules
                                                .slice(
                                                    (currentPage - 1) * itemsPerPage,
                                                    currentPage * itemsPerPage
                                                )
                                                .map((daySchedule) => (
                                                    <AccordionItem
                                                        value={daySchedule.date}
                                                        key={daySchedule.date}
                                                        className="last:border-0"
                                                    >
                                                        <AccordionTrigger className="py-3 hover:no-underline">
                                                            <span className="flex flex-1 items-center justify-between gap-3 pe-3">
                                                                <span className="text-body font-medium text-neutral-900">
                                                                    {classDay(daySchedule.date)}
                                                                </span>
                                                                <span className="text-caption font-normal text-neutral-600">
                                                                    {daySchedule.sessions.length}{' '}
                                                                    session
                                                                    {daySchedule.sessions.length !== 1
                                                                        ? 's'
                                                                        : ''}
                                                                </span>
                                                            </span>
                                                        </AccordionTrigger>
                                                        <AccordionContent className="space-y-3">
                                                            <DefaultClassFacts
                                                                session={daySchedule.sessions[0]}
                                                                labels={{
                                                                    name: 'Class Name',
                                                                    link: 'Link',
                                                                    button: 'Custom Button',
                                                                }}
                                                            />
                                                            <div className="divide-y divide-neutral-100">
                                                                {daySchedule.sessions.map((session) => {
                                                                    const start =
                                                                        resolveHostAction(session);
                                                                    return (
                                                                        <div
                                                                            key={session.id}
                                                                            className="py-2"
                                                                        >
                                                                            <ClassTimeRow
                                                                                when={classClock(
                                                                                    daySchedule.date,
                                                                                    session.time
                                                                                )}
                                                                                minutes={
                                                                                    session.duration
                                                                                }
                                                                                live={
                                                                                    session.status ===
                                                                                    'live'
                                                                                }
                                                                                action={
                                                                                    start ? (
                                                                                        <CardLink
                                                                                            onClick={
                                                                                                start
                                                                                            }
                                                                                        >
                                                                                            {hostLabel}
                                                                                        </CardLink>
                                                                                    ) : (
                                                                                        <a
                                                                                            href={
                                                                                                session.link
                                                                                            }
                                                                                            target="_blank"
                                                                                            rel="noopener noreferrer"
                                                                                            className="text-body font-medium text-primary-600 underline-offset-4 hover:underline"
                                                                                        >
                                                                                            Join
                                                                                        </a>
                                                                                    )
                                                                                }
                                                                            />
                                                                        </div>
                                                                    );
                                                                })}
                                                            </div>
                                                        </AccordionContent>
                                                    </AccordionItem>
                                                ))}
                                        </Accordion>
                                        {dayPages > 1 && (
                                            <MyPagination
                                                currentPage={currentPage - 1}
                                                totalPages={dayPages}
                                                onPageChange={(page) => setCurrentPage(page + 1)}
                                            />
                                        )}
                                    </>
                                ) : (
                                    <SessionCalendarView
                                        schedules={groupedSchedules}
                                        getHostAction={resolveHostAction}
                                        hostLabel={hostLabel}
                                    />
                                )}
                            </SectionCard>
                        )}
                    </div>

                    {/* Side column */}
                    <div className="w-full shrink-0 space-y-6 lg:sticky lg:top-24 lg:w-72 lg:self-start">
                        <SectionCard
                            title="Session Settings"
                            actions={
                                canEditSessions && (
                                    <CardLink onClick={handleEditSession}>Edit</CardLink>
                                )
                            }
                        >
                            <dl className="-my-2 divide-y divide-neutral-100">
                                <SettingItem
                                    label="Waiting Room"
                                    value={
                                        schedule.waiting_room_time &&
                                        Number(schedule.waiting_room_time) > 0
                                            ? `${schedule.waiting_room_time} mins before`
                                            : 'Disabled'
                                    }
                                />
                                <SettingItem
                                    label="Allow Rewind"
                                    value={schedule.allow_rewind ? 'Yes' : 'No'}
                                />
                                <SettingItem
                                    label="Allow Pause"
                                    value={schedule.allow_play_pause ? 'Yes' : 'No'}
                                />
                                <SettingItem
                                    label="Streaming Type"
                                    value={
                                        schedule.session_streaming_service_type === 'embed'
                                            ? 'Embed in App'
                                            : 'Redirect'
                                    }
                                />
                            </dl>
                        </SectionCard>

                        {uniqueNotifications.length > 0 && (
                            <SectionCard
                                title="Notifications"
                                actions={
                                    canEditSessions && (
                                        <CardLink onClick={handleEditSession}>Edit</CardLink>
                                    )
                                }
                            >
                                <ul className="-my-2 divide-y divide-neutral-100">
                                    {uniqueNotifications.map((notification: any, index: number) => (
                                        <li
                                            key={`${notification.type}-${index}`}
                                            className="flex flex-col py-2"
                                        >
                                            <span className="flex items-baseline justify-between gap-3">
                                                <span className="text-body font-medium text-neutral-900">
                                                    {sentenceCase(notification.type)}
                                                </span>
                                                {notification.time && (
                                                    <span className="shrink-0 text-caption tabular-nums text-neutral-600">
                                                        {clockOf(notification.time)}
                                                    </span>
                                                )}
                                            </span>
                                            <span className="text-caption text-neutral-600 empty:hidden">
                                                {[
                                                    notification.notifyBy.mail && 'Email',
                                                    notification.notifyBy.whatsapp && 'WhatsApp',
                                                ]
                                                    .filter(Boolean)
                                                    .join(', ')}
                                            </span>
                                        </li>
                                    ))}
                                </ul>
                            </SectionCard>
                        )}

                        {(schedule.thumbnail_file_id ||
                            schedule.background_score_file_id ||
                            schedule.cover_file_id) && (
                            <SectionCard title="Media Files" bodyClassName="space-y-4">
                                {schedule.thumbnail_file_id && (
                                    <MediaPicture
                                        label="Thumbnail"
                                        url={thumbnailUrl}
                                        alt="Session Thumbnail"
                                    />
                                )}
                                {schedule.cover_file_id && (
                                    <MediaPicture label="Cover" url={coverUrl} alt="Session Cover" />
                                )}
                                {schedule.background_score_file_id && (
                                    <p className="text-body text-neutral-800">
                                        Background music attached
                                    </p>
                                )}
                            </SectionCard>
                        )}
                    </div>
                </div>
            </div>
        </LayoutContainer>
    );
}

/** The time of day a class starts, from the day and time it is stored with: "10:00 am". */
const classClock = (day: string, time: string): string => clockOf(`${day}T${time}`) || time;

/** Just the time of a moment: "10:00 am". */
const clockOf = (moment: string | Date): string =>
    formatDateTime(moment, { day: undefined, month: undefined, year: undefined });

/** "Mon, 4 Jan, 10:00 am" */
const classDayAndTime = (session: { time: string; startDate?: Date }): string =>
    (session.startDate &&
        formatDateTime(session.startDate, { weekday: 'short', year: undefined })) ||
    session.time;

/** "Monday, 4 January 2027" */
const classDay = (day: string): string =>
    formatDate(`${day}T00:00:00`, { weekday: 'long', month: 'long' }) || day;

const sentenceCase = (code: string): string => {
    const words = code.replace(/_/g, ' ').trim().toLowerCase();
    return words.charAt(0).toUpperCase() + words.slice(1);
};

function MediaPicture({ label, url, alt }: { label: string; url: string | null; alt: string }) {
    return (
        <figure className="space-y-1.5">
            <figcaption className="text-caption text-neutral-600">{label}</figcaption>
            {url ? (
                <img
                    src={url}
                    alt={alt}
                    className="aspect-video w-full rounded-lg border border-neutral-200 object-cover"
                />
            ) : (
                <Skeleton className="aspect-video w-full rounded-lg" />
            )}
        </figure>
    );
}

function SettingItem({ label, value }: { label: string; value: string }) {
    return (
        <div className="flex items-start justify-between gap-3 py-2">
            <dt className="min-w-0 text-body text-neutral-600">{label}</dt>
            <dd className="shrink-0 text-end text-body font-medium text-neutral-900">{value}</dd>
        </div>
    );
}

/**
 * Per-recording YouTube action. Three states:
 *   - youtubeVideoUrl present → "Open on YouTube"
 *   - Recording has a fileId, no upload yet → "Upload to YouTube"
 *   - Recording still processing (no fileId yet) → render nothing
 *
 * Triggering an upload here is enough — the worker picks it up and the
 * Settings → YouTube page tracks the job. Once the worker finishes the
 * youtubeVideoUrl stamps onto the recording entry and the link replaces
 * the button on the next refresh.
 */
function RecordingYoutubeAction({
    rec,
    featureEnabled,
}: {
    rec: MeetingRecording & { scheduleId: string };
    featureEnabled: boolean;
}) {
    const [queued, setQueued] = useState(false);
    const { mutate, isPending } = useMutation({
        mutationFn: () =>
            enqueueYoutubeUpload({
                scheduleId: rec.scheduleId,
                recordingId: rec.recordingId,
                fileId: rec.fileId,
            }),
        onSuccess: () => {
            setQueued(true);
            toast.success('Queued for YouTube upload');
        },
        onError: (err: unknown) => {
            const msg =
                (err as { response?: { data?: { message?: string } } })?.response?.data?.message ??
                'Could not queue YouTube upload';
            toast.error(msg);
        },
    });

    if (rec.youtubeVideoUrl) {
        return (
            <MyButton asChild buttonType="secondary" scale="small">
                <a
                    href={rec.youtubeVideoUrl}
                    target="_blank"
                    rel="noopener noreferrer"
                    title="Open on YouTube"
                >
                    <Video />
                    YouTube
                </a>
            </MyButton>
        );
    }
    if (!rec.fileId) return null;
    if (!featureEnabled) return null;
    return (
        <MyButton
            type="button"
            buttonType="secondary"
            scale="small"
            onClick={() => mutate()}
            disable={isPending || queued}
            title="Upload this recording to your connected YouTube channel"
        >
            <CloudDownload className={cn(isPending && 'animate-pulse')} />
            {queued ? 'Queued' : isPending ? 'Queueing…' : 'Upload to YouTube'}
        </MyButton>
    );
}

/**
 * Process-recording / transcription action — sibling of RecordingYoutubeAction.
 *
 * States:
 *   - no row     → "Process Recording" button (POST transcribe)
 *   - QUEUED     → disabled "Processing…" (poll every 30s)
 *   - RUNNING    → disabled "Processing…" (poll every 30s)
 *   - COMPLETED  → "Show Transcript" (the dialog offers an assessment or study notes)
 *   - FAILED     → "Retry Transcription"
 */
function RecordingTranscribeAction({
    rec,
    batches,
}: {
    rec: MeetingRecording & { scheduleId: string };
    batches?: Array<{
        package_session_id: string;
        package_name: string;
        level_name?: string;
        session_name?: string;
    }>;
}) {
    const [status, setStatus] = useState<TranscriptStatus | null>(rec.transcriptStatus ?? null);
    const [detectedLanguage, setDetectedLanguage] = useState<string | undefined>(rec.detectedLanguage);
    const [errorMessage, setErrorMessage] = useState<string | undefined>(rec.transcriptionError);
    const [assessmentModalOpen, setAssessmentModalOpen] = useState(false);
    const [transcriptModalOpen, setTranscriptModalOpen] = useState(false);
    // When the teacher reuses a past paper from the Transcript dialog, we
    // stash the artifact here and pass it as `initialArtifact` so the
    // assessment modal opens straight into Preview state — skipping the
    // form + LLM call.
    const [reuseArtifact, setReuseArtifact] = useState<AssessmentArtifact | null>(null);
    const [sourceTextUrl, setSourceTextUrl] = useState<string | undefined>();
    const [englishTextUrl, setEnglishTextUrl] = useState<string | undefined>();
    // Cached LLM-generated study notes. Populated from the transcription
    // status response and refreshed whenever the user regenerates (the
    // dialog calls saveStudyNotes and returns the updated row).
    const [savedNotesMarkdown, setSavedNotesMarkdown] = useState<string | undefined>();
    const [savedNotesGeneratedAt, setSavedNotesGeneratedAt] = useState<string | undefined>();
    const [transcribeConfirmOpen, setTranscribeConfirmOpen] = useState(false);

    // Institute-level kill switch for the transcription feature. Defaults to
    // false (see `DEFAULT_LIVE_SESSION_SETTINGS.recordingTranscriptionEnabled`)
    // so transcription stays opt-in until an admin turns it on in
    // Settings → Live Session Settings → Recording Transcription.
    const { settings: liveSessionSettings } = useLiveSessionSettings();

    // Live "≈ N credits" preview for transcription, priced per audio-minute from
    // the recording's known duration. Read-only — nothing is deducted in Phase 1.
    const transcriptionPreview = useToolCostPreview('transcription', {
        duration_seconds: rec.durationSeconds,
    });

    const handleData = useCallback((data: RecordingTranscriptionStatus) => {
        setStatus(data.status);
        setDetectedLanguage(data.detectedLanguage ?? undefined);
        setErrorMessage(data.errorMessage ?? undefined);
        setSourceTextUrl(data.sourceTextUrl ?? undefined);
        setEnglishTextUrl(data.englishTextUrl ?? undefined);
        setSavedNotesMarkdown(data.savedNotesMarkdown ?? undefined);
        setSavedNotesGeneratedAt(data.savedNotesGeneratedAt ?? undefined);
    }, []);

    // Alert the user on the RUNNING → COMPLETED transition. Two channels:
    //   1. Sonner toast (only visible when the tab has focus).
    //   2. Web Notifications API (visible even when the tab is in the
    //      background or another app is foreground), best-effort.
    // We only fire on a real transition — not when the COMPLETED status
    // is loaded on initial mount — so the user isn't spammed every time
    // they re-open the page.
    const prevStatusRef = useRef<TranscriptStatus | null>(rec.transcriptStatus ?? null);
    useEffect(() => {
        const prev = prevStatusRef.current;
        prevStatusRef.current = status;
        if (status !== 'COMPLETED') return;
        if (prev !== 'QUEUED' && prev !== 'RUNNING') return;
        const labelTitle = 'Transcript ready';
        const labelBody = detectedLanguage
            ? `Your recording transcript (${detectedLanguage.toUpperCase()}) finished processing.`
            : 'Your recording transcript finished processing.';
        toast.success(`${labelTitle} — ${labelBody}`);
        // Web Notifications — request permission lazily on the first
        // transcript completion the user sees. If they decline once,
        // the browser remembers and we never re-prompt.
        if (typeof window !== 'undefined' && 'Notification' in window) {
            const fire = () => {
                try {
                    new Notification(labelTitle, {
                        body: labelBody,
                        icon: '/favicon.ico',
                        tag: `transcript-${rec.recordingId}`,
                    });
                } catch {
                    // Some browsers throw if the page is sandboxed —
                    // safe to swallow, the toast already fired.
                }
            };
            if (Notification.permission === 'granted') {
                fire();
            } else if (Notification.permission !== 'denied') {
                Notification.requestPermission().then((perm) => {
                    if (perm === 'granted') fire();
                });
            }
        }
    }, [status, detectedLanguage, rec.recordingId]);

    // Status lifecycle. The recordings-list payload's transcriptStatus can be
    // stale or null, so we ALWAYS fetch the live status once on mount — this is
    // what makes an in-progress job (or an already-finished transcript) surface
    // automatically, without the user having to click "Process Recording" to
    // find out. While a job is in flight we poll every 10s so the row
    // auto-advances QUEUED/RUNNING → COMPLETED/FAILED; polling halts on a
    // terminal state. We also re-check when the tab regains focus. The mount
    // fetch additionally loads the sourceTextUrl/englishTextUrl the list endpoint
    // omits (needed by the viewer modal).
    const polling = status === 'QUEUED' || status === 'RUNNING';
    useQuery({
        queryKey: ['recording-transcribe', rec.scheduleId, rec.recordingId],
        queryFn: async () => {
            const data = await getTranscriptionStatus(rec.scheduleId, rec.recordingId);
            handleData(data);
            return data;
        },
        enabled: true,
        // Poll on the row's current status too, not only the last GET result: "Process Recording"
        // sets it to QUEUED from the POST response, and keying on query data alone never started
        // the poll, so the row sat on "Transcribing…" until the tab regained focus or a reload.
        refetchInterval: (query) => {
            const s = query.state.data?.status;
            return polling || s === 'QUEUED' || s === 'RUNNING' ? 10_000 : false;
        },
        refetchOnWindowFocus: true,
    });

    const { mutate, isPending } = useMutation({
        mutationFn: () => processRecording(rec.scheduleId, rec.recordingId),
        onSuccess: (data) => {
            handleData(data);
            toast.success('Transcription started');
        },
        onError: (err: unknown) => {
            // Backend ErrorInfo is { url, ex, responseCode, date } — there is no
            // `message` field, and the gateway maps the service's 409 to HTTP 511,
            // so neither `response.data.message` nor `response.status === 409` ever
            // matched (every failure fell through to the generic "Could not start
            // transcription"). The human-readable reason lives in `ex`/`responseCode`,
            // formatted like: 409 CONFLICT "Transcription already in progress (status=RUNNING)".
            const data = (
                err as {
                    response?: { data?: { ex?: string; responseCode?: string; message?: string } };
                }
            )?.response?.data;
            const raw = data?.ex ?? data?.responseCode ?? data?.message;
            // Prefer the quoted reason; fall back to the raw string.
            const msg = raw?.match(/"([^"]+)"/)?.[1] ?? raw;
            // HTTP status is unreliable (511), so detect the "already in progress"
            // conflict from the message text itself.
            const alreadyRunning = /already in progress|CONFLICT/i.test(raw ?? '');
            if (alreadyRunning) {
                toast.info(msg ?? 'Transcription is already in progress');
            } else {
                toast.error(msg ?? 'Could not start transcription');
            }
        },
    });

    if (status === 'COMPLETED') {
        // Single entrypoint when transcript is ready — opens an actions
        // dialog where the teacher picks between generating an assessment
        // or generating study notes. Keeps the recording row uncluttered.
        return (
            <>
                <MyButton
                    type="button"
                    buttonType="secondary"
                    scale="small"
                    onClick={() => setTranscriptModalOpen(true)}
                    title="View transcript and choose a next action"
                >
                    <FileAudio />
                    Show Transcript
                </MyButton>

                <TranscriptActionsDialog
                    open={transcriptModalOpen}
                    onOpenChange={setTranscriptModalOpen}
                    linkedBatches={batches}
                    scheduleId={rec.scheduleId}
                    recordingId={rec.recordingId}
                    sourceTextUrl={sourceTextUrl}
                    englishTextUrl={englishTextUrl}
                    detectedLanguage={detectedLanguage}
                    recordingTitle={rec.recordingId}
                    savedNotesMarkdown={savedNotesMarkdown}
                    savedNotesGeneratedAt={savedNotesGeneratedAt}
                    onSavedNotesChange={(markdown, generatedAt) => {
                        setSavedNotesMarkdown(markdown);
                        setSavedNotesGeneratedAt(generatedAt);
                    }}
                    onCreateAssessment={() => {
                        setReuseArtifact(null);
                        setTranscriptModalOpen(false);
                        setAssessmentModalOpen(true);
                    }}
                    onOpenArtifact={(artifact) => {
                        setReuseArtifact(artifact);
                        setAssessmentModalOpen(true);
                    }}
                />

                <CreateAssessmentFromRecordingModal
                    open={assessmentModalOpen}
                    onOpenChange={(next) => {
                        setAssessmentModalOpen(next);
                        if (!next) {
                            // Clear the reuse artifact on close so the next
                            // "Create Assessment" click lands in the empty
                            // form state, not Preview with stale data.
                            setReuseArtifact(null);
                        }
                    }}
                    scheduleId={rec.scheduleId}
                    recordingId={rec.recordingId}
                    detectedLanguage={detectedLanguage}
                    batches={batches}
                    sourceTextUrl={sourceTextUrl}
                    englishTextUrl={englishTextUrl}
                    initialArtifact={reuseArtifact}
                />
            </>
        );
    }

    if (status === 'FAILED') {
        return (
            <MyButton
                type="button"
                buttonType="secondary"
                scale="small"
                onClick={() => mutate()}
                disable={isPending}
                title={errorMessage ?? 'Transcription failed — click to retry'}
            >
                <AlertTriangle className="text-danger-600" />
                Retry Transcription
            </MyButton>
        );
    }

    const inFlight = polling || isPending;
    // Stage-specific label so the admin can see what's actually happening,
    // not just a generic spinner.
    const processingLabel =
        status === 'QUEUED' ? 'Queued…' : status === 'RUNNING' ? 'Transcribing…' : 'Processing…';

    // Hide the "Process Recording" entry point when the institute has the
    // transcription feature disabled. We only gate the *new-job* affordance —
    // the COMPLETED / FAILED / RUNNING / QUEUED branches above remain
    // reachable so existing transcripts stay viewable and in-flight jobs
    // keep polling regardless of the toggle.
    if (!liveSessionSettings.recordingTranscriptionEnabled) {
        return null;
    }

    // Above this estimated cost (or if the balance would go low) we confirm
    // before kicking off transcription. Preview-only in Phase 1 (no deduction).
    const TRANSCRIBE_CONFIRM_THRESHOLD = 20;
    const startTranscription = () => {
        const needsConfirm =
            (transcriptionPreview.credits != null &&
                transcriptionPreview.credits >= TRANSCRIBE_CONFIRM_THRESHOLD) ||
            transcriptionPreview.isLowBalanceAfter;
        if (needsConfirm) {
            setTranscribeConfirmOpen(true);
            return;
        }
        mutate();
    };

    return (
        <div className="flex flex-wrap items-center gap-2">
            <MyButton
                type="button"
                buttonType="secondary"
                scale="small"
                onClick={startTranscription}
                disable={inFlight}
                title="Generate transcript (English + source language) and detect the audio language"
            >
                <FileAudio className={cn(inFlight && 'animate-pulse')} />
                {inFlight ? processingLabel : 'Process Recording'}
                {/* The cost sits inside the button. Hidden while a job is running, because it is
                    an estimate made before; amber when the balance would not cover it. */}
                {!inFlight && rec.durationSeconds > 0 && (
                    <span
                        className={cn(
                            'inline-flex items-center gap-1 border-s border-neutral-200 ps-2 font-medium',
                            transcriptionPreview.sufficient === false
                                ? 'text-warning-700'
                                : 'text-neutral-600'
                        )}
                    >
                        <AiMark />
                        {transcriptionPreview.isLoading || transcriptionPreview.credits == null
                            ? '…'
                            : transcriptionPreview.credits}{' '}
                        credits
                    </span>
                )}
            </MyButton>
            <ToolCostConfirmDialog
                open={transcribeConfirmOpen}
                onOpenChange={setTranscribeConfirmOpen}
                credits={transcriptionPreview.credits}
                currentBalance={transcriptionPreview.currentBalance}
                balanceAfter={transcriptionPreview.balanceAfter}
                sufficient={transcriptionPreview.sufficient}
                coverage={transcriptionPreview.coverage}
                heading="Process this recording?"
                confirmLabel="Process Recording"
                onConfirm={() => mutate()}
            />
        </div>
    );
}
