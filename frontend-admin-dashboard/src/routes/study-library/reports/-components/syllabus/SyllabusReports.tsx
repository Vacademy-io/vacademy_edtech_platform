import { useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import type { ColumnDef } from '@tanstack/react-table';
import { toast } from 'sonner';
import { DownloadSimple, FilePdf } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { MyTable } from '@/components/design-system/table';
import { MyPagination } from '@/components/design-system/pagination';
import { StatusChip, type StatusType } from '@/components/design-system/status-chips';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { fetchEligibleOrgUsers } from '@/routes/manage-institute/teams/-services/institute-users-service';
import {
    fetchCompletionReport,
    fetchPlanVsDelivered,
    fetchStudentsBehindReport,
    syllabusError,
    syllabusKeys,
    type BehindRow,
    type CompletionRow,
    type PlanVsDeliveredRow,
    type LessonNoteToReview,
    fetchLessonNotesToReview,
    reviewLessonNote,
    useSyllabusSettings,
} from '@/services/syllabus-tracking';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Textarea } from '@/components/ui/textarea';
import { Label } from '@/components/ui/label';
import { fmtDate } from '@/routes/study-library/courses/course-details/-components/syllabus/format';
import { buildReportCsv, csvFileName, downloadCsv } from '../../-utils/reportCsv';
import { exportSyllabusPdf } from '../../-utils/exportSyllabusPdf';
import { resolveInstituteLogoUrl } from '../live/-utils/instituteLogo';
import { ReportHeader } from '../reportUi';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';

const PAGE_SIZE = 25;

const STATE_LABEL: Record<CompletionRow['state'], string> = {
    NOT_STARTED: 'Not started',
    ON_SCHEDULE: 'On schedule',
    BEHIND: 'Behind',
    AHEAD: 'Ahead',
};
const STATE_TONE: Record<CompletionRow['state'], StatusType> = {
    NOT_STARTED: 'INFO',
    ON_SCHEDULE: 'SUCCESS',
    BEHIND: 'DANGER',
    AHEAD: 'SUCCESS',
};
const PLAN_LABEL: Record<PlanVsDeliveredRow['status'], string> = {
    TAUGHT: 'Taught',
    OVERDUE: 'Overdue',
    PLANNED: 'Planned',
};
const PLAN_TONE: Record<PlanVsDeliveredRow['status'], StatusType> = {
    TAUGHT: 'SUCCESS',
    OVERDUE: 'DANGER',
    PLANNED: 'INFO',
};

const pct = (n: number) => `${Math.round(n)}%`;
const slots = (n: number, unit: BehindRow['slot_unit']) =>
    `${n} ${unit === 'WEEKS' ? (n === 1 ? 'week' : 'weeks') : n === 1 ? 'class' : 'classes'}`;

function page<T>(rows: T[], p: number) {
    return {
        content: rows.slice(p * PAGE_SIZE, (p + 1) * PAGE_SIZE),
        total_pages: Math.max(1, Math.ceil(rows.length / PAGE_SIZE)),
        page_no: p,
        page_size: PAGE_SIZE,
        total_elements: rows.length,
        last: (p + 1) * PAGE_SIZE >= rows.length,
    };
}

function useTeacherNames() {
    const instituteId = getCurrentInstituteId();
    const q = useQuery({
        queryKey: ['syllabus-tracking', 'teachers', instituteId],
        queryFn: () => fetchEligibleOrgUsers(instituteId ?? ''),
        enabled: !!instituteId,
        staleTime: 10 * 60_000,
    });
    return useMemo(() => {
        const m = new Map((q.data ?? []).map((u) => [u.id, u.full_name]));
        return (ids: string | null) =>
            (ids ?? '')
                .split(',')
                .map((id) => m.get(id.trim()))
                .filter(Boolean)
                .join(', ');
    }, [q.data]);
}

