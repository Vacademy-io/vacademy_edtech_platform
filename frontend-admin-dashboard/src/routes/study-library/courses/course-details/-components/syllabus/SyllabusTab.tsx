import { useMemo, useState } from 'react';
import { toast } from 'sonner';
import {
    ArrowCounterClockwise,
    CalendarBlank,
    CaretDown,
    CaretRight,
    CheckCircle,
    Circle,
    FileArrowUp,
    ListChecks,
    PencilSimple,
    PushPin,
    Sparkle,
    Stack,
    WarningCircle,
} from '@phosphor-icons/react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { MyButton } from '@/components/design-system/button';
import { StatusChip, type StatusType } from '@/components/design-system/status-chips';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { cn } from '@/lib/utils';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { fetchEligibleOrgUsers } from '@/routes/manage-institute/teams/-services/institute-users-service';
import {
    fetchBatchOverview,
    fetchBatchStudents,
    fetchClassLog,
    fetchToMark,
    useSyllabusSettings,
    type OverdueUnit,
    syllabusError,
    syllabusKeys,
    unmarkTaught,
    type BatchClass,
    type BatchOverview,
    type BatchStatus,
    type PlanPortion,
    type PlanUnit,
    type StudentStatusRow,
} from '@/services/syllabus-tracking';
import { fmtDate, fmtRange, fmtSlots, fmtTime, statusLine } from './format';
import { PlanDatesDialog } from './PlanDatesDialog';
import { BreaksDialog } from './BreaksDialog';
import { CoveredDialog } from './CoveredDialog';
import { SyllabusEditorDialog } from './SyllabusEditorDialog';
import { SheetImportDialog } from './SheetImportDialog';
import { FromChaptersDialog } from './FromChaptersDialog';
import { AiDraftDialog } from './AiDraftDialog';
import { LessonNotesView } from './LessonNotesView';
import { getUserId } from '@/utils/userDetails';
import { PinDialog } from './PinDialog';
import { ClassSheetDialog } from './ClassSheetDialog';
import { StudentStatusChip, StudentSyllabusPanel } from './StudentSyllabusPanel';
import { MyDialog } from '@/components/design-system/dialog';

interface Props {
    packageSessionId: string;
}

type ClassTarget = { scheduleId: string; date: string; title: string | null } | null;

const STATE_CHIP: Record<BatchStatus['state'], StatusType> = {
    NOT_STARTED: 'INFO',
    ON_SCHEDULE: 'SUCCESS',
    AHEAD: 'SUCCESS',
    BEHIND: 'WARNING',
};

/**
 * A batch's Syllabus tab: the plan on the batch's calendar, where the batch is against it, and
 * what each class covered. Admins also set up the course level's syllabus from here.
 */