function useBrand() {
    const details = useInstituteDetailsStore((s) => s.instituteDetails);
    return async () => ({
        instituteName: details?.institute_name || 'Vacademy',
        logoUrl: await resolveInstituteLogoUrl(details?.institute_logo_file_id),
    });
}

function ErrorBox({ message, onRetry }: { message: string; onRetry: () => void }) {
    return (
        <div className="flex flex-col items-start gap-2 rounded-md border border-danger-200 bg-danger-50 p-6">
            <p className="text-subtitle font-semibold text-danger-700">The report could not be loaded</p>
            <p className="text-body text-danger-700">{message}</p>
            <MyButton buttonType="secondary" scale="small" onClick={onRetry}>
                Try again
            </MyButton>
        </div>
    );
}

function EmptyBox({ title, body }: { title: string; body: string }) {
    return (
        <div className="flex flex-col items-start gap-1 rounded-md border border-neutral-200 bg-neutral-50 p-6">
            <p className="text-subtitle font-semibold text-neutral-800">{title}</p>
            <p className="text-body text-neutral-600">{body}</p>
        </div>
    );
}

function ExportButtons({ onCsv, onPdf, disabled }: { onCsv: () => void; onPdf: () => Promise<void>; disabled: boolean }) {
    const [busy, setBusy] = useState(false);
    return (
        <>
            <MyButton buttonType="secondary" scale="small" onClick={onCsv} disable={disabled}>
                <DownloadSimple size={16} /> CSV
            </MyButton>
            <MyButton
                buttonType="secondary"
                scale="small"
                disable={disabled || busy}
                onClick={async () => {
                    setBusy(true);
                    try {
                        await onPdf();
                    } catch {
                        toast.error('The PDF could not be made. Please try again.');
                    } finally {
                        setBusy(false);
                    }
                }}
            >
                <FilePdf size={16} /> {busy ? 'Making PDF…' : 'PDF'}
            </MyButton>
        </>
    );
}

type ReportTab = 'completion' | 'behind' | 'notes';

export default function SyllabusReports() {
    const [tab, setTab] = useState<ReportTab>('completion');
    const settings = useSyllabusSettings();
    const notesOn = settings.data?.lesson_notes === true && settings.data?.lesson_note_approval !== false;
    return (
        <div className="space-y-4 py-4">
            <Tabs value={tab} onValueChange={(v) => setTab(v as ReportTab)}>
                <TabsList>
                    <TabsTrigger value="completion">Batch completion</TabsTrigger>
                    <TabsTrigger value="behind">Students behind</TabsTrigger>
                    {notesOn && <TabsTrigger value="notes">Lesson notes to review</TabsTrigger>}
                </TabsList>
                <TabsContent value="completion" className="space-y-4">
                    <CompletionReport />
                </TabsContent>
                <TabsContent value="behind" className="space-y-4">
                    <BehindReport />
                </TabsContent>
                {notesOn && (
                    <TabsContent value="notes" className="space-y-4">
                        <ReviewQueue />
                    </TabsContent>
                )}
            </Tabs>
        </div>
    );
}

// ── Batch completion ─────────────────────────────────────────────────────────

function CompletionReport() {
    const instituteId = getCurrentInstituteId() ?? '';
    const q = useQuery({ queryKey: syllabusKeys.reportCompletion(instituteId), queryFn: fetchCompletionReport });
    const names = useTeacherNames();
    const brand = useBrand();
    const [p, setP] = useState(0);
    const [open, setOpen] = useState<CompletionRow | null>(null);
    const rows = q.data ?? [];
    const behind = rows.filter((r) => r.state === 'BEHIND').length;
    const avg = rows.length ? rows.reduce((a, r) => a + r.taught_pct, 0) / rows.length : 0;

    const columns = useMemo<ColumnDef<CompletionRow>[]>(
        () => [
            {
                id: 'batch',
                header: 'Batch',
                size: 260,
                cell: ({ row }) => (
                    <div className="min-w-0">
                        <p className="truncate text-body font-medium text-neutral-800">{row.original.batch}</p>
                        <p className="truncate text-caption text-neutral-500">
                            {[row.original.course, row.original.level].filter(Boolean).join(' · ')}
                        </p>
                    </div>
                ),
            },
            {
                id: 'taught',
                header: 'Taught',
                size: 120,
                cell: ({ row }) => (
                    <span className="text-body text-neutral-800">
                        {pct(row.original.taught_pct)}{' '}
                        <span className="text-caption text-neutral-500">
                            ({row.original.taught}/{row.original.total})
                        </span>
                    </span>
                ),
            },
            {
                id: 'planned',
                header: 'Planned by today',
                size: 140,
                cell: ({ row }) => <span className="text-body text-neutral-700">{pct(row.original.planned_pct)}</span>,
            },
            {
                id: 'state',
                header: 'Status',
                size: 150,
                cell: ({ row }) => (
                    <StatusChip
                        text={
                            row.original.state === 'BEHIND'
                                ? `Behind by ${row.original.behind_portions}`
                                : STATE_LABEL[row.original.state]
                        }
                        textSize="text-caption"
                        status={STATE_TONE[row.original.state]}
                    />
                ),
            },
            {
                id: 'teachers',
                header: 'Teachers',
                size: 180,
                cell: ({ row }) => (
                    <span className="truncate text-caption text-neutral-600">
                        {names(row.original.teacher_ids) || '—'}
                    </span>
                ),
            },
            {
                id: 'open',
                header: '',
                size: 150,
                cell: ({ row }) => (
                    <MyButton buttonType="text" scale="small" onClick={() => setOpen(row.original)}>
                        Plan vs delivered
                    </MyButton>
                ),
            },
        ],
        [names]
    );

    const csv = () =>
        downloadCsv(
            csvFileName('syllabus-completion'),
            buildReportCsv([
                {
                    headers: ['Course', 'Level', 'Batch', 'Syllabus', 'Start', 'Portions', 'Taught', 'Taught %',
                        'Planned by today %', 'Status', 'Behind by', 'Teachers'],
                    rows: rows.map((r) => [r.course, r.level, r.batch, r.syllabus, r.start_date, r.total, r.taught,
                        r.taught_pct, r.planned_pct, STATE_LABEL[r.state], r.behind_portions, names(r.teacher_ids)]),
                },
            ])
        );
    const pdf = async () =>
        exportSyllabusPdf({
            ...(await brand()),
            title: 'Syllabus completion',
            subtitle: 'Syllabus completion by batch',
            info: [{ label: 'As of', value: fmtDate(new Date().toISOString().slice(0, 10)) }],
            cards: [
                { label: 'Batches with a plan', value: String(rows.length) },
                { label: 'Behind plan', value: String(behind) },
                { label: 'Average taught', value: pct(avg) },
            ],
            tableTitle: 'Batches',
            head: ['Batch', 'Course · Level', 'Taught', 'Planned by today', 'Status', 'Teachers'],
            body: rows.map((r) => [r.batch, [r.course, r.level].filter(Boolean).join(' · '),
                `${pct(r.taught_pct)} (${r.taught}/${r.total})`, pct(r.planned_pct),
                r.state === 'BEHIND' ? `Behind by ${r.behind_portions}` : STATE_LABEL[r.state],
                names(r.teacher_ids) || '—']),
            fileName: 'syllabus-completion',
        });

    if (q.isError) return <ErrorBox message={syllabusError(q.error, 'Please try again.')} onRetry={() => q.refetch()} />;
    return (
        <>
            <ReportHeader
                title="Syllabus completion"
                chips={<span className="text-caption text-neutral-500">Every batch with a plan, most behind first</span>}
                actions={<ExportButtons onCsv={csv} onPdf={pdf} disabled={q.isLoading || rows.length === 0} />}
            />
            <StatStrip columns={3}>
                <Stat label="Batches with a plan" value={q.isLoading ? '…' : String(rows.length)} />
                <Stat
                    label="Behind plan"
                    value={q.isLoading ? '…' : String(behind)}
                    tone="danger"
                />
                <Stat label="Average taught" value={q.isLoading ? '…' : pct(avg)} />
            </StatStrip>
            {!q.isLoading && rows.length === 0 ? (
                <EmptyBox
                    title="No batch has a plan yet"
                    body="Give a batch a start date on its course's Syllabus tab and it will show here."
                />
            ) : (
                <>
                    <MyTable<CompletionRow>
                        data={page(rows, p)}
                        columns={columns}
                        isLoading={q.isLoading}
                        error={q.error}
                        currentPage={p}
                        fillContainer
                        enableColumnPinning={false}
                    />
                    {rows.length > PAGE_SIZE && (
                        <MyPagination currentPage={p} totalPages={Math.ceil(rows.length / PAGE_SIZE)} onPageChange={setP} />
                    )}
                </>
            )}
            {open && <PlanVsDeliveredDialog row={open} onClose={() => setOpen(null)} />}
        </>
    );
}