export function SyllabusTab({ packageSessionId }: Props) {
    const overview = useQuery({
        queryKey: syllabusKeys.batch(packageSessionId),
        queryFn: () => fetchBatchOverview(packageSessionId),
        enabled: !!packageSessionId,
    });

    const settings = useSyllabusSettings();
    const [editorOpen, setEditorOpen] = useState(false);
    const [importOpen, setImportOpen] = useState<'syllabus' | 'start-dates' | null>(null);
    const [chaptersOpen, setChaptersOpen] = useState(false);
    const [aiOpen, setAiOpen] = useState(false);
    const [datesOpen, setDatesOpen] = useState(false);
    const [breaksOpen, setBreaksOpen] = useState(false);
    const [covered, setCovered] = useState<{ open: boolean; target: ClassTarget }>({ open: false, target: null });
    const [pinUnit, setPinUnit] = useState<PlanUnit | null>(null);
    const [sheetId, setSheetId] = useState<string | null>(null);

    if (!packageSessionId) {
        return <Notice title="Choose a batch" body="Pick a batch above to see its syllabus plan." />;
    }
    if (overview.isLoading) {
        return (
            <div className="space-y-3 p-2" aria-busy="true">
                <div className="h-20 animate-pulse rounded-md bg-neutral-100" />
                <div className="h-48 animate-pulse rounded-md bg-neutral-100" />
            </div>
        );
    }
    if (overview.isError || !overview.data) {
        return (
            <Notice
                tone="danger"
                title="The syllabus could not be loaded"
                body={syllabusError(overview.error, 'Please try again.')}
                action={
                    <MyButton buttonType="secondary" scale="small" onClick={() => overview.refetch()}>
                        Try again
                    </MyButton>
                }
            />
        );
    }

    const data = overview.data;
    const admin = data.can_edit_syllabus;
    const levelName = data.batch.level_name ?? 'this level';
    // A held class opens the class sheet (every batch in it, then students); otherwise the dated sheet.
    const openCovered = (target: ClassTarget) =>
        target ? setSheetId(target.scheduleId) : setCovered({ open: true, target: null });

    const dialogs = (
        <>
            <SyllabusEditorDialog
                open={editorOpen}
                onOpenChange={setEditorOpen}
                syllabusId={data.syllabus?.id ?? null}
                packageId={data.batch.package_id}
                levelId={data.batch.level_id}
                levelName={levelName}
            />
            <SheetImportDialog
                open={importOpen !== null}
                onOpenChange={(o) => !o && setImportOpen(null)}
                mode={importOpen ?? 'syllabus'}
                packageId={data.batch.package_id}
            />
            <FromChaptersDialog
                open={chaptersOpen}
                onOpenChange={setChaptersOpen}
                packageSessionId={packageSessionId}
            />
            <AiDraftDialog
                open={aiOpen}
                onOpenChange={setAiOpen}
                packageId={data.batch.package_id}
                levelId={data.batch.level_id}
                levelName={levelName}
            />
            {data.syllabus && (
                <>
                    <PlanDatesDialog
                        open={datesOpen}
                        onOpenChange={setDatesOpen}
                        packageSessionId={packageSessionId}
                        pacing={data.syllabus.pacing}
                        initial={data.plan}
                    />
                    <BreaksDialog
                        open={breaksOpen}
                        onOpenChange={setBreaksOpen}
                        packageSessionId={packageSessionId}
                        breaks={data.breaks ?? []}
                    />
                    <CoveredDialog
                        open={covered.open}
                        onOpenChange={(o) => setCovered((c) => ({ ...c, open: o }))}
                        packageSessionId={packageSessionId}
                        classInfo={covered.target}
                    />
                    <ClassSheetDialog
                        open={sheetId !== null}
                        onOpenChange={(o) => !o && setSheetId(null)}
                        scheduleId={sheetId ?? ''}
                    />
                    <PinDialog
                        open={pinUnit !== null}
                        onOpenChange={(o) => !o && setPinUnit(null)}
                        packageSessionId={packageSessionId}
                        unit={pinUnit}
                    />
                </>
            )}
        </>
    );

    if (!data.syllabus) {
        return (
            <>
                {admin ? (
                    <div className="space-y-4 p-2">
                        <div>
                            <h3 className="text-title font-semibold text-neutral-800">
                                Set up the syllabus for {levelName}
                            </h3>
                            <p className="text-body text-neutral-600">
                                One syllabus serves every batch of this level. Each batch then gets its own dated plan.
                            </p>
                        </div>
                        <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
                            <SetupCard
                                icon={<PencilSimple className="size-5" />}
                                title="Write it here"
                                body="Units, their length in weeks or classes, and what each covers."
                                action="Create syllabus"
                                onClick={() => setEditorOpen(true)}
                            />
                            <SetupCard
                                icon={<FileArrowUp className="size-5" />}
                                title="Import a sheet"
                                body="One row per portion. Fills every level of the course at once."
                                action="Import sheet"
                                onClick={() => setImportOpen('syllabus')}
                            />
                            <SetupCard
                                icon={<Stack className="size-5" />}
                                title="Use the chapters"
                                body="Turn this batch's chapters and slides into a syllabus."
                                action="Build from chapters"
                                onClick={() => setChaptersOpen(true)}
                            />
                            <SetupCard
                                icon={<Sparkle className="size-5" />}
                                title="Draft from a document"
                                body="Upload the syllabus PDF; AI lays it out as units and portions for you to check."
                                action="Draft with AI"
                                onClick={() => setAiOpen(true)}
                            />
                        </div>
                    </div>
                ) : (
                    <Notice
                        title="No syllabus yet"
                        body={`An admin has not set up the syllabus for ${levelName}. Once they do, the plan for this batch appears here.`}
                    />
                )}
                {dialogs}
            </>
        );
    }

    if (!data.plan) {
        return (
            <>
                <Notice
                    title={`When does this batch start ${data.syllabus.name}?`}
                    body="Set the start date and the plan dates every unit, skipping holidays and breaks."
                    action={
                        <div className="flex flex-wrap gap-2">
                            <MyButton buttonType="primary" scale="small" onClick={() => setDatesOpen(true)}>
                                <CalendarBlank className="size-4" /> Set start date
                            </MyButton>
                            {admin && (
                                <>
                                    <MyButton
                                        buttonType="secondary"
                                        scale="small"
                                        onClick={() => setImportOpen('start-dates')}
                                    >
                                        All batches from a sheet
                                    </MyButton>
                                    <MyButton buttonType="text" scale="small" onClick={() => setEditorOpen(true)}>
                                        Edit syllabus
                                    </MyButton>
                                </>
                            )}
                        </div>
                    }
                />
                {dialogs}
            </>
        );
    }

    return (
        <div className="space-y-4 p-2">
            <Summary
                data={data}
                admin={admin}
                onCovered={() => openCovered(null)}
                onDates={() => setDatesOpen(true)}
                onBreaks={() => setBreaksOpen(true)}
                onEdit={() => setEditorOpen(true)}
                onStartDates={() => setImportOpen('start-dates')}
            />
            <Tabs defaultValue="plan">
                <TabsList>
                    <TabsTrigger value="plan">Plan</TabsTrigger>
                    <TabsTrigger value="students">Students</TabsTrigger>
                    <TabsTrigger value="log">Class log</TabsTrigger>
                    <TabsTrigger value="to-mark">To mark</TabsTrigger>
                    {settings.data?.lesson_notes && <TabsTrigger value="notes">Lesson notes</TabsTrigger>}
                </TabsList>
                <TabsContent value="plan">
                    <PlanTimeline data={data} packageSessionId={packageSessionId} onPin={setPinUnit} />
                </TabsContent>
                <TabsContent value="students">
                    <StudentsView packageSessionId={packageSessionId} />
                </TabsContent>
                <TabsContent value="log">
                    <ClassLogView packageSessionId={packageSessionId} onMark={openCovered} />
                </TabsContent>
                <TabsContent value="to-mark">
                    <ToMarkView packageSessionId={packageSessionId} onMark={openCovered} />
                </TabsContent>
                {settings.data?.lesson_notes && (
                    <TabsContent value="notes">
                        <LessonNotesView
                            packageSessionId={packageSessionId}
                            units={data.units ?? []}
                            currentUserId={getUserId() ?? null}
                        />
                    </TabsContent>
                )}
            </Tabs>
            {dialogs}
        </div>
    );
}