// ── Plan vs delivered (one batch) ────────────────────────────────────────────

function PlanVsDeliveredDialog({ row, onClose }: { row: CompletionRow; onClose: () => void }) {
    const q = useQuery({
        queryKey: syllabusKeys.reportPlan(row.package_session_id),
        queryFn: () => fetchPlanVsDelivered(row.package_session_id),
    });
    const brand = useBrand();
    const [p, setP] = useState(0);
    const rows = q.data?.rows ?? [];
    const overdue = rows.filter((r) => r.status === 'OVERDUE').length;
    const late = rows.filter((r) => r.status === 'TAUGHT' && (r.days_late ?? 0) > 0).length;
    const label = [row.course, row.level, row.batch].filter(Boolean).join(' · ');

    const columns = useMemo<ColumnDef<PlanVsDeliveredRow>[]>(
        () => [
            {
                id: 'portion',
                header: 'Portion',
                size: 300,
                cell: ({ row: r }) => (
                    <div className="min-w-0">
                        <p className="truncate text-body text-neutral-800">{r.original.portion}</p>
                        <p className="truncate text-caption text-neutral-500">{r.original.unit}</p>
                    </div>
                ),
            },
            { id: 'planned', header: 'Planned', size: 110, cell: ({ row: r }) => fmtDate(r.original.planned) },
            {
                id: 'taught',
                header: 'Taught',
                size: 150,
                cell: ({ row: r }) =>
                    r.original.taught ? (
                        <div>
                            <p className="text-body text-neutral-800">{fmtDate(r.original.taught)}</p>
                            {r.original.taught_by && (
                                <p className="truncate text-caption text-neutral-500">{r.original.taught_by}</p>
                            )}
                        </div>
                    ) : (
                        '—'
                    ),
            },
            {
                id: 'status',
                header: 'Status',
                size: 140,
                cell: ({ row: r }) => (
                    <StatusChip
                        text={
                            (r.original.days_late ?? 0) > 0
                                ? `${PLAN_LABEL[r.original.status]} · ${r.original.days_late}d late`
                                : PLAN_LABEL[r.original.status]
                        }
                        textSize="text-caption"
                        status={r.original.status === 'TAUGHT' && (r.original.days_late ?? 0) > 0 ? 'WARNING' : PLAN_TONE[r.original.status]}
                    />
                ),
            },
        ],
        []
    );

    const csv = () =>
        downloadCsv(
            csvFileName('plan-vs-delivered', row.batch),
            buildReportCsv([
                {
                    title: label,
                    headers: ['Unit', 'Portion', 'Planned', 'Taught', 'Taught by', 'Days late', 'Status'],
                    rows: rows.map((r) => [r.unit, r.portion, r.planned, r.taught, r.taught_by, r.days_late,
                        PLAN_LABEL[r.status]]),
                },
            ])
        );
    const pdf = async () =>
        exportSyllabusPdf({
            ...(await brand()),
            title: 'Plan vs delivered',
            subtitle: label,
            info: [
                { label: 'Batch', value: label },
                { label: 'Syllabus', value: row.syllabus },
                { label: 'Start', value: fmtDate(row.start_date) },
            ],
            cards: [
                { label: 'Taught', value: `${row.taught}/${row.total}` },
                { label: 'Overdue', value: String(overdue) },
                { label: 'Taught late', value: String(late) },
            ],
            tableTitle: 'Portions',
            head: ['Unit', 'Portion', 'Planned', 'Taught', 'Status'],
            body: rows.map((r) => [r.unit, r.portion, fmtDate(r.planned), r.taught ? fmtDate(r.taught) : '—',
                (r.days_late ?? 0) > 0 ? `${PLAN_LABEL[r.status]} (${r.days_late}d late)` : PLAN_LABEL[r.status]]),
            fileName: `plan-vs-delivered_${row.batch.replace(/\W+/g, '-')}`,
        });

    return (
        <MyDialog
            heading="Plan vs delivered"
            open
            onOpenChange={(o) => !o && onClose()}
            dialogWidth="max-w-4xl"
            footer={
                <div className="flex w-full flex-wrap justify-end gap-2">
                    <ExportButtons onCsv={csv} onPdf={pdf} disabled={q.isLoading || rows.length === 0} />
                    <MyButton buttonType="primary" scale="small" onClick={onClose}>
                        Close
                    </MyButton>
                </div>
            }
        >
            <div className="space-y-3">
                <p className="text-body text-neutral-700">{label}</p>
                {q.isError ? (
                    <ErrorBox message={syllabusError(q.error, 'Please try again.')} onRetry={() => q.refetch()} />
                ) : q.data && !q.data.ready ? (
                    <EmptyBox title="No plan yet" body="This batch has no start date, so nothing is planned." />
                ) : (
                    <>
                        <div className="flex flex-wrap gap-2">
                            <StatusChip text={`${row.taught}/${row.total} taught`} textSize="text-caption" status="SUCCESS" />
                            <StatusChip text={`${overdue} overdue`} textSize="text-caption" status={overdue ? 'DANGER' : 'INFO'} />
                            <StatusChip text={`${late} taught late`} textSize="text-caption" status={late ? 'WARNING' : 'INFO'} />
                        </div>
                        <MyTable<PlanVsDeliveredRow>
                            data={page(rows, p)}
                            columns={columns}
                            isLoading={q.isLoading}
                            error={q.error}
                            currentPage={p}
                            fillContainer
                            enableColumnPinning={false}
                        />
                        {rows.length > PAGE_SIZE && (
                            <MyPagination currentPage={p} totalPages={Math.ceil(rows.length / PAGE_SIZE)} onPageChange={setP} />
                        )}
                    </>
                )}
            </div>
        </MyDialog>
    );
}