// ── Summary card ─────────────────────────────────────────────────────────────

function Summary({
    data,
    admin,
    onCovered,
    onDates,
    onBreaks,
    onEdit,
    onStartDates,
}: {
    data: BatchOverview;
    admin: boolean;
    onCovered: () => void;
    onDates: () => void;
    onBreaks: () => void;
    onEdit: () => void;
    onStartDates: () => void;
}) {
    const plan = data.plan!;
    const status = data.status;
    const breaks = data.breaks ?? [];
    const pct = status && status.total_portions > 0 ? Math.round((status.taught_portions / status.total_portions) * 100) : 0;

    const warnings: string[] = [];
    if (plan.past_end && plan.end_date) {
        warnings.push(`The plan ends ${fmtDate(plan.last_date)}, after the batch's end date (${fmtDate(plan.end_date)}).`);
    }
    if (plan.missing_classes > 0) {
        warnings.push(
            `${plan.missing_classes} more ${plan.missing_classes === 1 ? 'class is' : 'classes are'} needed than are scheduled. Schedule more live classes for this batch.`
        );
    }

    return (
        <div className="space-y-3 rounded-md border border-neutral-200 p-4">
            <div className="flex flex-wrap items-start justify-between gap-3">
                <div className="space-y-1">
                    <div className="flex flex-wrap items-center gap-2">
                        <h3 className="text-title font-semibold text-neutral-800">{data.syllabus!.name}</h3>
                        {status && (
                            <StatusChip
                                text={statusLine(status)}
                                textSize="text-caption"
                                status={STATE_CHIP[status.state]}
                                showIcon={false}
                            />
                        )}
                    </div>
                    <p className="text-body text-neutral-600">
                        Started {fmtDate(plan.start_date)}
                        {plan.last_date ? ` · plan ends ${fmtDate(plan.last_date)}` : ''}
                        {plan.spare_weeks > 0 && plan.end_date
                            ? ` · ${plan.spare_weeks} spare ${plan.spare_weeks === 1 ? 'week' : 'weeks'}`
                            : ''}
                        {breaks.length > 0 ? ` · ${breaks.length} ${breaks.length === 1 ? 'break' : 'breaks'}` : ''}
                    </p>
                </div>
                <div className="flex flex-wrap gap-2">
                    <MyButton buttonType="primary" scale="small" onClick={onCovered}>
                        <ListChecks className="size-4" /> Mark covered
                    </MyButton>
                    <MyButton buttonType="secondary" scale="small" onClick={onDates}>
                        Dates
                    </MyButton>
                    <MyButton buttonType="secondary" scale="small" onClick={onBreaks}>
                        Breaks
                    </MyButton>
                    {admin && (
                        <>
                            <MyButton buttonType="text" scale="small" onClick={onEdit}>
                                Edit syllabus
                            </MyButton>
                            <MyButton buttonType="text" scale="small" onClick={onStartDates}>
                                Start dates sheet
                            </MyButton>
                        </>
                    )}
                </div>
            </div>
            {status && (
                <div className="space-y-1">
                    <div className="h-2 overflow-hidden rounded-full bg-neutral-100">
                        {/* Width is the batch's live progress, so it cannot be a fixed token. */}
                        <div className="h-full rounded-full bg-primary-500" style={{ width: `${pct}%` }} />
                    </div>
                    <p className="text-caption text-neutral-500">
                        {status.taught_portions} of {status.total_portions} portions covered · {status.due_portions}{' '}
                        due by today
                    </p>
                </div>
            )}
            {warnings.map((w) => (
                <p key={w} className="flex items-start gap-2 rounded-md bg-warning-50 p-2 text-body text-warning-700">
                    <WarningCircle className="mt-0.5 size-4 shrink-0" /> {w}
                </p>
            ))}
        </div>
    );
}

// ── Plan timeline ────────────────────────────────────────────────────────────

function PlanTimeline({
    data,
    packageSessionId,
    onPin,
}: {
    data: BatchOverview;
    packageSessionId: string;
    onPin: (u: PlanUnit) => void;
}) {
    const units = data.units ?? [];
    const pacing = data.syllabus!.pacing;
    const today = data.today;
    const byParent = useMemo(() => {
        const m = new Map<string | null, PlanUnit[]>();
        for (const u of units) {
            const list = m.get(u.parent_id) ?? [];
            list.push(u);
            m.set(u.parent_id, list);
        }
        return m;
    }, [units]);
    const portionsByUnit = useMemo(() => {
        const m = new Map<string, PlanPortion[]>();
        for (const p of data.portions ?? []) {
            const list = m.get(p.unit_id) ?? [];
            list.push(p);
            m.set(p.unit_id, list);
        }
        return m;
    }, [data.portions]);
    const isCurrent = (u: PlanUnit) => !!u.start && !!u.end && u.start <= today && today <= u.end;
    const [open, setOpen] = useState<Set<string>>(
        () => new Set(units.filter((u) => isCurrent(u)).map((u) => u.id))
    );
    const toggle = (id: string) =>
        setOpen((s) => {
            const n = new Set(s);
            if (n.has(id)) n.delete(id);
            else n.add(id);
            return n;
        });

    if (units.length === 0) {
        return <Notice title="The syllabus has no units" body="Add units to the syllabus to see the plan." />;
    }

    const render = (u: PlanUnit): JSX.Element => {
        const children = byParent.get(u.id) ?? [];
        const portions = portionsByUnit.get(u.id) ?? [];
        const expandable = children.length > 0 || portions.length > 0;
        const expanded = open.has(u.id);
        const done = u.portions_total > 0 && u.portions_taught === u.portions_total;
        return (
            <li key={u.id}>
                <div
                    className={cn(
                        'flex flex-wrap items-center gap-2 rounded-md px-2 py-2',
                        isCurrent(u) && 'bg-primary-50'
                    )}
                >
                    <button
                        type="button"
                        className="flex min-w-0 flex-1 items-center gap-2 text-left"
                        onClick={() => expandable && toggle(u.id)}
                        aria-expanded={expandable ? expanded : undefined}
                    >
                        {expandable ? (
                            expanded ? (
                                <CaretDown className="size-4 shrink-0 text-neutral-500" />
                            ) : (
                                <CaretRight className="size-4 shrink-0 text-neutral-500" />
                            )
                        ) : (
                            <span className="size-4 shrink-0" />
                        )}
                        {done ? (
                            <CheckCircle weight="fill" className="size-4 shrink-0 text-success-600" />
                        ) : null}
                        <span
                            className={cn(
                                'truncate text-body text-neutral-800',
                                u.depth === 1 && 'font-semibold'
                            )}
                        >
                            {u.title}
                        </span>
                        {isCurrent(u) && <span className="text-caption text-primary-500">Now</span>}
                    </button>
                    <span className="text-caption text-neutral-500">{fmtSlots(pacing, u.first, u.last)}</span>
                    <span className="text-caption text-neutral-600">{fmtRange(u.start, u.end)}</span>
                    <span className="w-16 text-right text-caption text-neutral-600">
                        {u.portions_taught}/{u.portions_total}
                    </span>
                    <button
                        type="button"
                        title={u.pinned_start ? `Fixed to start ${fmtDate(u.pinned_start)}` : 'Fix the start date'}
                        aria-label={`Start date of ${u.title}`}
                        className={cn(
                            'rounded-sm p-1 hover:bg-neutral-100',
                            u.pinned_start ? 'text-primary-500' : 'text-neutral-400'
                        )}
                        onClick={() => onPin(u)}
                    >
                        <PushPin weight={u.pinned_start ? 'fill' : 'regular'} className="size-4" />
                    </button>
                </div>
                {expanded && (
                    <div className="ms-6 border-s border-neutral-200 ps-2">
                        {portions.length > 0 && (
                            <ul className="space-y-1 py-1">
                                {portions.map((p) => (
                                    <PortionRow
                                        key={p.id}
                                        portion={p}
                                        today={today}
                                        packageSessionId={packageSessionId}
                                    />
                                ))}
                            </ul>
                        )}
                        {children.length > 0 && <ul>{children.map(render)}</ul>}
                    </div>
                )}
            </li>
        );
    };

    return (
        <div className="space-y-2">
            {(data.holidays?.length ?? 0) > 0 && (
                <p className="text-caption text-neutral-500">
                    Skips {data.holidays!.length} institute{' '}
                    {data.holidays!.length === 1 ? 'holiday' : 'holidays'} from the classes calendar.
                </p>
            )}
            <ul className="divide-y divide-neutral-100 rounded-md border border-neutral-200">
                {(byParent.get(null) ?? []).map(render)}
            </ul>
        </div>
    );
}