// ── Students behind ──────────────────────────────────────────────────────────

function BehindReport() {
    const instituteId = getCurrentInstituteId() ?? '';
    const q = useQuery({ queryKey: syllabusKeys.reportBehind(instituteId), queryFn: fetchStudentsBehindReport });
    const brand = useBrand();
    const [p, setP] = useState(0);
    const rows = q.data ?? [];
    const batches = new Set(rows.map((r) => r.package_session_id)).size;

    const columns = useMemo<ColumnDef<BehindRow>[]>(
        () => [
            {
                id: 'student',
                header: 'Student',
                size: 200,
                cell: ({ row }) => (
                    <span className="truncate text-body font-medium text-neutral-800">{row.original.student || '—'}</span>
                ),
            },
            {
                id: 'batch',
                header: 'Batch',
                size: 240,
                cell: ({ row }) => <span className="truncate text-caption text-neutral-600">{row.original.batch}</span>,
            },
            {
                id: 'behind',
                header: 'Behind',
                size: 160,
                cell: ({ row }) => (
                    <StatusChip
                        text={`${row.original.behind} · ${slots(row.original.behind_slots, row.original.slot_unit)}`}
                        textSize="text-caption"
                        status="DANGER"
                    />
                ),
            },
            {
                id: 'oldest',
                header: 'Oldest missing',
                size: 280,
                cell: ({ row }) => (
                    <span className="truncate text-caption text-neutral-600">{row.original.oldest_missing ?? '—'}</span>
                ),
            },
            {
                id: 'last',
                header: 'Last class attended',
                size: 150,
                cell: ({ row }) => fmtDate(row.original.last_attended),
            },
        ],
        []
    );

    const csv = () =>
        downloadCsv(
            csvFileName('students-behind'),
            buildReportCsv([
                {
                    headers: ['Student', 'Batch', 'Portions behind', 'Behind by', 'Oldest missing', 'Last class attended'],
                    rows: rows.map((r) => [r.student, r.batch, r.behind, slots(r.behind_slots, r.slot_unit),
                        r.oldest_missing, r.last_attended]),
                },
            ])
        );
    const pdf = async () =>
        exportSyllabusPdf({
            ...(await brand()),
            title: 'Students behind',
            subtitle: 'Students behind their batch syllabus',
            info: [{ label: 'As of', value: fmtDate(new Date().toISOString().slice(0, 10)) }],
            cards: [
                { label: 'Students behind', value: String(rows.length) },
                { label: 'Batches', value: String(batches) },
            ],
            tableTitle: 'Students',
            head: ['Student', 'Batch', 'Behind', 'Oldest missing', 'Last class'],
            body: rows.map((r) => [r.student || '—', r.batch, `${r.behind} (${slots(r.behind_slots, r.slot_unit)})`,
                r.oldest_missing ?? '—', fmtDate(r.last_attended)]),
            fileName: 'students-behind',
        });

    if (q.isError) return <ErrorBox message={syllabusError(q.error, 'Please try again.')} onRetry={() => q.refetch()} />;
    return (
        <>
            <ReportHeader
                title="Students behind"
                chips={
                    <span className="text-caption text-neutral-500">
                        Students missing portions that were due before today, most behind first
                    </span>
                }
                actions={<ExportButtons onCsv={csv} onPdf={pdf} disabled={q.isLoading || rows.length === 0} />}
            />
            {!q.isLoading && rows.length === 0 ? (
                <EmptyBox title="Nobody is behind" body="Every student has covered what was due before today." />
            ) : (
                <>
                    <MyTable<BehindRow>
                        data={page(rows, p)}
                        columns={columns}
                        isLoading={q.isLoading}
                        error={q.error}
                        currentPage={p}
                        fillContainer
                        enableColumnPinning={false}
                    />
                    {rows.length > PAGE_SIZE && (
                        <MyPagination currentPage={p} totalPages={Math.ceil(rows.length / PAGE_SIZE)} onPageChange={setP} />
                    )}
                </>
            )}
        </>
    );
}