function PortionRow({
    portion,
    today,
    packageSessionId,
}: {
    portion: PlanPortion;
    today: string;
    packageSessionId: string;
}) {
    const queryClient = useQueryClient();
    const unmark = useMutation({
        mutationFn: () => unmarkTaught(packageSessionId, [portion.id]),
        onSuccess: () => {
            queryClient.invalidateQueries({ queryKey: syllabusKeys.all });
            toast.success('Marked as not covered');
        },
        onError: (e) => toast.error(syllabusError(e, 'Could not change it')),
    });
    const overdue = !portion.taught_on && !!portion.due && portion.due < today;
    return (
        <li className="flex flex-wrap items-center gap-2 px-2 py-1">
            {portion.taught_on ? (
                <CheckCircle weight="fill" className="size-4 shrink-0 text-success-600" />
            ) : (
                <Circle className={cn('size-4 shrink-0', overdue ? 'text-warning-600' : 'text-neutral-400')} />
            )}
            <span className="min-w-0 flex-1 text-body text-neutral-700">{portion.text}</span>
            {portion.taught_on ? (
                <span className="text-caption text-neutral-500">
                    Covered {fmtDate(portion.taught_on, true)}
                    {portion.taught_by ? ` · ${portion.taught_by}` : ''}
                </span>
            ) : (
                portion.due && (
                    <span className={cn('text-caption', overdue ? 'text-warning-700' : 'text-neutral-500')}>
                        Due {fmtDate(portion.due, true)}
                    </span>
                )
            )}
            {portion.taught_on && (
                <button
                    type="button"
                    title="Mark as not covered"
                    aria-label={`Mark ${portion.text} as not covered`}
                    className="rounded-sm p-1 text-neutral-400 hover:bg-neutral-100 hover:text-neutral-700"
                    disabled={unmark.isPending}
                    onClick={() => unmark.mutate()}
                >
                    <ArrowCounterClockwise className="size-4" />
                </button>
            )}
        </li>
    );
}

// ── Class log + to mark ──────────────────────────────────────────────────────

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

function ClassRow({
    c,
    names,
    onMark,
}: {
    c: BatchClass;
    names: (ids: string | null) => string;
    onMark: (t: ClassTarget) => void;
}) {
    const teachers = names(c.teacher_ids);
    return (
        <li className="flex flex-wrap items-start gap-3 p-3">
            <div className="w-28 shrink-0">
                <p className="text-body font-semibold text-neutral-800">{fmtDate(c.date, true)}</p>
                <p className="text-caption text-neutral-500">
                    {fmtTime(c.start_time)}
                    {c.end_time ? `–${fmtTime(c.end_time)}` : ''}
                </p>
            </div>
            <div className="min-w-0 flex-1 space-y-1">
                <p className="text-body text-neutral-800">
                    {c.title || 'Class'}
                    {c.batch_count > 1 && (
                        <span className="text-caption text-neutral-500"> · combined with {c.batch_count - 1} more</span>
                    )}
                </p>
                <p className="text-caption text-neutral-500">
                    {[teachers, c.present !== undefined ? `${c.present} present` : ''].filter(Boolean).join(' · ')}
                </p>
                {c.covered && c.covered.length > 0 && (
                    <p className="text-body text-neutral-700">{c.covered.join(' · ')}</p>
                )}
                {c.note && <p className="text-caption italic text-neutral-600">{c.note}</p>}
            </div>
            {c.marked ? (
                <MyButton
                    buttonType="text"
                    scale="small"
                    onClick={() => onMark({ scheduleId: c.schedule_id, date: c.date, title: c.title })}
                >
                    Change
                </MyButton>
            ) : (
                <MyButton
                    buttonType="secondary"
                    scale="small"
                    onClick={() => onMark({ scheduleId: c.schedule_id, date: c.date, title: c.title })}
                >
                    Mark covered
                </MyButton>
            )}
        </li>
    );
}

function ClassLogView({ packageSessionId, onMark }: { packageSessionId: string; onMark: (t: ClassTarget) => void }) {
    const q = useQuery({
        queryKey: syllabusKeys.classLog(packageSessionId),
        queryFn: () => fetchClassLog(packageSessionId),
    });
    const names = useTeacherNames();
    if (q.isLoading) return <div className="h-32 animate-pulse rounded-md bg-neutral-100" aria-busy="true" />;
    if (q.isError || !q.data) {
        return (
            <Notice
                tone="danger"
                title="The class log could not be loaded"
                body={syllabusError(q.error, 'Please try again.')}
                action={
                    <MyButton buttonType="secondary" scale="small" onClick={() => q.refetch()}>
                        Try again
                    </MyButton>
                }
            />
        );
    }
    const { classes, without_class, days } = q.data;
    if (classes.length === 0 && without_class.length === 0) {
        return (
            <Notice
                title="No classes yet"
                body={`No live classes for this batch in the last ${days} days. Use "Mark covered" for classes held outside Vacademy.`}
            />
        );
    }
    return (
        <div className="space-y-4">
            {classes.length > 0 && (
                <ul className="divide-y divide-neutral-100 rounded-md border border-neutral-200">
                    {classes.map((c) => (
                        <ClassRow key={c.schedule_id} c={c} names={names} onMark={onMark} />
                    ))}
                </ul>
            )}
            {without_class.length > 0 && (
                <div className="space-y-2">
                    <h4 className="text-subtitle font-semibold text-neutral-700">Marked without a class</h4>
                    <ul className="divide-y divide-neutral-100 rounded-md border border-neutral-200">
                        {without_class.map((w, i) => (
                            <li key={`${w.taught_on}-${i}`} className="flex flex-wrap gap-3 p-3">
                                <span className="w-28 shrink-0 text-body font-semibold text-neutral-800">
                                    {fmtDate(w.taught_on, true)}
                                </span>
                                <span className="min-w-0 flex-1 text-body text-neutral-700">{w.covered}</span>
                                <span className="text-caption text-neutral-500">
                                    {w.marked_by_name ?? (w.source === 'IMPORT' ? 'Imported' : '')}
                                </span>
                            </li>
                        ))}
                    </ul>
                </div>
            )}
        </div>
    );
}