// ── Lesson notes to review ───────────────────────────────────────────────────

function ReviewQueue() {
    const instituteId = getCurrentInstituteId() ?? '';
    const q = useQuery({
        queryKey: syllabusKeys.lessonNotesToReview(instituteId),
        queryFn: fetchLessonNotesToReview,
    });
    const [open, setOpen] = useState<LessonNoteToReview | null>(null);
    if (q.isError) return <ErrorBox message={syllabusError(q.error, 'Please try again.')} onRetry={() => q.refetch()} />;
    if (q.isLoading) return <div className="h-32 animate-pulse rounded-md bg-neutral-100" aria-busy="true" />;
    const rows = q.data ?? [];
    return (
        <>
            <ReportHeader
                title="Lesson notes to review"
                chips={
                    <span className="text-caption text-neutral-500">
                        Notes teachers submitted for the courses you review, oldest first
                    </span>
                }
            />
            {rows.length === 0 ? (
                <EmptyBox title="Nothing to review" body="Submitted lesson notes for your courses appear here." />
            ) : (
                <ul className="divide-y divide-neutral-100 rounded-md border border-neutral-200 bg-white">
                    {rows.map((r) => (
                        <li key={`${r.package_session_id}-${r.unit_id}`}>
                            <button
                                type="button"
                                onClick={() => setOpen(r)}
                                className="flex w-full flex-col gap-1 p-3 text-left hover:bg-neutral-50 sm:flex-row sm:items-center sm:justify-between"
                            >
                                <span className="min-w-0">
                                    <span className="block truncate text-body font-medium text-neutral-800">
                                        {r.unit}
                                    </span>
                                    <span className="block truncate text-caption text-neutral-500">
                                        {[r.course, r.level, r.batch].filter(Boolean).join(' · ')}
                                    </span>
                                </span>
                                <span className="text-caption text-neutral-500">
                                    {r.author_name ?? 'A teacher'} · {fmtDate(r.submitted_at?.slice(0, 10))}
                                </span>
                            </button>
                        </li>
                    ))}
                </ul>
            )}
            {open && <ReviewDialog note={open} onClose={() => setOpen(null)} />}
        </>
    );
}