function ToMarkView({ packageSessionId, onMark }: { packageSessionId: string; onMark: (t: ClassTarget) => void }) {
    const q = useQuery({
        queryKey: syllabusKeys.toMark(packageSessionId),
        queryFn: () => fetchToMark(packageSessionId),
    });
    const names = useTeacherNames();
    if (q.isLoading) return <div className="h-32 animate-pulse rounded-md bg-neutral-100" aria-busy="true" />;
    if (q.isError || !q.data) {
        return (
            <Notice
                tone="danger"
                title="Could not load the classes to mark"
                body={syllabusError(q.error, 'Please try again.')}
                action={
                    <MyButton buttonType="secondary" scale="small" onClick={() => q.refetch()}>
                        Try again
                    </MyButton>
                }
            />
        );
    }
    const overdue = q.data.overdue_units ?? [];
    if (q.data.classes.length === 0 && overdue.length === 0) {
        return (
            <Notice
                title="All caught up"
                body="Every class from the last 14 days that ended more than a day ago has been marked."
            />
        );
    }
    return (
        <div className="space-y-4">
            {overdue.length > 0 && <OverdueUnits units={overdue} />}
            {q.data.classes.length > 0 ? (
                <div className="space-y-2">
                    <p className="text-caption text-neutral-500">
                        Classes from the last 14 days that nobody has marked yet.
                    </p>
                    <ul className="divide-y divide-neutral-100 rounded-md border border-neutral-200">
                        {q.data.classes.map((c) => (
                            <ClassRow key={c.schedule_id} c={c} names={names} onMark={onMark} />
                        ))}
                    </ul>
                </div>
            ) : (
                <p className="text-caption text-neutral-500">Every class from the last 14 days has been marked.</p>
            )}
        </div>
    );
}

function OverdueUnits({ units }: { units: OverdueUnit[] }) {
    return (
        <div className="space-y-2">
            <p className="text-subtitle font-semibold text-neutral-800">Behind plan</p>
            <p className="text-caption text-neutral-500">
                These were planned to be finished already. Mark what was covered in class, or move the dates on
                the Plan tab.
            </p>
            <ul className="divide-y divide-neutral-100 rounded-md border border-warning-200 bg-warning-50">
                {units.map((u) => (
                    <li key={u.unit_id} className="flex flex-col gap-1 p-3 sm:flex-row sm:items-center sm:justify-between">
                        <div className="min-w-0">
                            <p className="truncate text-body font-medium text-neutral-800">{u.title}</p>
                            <p className="text-caption text-neutral-600">
                                Planned to end {fmtDate(u.planned_end)} · {u.portions_left}{' '}
                                {u.portions_left === 1 ? 'portion' : 'portions'} left
                            </p>
                        </div>
                        <StatusChip
                            text={`${u.days_late} ${u.days_late === 1 ? 'day' : 'days'} late`}
                            textSize="text-caption"
                            status="WARNING"
                        />
                    </li>
                ))}
            </ul>
        </div>
    );
}

// ── Students ─────────────────────────────────────────────────────────────────

type StudentFilter = 'all' | 'behind' | 'return';