function ReviewDialog({ note, onClose }: { note: LessonNoteToReview; onClose: () => void }) {
    const queryClient = useQueryClient();
    const [asking, setAsking] = useState(false);
    const [comment, setComment] = useState('');
    const review = useMutation({
        mutationFn: (approve: boolean) =>
            reviewLessonNote({
                package_session_id: note.package_session_id,
                unit_id: note.unit_id,
                approve,
                comment: approve ? undefined : comment,
            }),
        onSuccess: (n) => {
            queryClient.invalidateQueries({ queryKey: ['syllabus-tracking', 'lesson-notes-to-review'] });
            queryClient.invalidateQueries({ queryKey: syllabusKeys.lessonNotes(note.package_session_id) });
            toast.success(n.status === 'APPROVED' ? 'Lesson note approved' : 'Changes asked');
            onClose();
        },
        onError: (e) => toast.error(syllabusError(e, 'The review could not be saved')),
    });
    return (
        <MyDialog
            heading={`Lesson note: ${note.unit}`}
            open
            onOpenChange={(o) => !o && !review.isPending && onClose()}
            dialogWidth="max-w-2xl"
            footer={
                <div className="flex w-full flex-wrap justify-end gap-2">
                    {asking ? (
                        <>
                            <MyButton buttonType="secondary" scale="medium" onClick={() => setAsking(false)}>
                                Back
                            </MyButton>
                            <MyButton
                                buttonType="primary"
                                scale="medium"
                                disable={review.isPending || !comment.trim()}
                                onClick={() => review.mutate(false)}
                            >
                                Send to the teacher
                            </MyButton>
                        </>
                    ) : (
                        <>
                            <MyButton
                                buttonType="secondary"
                                scale="medium"
                                disable={review.isPending}
                                onClick={() => setAsking(true)}
                            >
                                Ask for changes
                            </MyButton>
                            <MyButton
                                buttonType="primary"
                                scale="medium"
                                disable={review.isPending}
                                onClick={() => review.mutate(true)}
                            >
                                Approve
                            </MyButton>
                        </>
                    )}
                </div>
            }
        >
            <div className="space-y-3">
                <p className="text-caption text-neutral-500">
                    {[note.course, note.level, note.batch].filter(Boolean).join(' · ')} · by{' '}
                    {note.author_name ?? 'a teacher'}
                </p>
                <div className="max-h-96 overflow-y-auto whitespace-pre-wrap rounded-md border border-neutral-200 bg-neutral-50 p-3 text-body text-neutral-800">
                    {note.body}
                </div>
                {asking && (
                    <div className="space-y-1">
                        <Label htmlFor="review-comment">What should change?</Label>
                        <Textarea
                            id="review-comment"
                            value={comment}
                            onChange={(e) => setComment(e.target.value)}
                            rows={4}
                        />
                    </div>
                )}
            </div>
        </MyDialog>
    );
}