function StudentsView({ packageSessionId }: { packageSessionId: string }) {
    const q = useQuery({
        queryKey: syllabusKeys.students(packageSessionId),
        queryFn: () => fetchBatchStudents(packageSessionId),
    });
    const [filter, setFilter] = useState<StudentFilter>('all');
    const [open, setOpen] = useState<StudentStatusRow | null>(null);
    if (q.isLoading) return <div className="h-32 animate-pulse rounded-md bg-neutral-100" aria-busy="true" />;
    if (q.isError || !q.data) {
        return (
            <Notice
                tone="danger"
                title="The students could not be loaded"
                body={syllabusError(q.error, 'Please try again.')}
                action={
                    <MyButton buttonType="secondary" scale="small" onClick={() => q.refetch()}>
                        Try again
                    </MyButton>
                }
            />
        );
    }
    const all = q.data.students;
    if (all.length === 0) {
        return <Notice title="No students" body="This batch has no active students yet." />;
    }
    const behind = all.filter((s) => s.behind > 0);
    const returning = all.filter((s) => s.return_check_open);
    const shown = filter === 'behind' ? behind : filter === 'return' ? returning : all;
    const filters: { id: StudentFilter; label: string; n: number }[] = [
        { id: 'all', label: 'All', n: all.length },
        { id: 'behind', label: 'Catch-up', n: behind.length },
        { id: 'return', label: 'Back from a break', n: returning.length },
    ];
    return (
        <div className="space-y-3">
            <div className="flex flex-wrap items-center gap-2">
                {filters.map((f) => (
                    <MyButton
                        key={f.id}
                        buttonType={filter === f.id ? 'primary' : 'secondary'}
                        scale="small"
                        onClick={() => setFilter(f.id)}
                    >
                        {f.label} ({f.n})
                    </MyButton>
                ))}
                <span className="text-caption text-neutral-500">
                    {q.data.coverage_mode === 'TEACHER_MARKS'
                        ? 'Covered when the teacher marks the student.'
                        : 'Covered when the student attended the class it was taught in.'}
                </span>
            </div>
            {shown.length === 0 ? (
                <Notice title="Nobody here" body="No student matches this filter." />
            ) : (
                <ul className="divide-y divide-neutral-100 rounded-md border border-neutral-200">
                    {shown.map((s) => (
                        <li key={s.user_id}>
                            <button
                                type="button"
                                className="flex w-full flex-wrap items-center gap-3 p-3 text-left hover:bg-neutral-50"
                                onClick={() => setOpen(s)}
                            >
                                <span className="min-w-0 flex-1 truncate text-body text-neutral-800">
                                    {s.full_name || 'Student'}
                                </span>
                                {s.return_check_open && (
                                    <span className="text-caption text-warning-700">Return check</span>
                                )}
                                <span className="text-caption text-neutral-500">
                                    {s.covered}/{s.total}
                                </span>
                                <StudentStatusChip row={s} slotUnit={q.data.slot_unit} />
                            </button>
                        </li>
                    ))}
                </ul>
            )}
            <MyDialog
                heading={open?.full_name || 'Student'}
                open={open !== null}
                onOpenChange={(o) => !o && setOpen(null)}
                dialogWidth="max-w-2xl"
            >
                {open && <StudentSyllabusPanel packageSessionId={packageSessionId} userId={open.user_id} />}
            </MyDialog>
        </div>
    );
}

// ── Small pieces ─────────────────────────────────────────────────────────────

function SetupCard({
    icon,
    title,
    body,
    action,
    onClick,
}: {
    icon: React.ReactNode;
    title: string;
    body: string;
    action: string;
    onClick: () => void;
}) {
    return (
        <div className="flex flex-col gap-2 rounded-md border border-neutral-200 p-4">
            <div className="flex items-center gap-2 text-primary-500">
                {icon}
                <span className="text-subtitle font-semibold text-neutral-800">{title}</span>
            </div>
            <p className="flex-1 text-body text-neutral-600">{body}</p>
            <MyButton buttonType="secondary" scale="small" onClick={onClick}>
                {action}
            </MyButton>
        </div>
    );
}

function Notice({
    title,
    body,
    action,
    tone = 'neutral',
}: {
    title: string;
    body: string;
    action?: React.ReactNode;
    tone?: 'neutral' | 'danger';
}) {
    return (
        <div
            className={cn(
                'flex flex-col items-start gap-2 rounded-md border p-6',
                tone === 'danger' ? 'border-danger-200 bg-danger-50' : 'border-neutral-200 bg-neutral-50'
            )}
        >
            <p className={cn('text-subtitle font-semibold', tone === 'danger' ? 'text-danger-700' : 'text-neutral-800')}>
                {title}
            </p>
            <p className={cn('text-body', tone === 'danger' ? 'text-danger-700' : 'text-neutral-600')}>{body}</p>
            {action}
        </div>
    );
}
