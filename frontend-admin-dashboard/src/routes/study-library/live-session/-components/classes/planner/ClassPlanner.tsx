import { useMemo, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { CheckCircle, FloppyDisk, Plus, Trash } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { SearchableSelect } from '@/components/design-system/searchable-select';
import {
    Table,
    TableBody,
    TableCell,
    TableHead,
    TableHeader,
    TableRow,
} from '@/components/ui/table';
import { Tabs, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { fetchEligibleOrgUsers } from '@/routes/manage-institute/teams/-services/institute-users-service';
import {
    checkPlan,
    deletePlan,
    getPlan,
    listPlans,
    markPlanPublished,
    plansKey,
    savePlan,
    solvePlan,
    type CheckResult,
    type Placement,
    type PlanInput,
    type PlanResult,
    type Problem as PlanProblem,
    getTeacherSubjects,
    teacherSubjectsKey,
    batchBranchesKey,
    getBatchBranches,
} from '@/services/class-planner';
import { apiMessage, getVenues, venuesKey } from '@/services/class-timetable';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { batchOptions } from '../../calendar/calendar-utils';
import { Problem, PublishClasses, Step } from '../upload/PublishClasses';
import { PlanGrid, type GridBy } from './PlanGrid';
import { useBranches } from '../useBranches';
import { BatchesStep, RoomsStep, TeachersStep, WeekStep } from './PlannerInputs';
import { classesOf, cleanInput, emptyInput, inputGaps } from './plan-utils';
import { PageHeader } from '@/components/design-system/page-header';

const SECONDS = 20;

/** Weekly timetable from what each batch needs and who can teach it, published as normal classes. */
export function ClassPlanner({ title }: { title: string }) {
    const { t } = useTranslation('classPlanner');
    const queryClient = useQueryClient();
    const instituteId = getCurrentInstituteId() ?? '';
    const details = useInstituteDetailsStore((s) => s.instituteDetails);

    const [planId, setPlanId] = useState<string | undefined>();
    const [name, setName] = useState('');
    const [input, setInputState] = useState<PlanInput>(emptyInput);
    const [result, setResult] = useState<PlanResult | null>(null);
    const [movedByHand, setMovedByHand] = useState(false);
    const [madeFrom, setMadeFrom] = useState<string | null>(null);
    const [check, setCheck] = useState<CheckResult | null>(null);
    const [dirty, setDirty] = useState(false);
    const [by, setBy] = useState<GridBy>('BATCH');
    const [viewId, setViewId] = useState('');

    const staff = useQuery({
        queryKey: ['class-timetable-staff', instituteId],
        queryFn: () => fetchEligibleOrgUsers(instituteId),
        enabled: !!instituteId,
        staleTime: 5 * 60 * 1000,
    });
    const venues = useQuery({
        queryKey: venuesKey(instituteId),
        queryFn: () => getVenues(instituteId),
        enabled: !!instituteId,
    });
    const known = useQuery({
        queryKey: teacherSubjectsKey(instituteId),
        queryFn: () => getTeacherSubjects(instituteId),
        enabled: !!instituteId,
        staleTime: 5 * 60 * 1000,
    });
    const knownByTeacher = useMemo(
        () => Object.fromEntries((known.data ?? []).map((k) => [k.userId, k.subjects])),
        [known.data]
    );
    const branches = useBranches();
    const guesses = useQuery({
        queryKey: batchBranchesKey(instituteId),
        queryFn: () => getBatchBranches(instituteId),
        enabled: !!instituteId && branches.hasBranches,
        staleTime: 5 * 60 * 1000,
    });
    const guessedBranch = useMemo(
        () => Object.fromEntries((guesses.data ?? []).map((g) => [g.batchId, g.branchId])),
        [guesses.data]
    );
    const plans = useQuery({
        queryKey: plansKey(instituteId),
        queryFn: () => listPlans(instituteId),
        enabled: !!instituteId,
    });
    const teacherOptions = useMemo(
        () =>
            (staff.data ?? []).map((u) => ({ value: u.id, label: u.full_name || u.email || u.id })),
        [staff.data]
    );
    const batches = useMemo(() => batchOptions(details?.batches_for_sessions ?? [], ''), [details]);

    const nameOf = (id: string) =>
        input.batches.find((b) => b.batchId === id)?.name ??
        input.teachers.find((x) => x.userId === id)?.name ??
        input.rooms.find((r) => r.roomId === id)?.name ??
        teacherOptions.find((o) => o.value === id)?.label ??
        batches.find((o) => o.value === id)?.label ??
        id;

    const setInput = (next: PlanInput) => {
        setInputState(next);
        setCheck(null);
        setDirty(true);
    };
    const gaps = inputGaps(input);
    const locks = (result?.placements ?? []).filter((p) => p.locked);
    // Rooms' branches come from the room list as it is now, so a room moved to a branch after the plan was saved
    // is planned by its branch.
    const request = () => {
        const clean = cleanInput(input, locks);
        const rooms = clean.rooms.map((r) => {
            const venue = venues.data?.find((v) => v.id === r.roomId);
            return venue ? { ...r, branch: venue.subOrgId ?? null } : r;
        });
        return { ...clean, rooms, seconds: SECONDS };
    };
    const signature = JSON.stringify(cleanInput(input, []));
    const stale = !!result && madeFrom !== signature;

    const failed = (e: unknown) => t('error', { message: apiMessage(e) ?? String(e) });
    const runCheck = useMutation({
        mutationFn: () => checkPlan(instituteId, request()),
        onSuccess: setCheck,
    });
    const solve = useMutation({
        mutationFn: () => solvePlan(instituteId, request()),
        onSuccess: (r) => {
            setResult(r);
            setMovedByHand(false);
            setCheck(r.check);
            setMadeFrom(signature);
            setDirty(true);
            const first = input.batches[0]?.batchId ?? '';
            if (!viewId) setViewId(first);
        },
    });
    const save = useMutation({
        mutationFn: () =>
            savePlan(instituteId, planId, {
                name: name.trim() || t('plans.defaultName'),
                input,
                result,
            }),
        onSuccess: (saved) => {
            setPlanId(saved.id);
            setName(saved.name);
            setDirty(false);
            void queryClient.invalidateQueries({ queryKey: plansKey(instituteId) });
        },
    });
    const open = useMutation({
        mutationFn: (id: string) => getPlan(instituteId, id),
        onSuccess: (saved) => {
            setPlanId(saved.id);
            setName(saved.name);
            setInputState({ ...emptyInput(), ...saved.input, locks: [] });
            setResult(saved.result ?? null);
            setMovedByHand(false);
            setCheck(saved.result?.check ?? null);
            setMadeFrom(saved.result ? JSON.stringify(cleanInput(saved.input, [])) : null);
            setViewId(saved.input.batches[0]?.batchId ?? '');
            setBy('BATCH');
            setDirty(false);
        },
    });
    const remove = useMutation({
        mutationFn: () => deletePlan(instituteId, planId as string),
        onSuccess: () => {
            startNew();
            void queryClient.invalidateQueries({ queryKey: plansKey(instituteId) });
        },
    });
    const recordPublished = useMutation({
        mutationFn: (sessionIds: string[]) =>
            markPlanPublished(instituteId, planId as string, sessionIds),
        onSuccess: () => void queryClient.invalidateQueries({ queryKey: plansKey(instituteId) }),
    });

    const startNew = () => {
        setPlanId(undefined);
        setName('');
        setInputState(emptyInput());
        setResult(null);
        setMovedByHand(false);
        setCheck(null);
        setMadeFrom(null);
        setViewId('');
        setDirty(false);
    };

    const toggleLock = (p: Placement) => {
        setResult((r) =>
            r
                ? {
                      ...r,
                      placements: r.placements.map((x) =>
                          x === p ? { ...x, locked: !x.locked } : x
                      ),
                  }
                : r
        );
        setDirty(true);
    };
    const moveByHand = (placements: Placement[]) => {
        setResult((r) => (r ? { ...r, placements } : r));
        setMovedByHand(true);
        setDirty(true);
    };

    const problemText = (p: PlanProblem) =>
        t(`check.problem.${p.kind}`, {
            subject: p.subject ?? '',
            batch: p.batchId ? nameOf(p.batchId) : '',
            teacher: p.teacherId ? nameOf(p.teacherId) : '',
            needed: p.needed ?? 0,
            available: p.available ?? 0,
            branch: branches.nameOf(p.branchId),
        });

    const viewOptions = (
        by === 'BATCH'
            ? input.batches.map((b) => b.batchId)
            : by === 'TEACHER'
              ? input.teachers.map((x) => x.userId)
              : input.rooms.map((r) => r.roomId)
    ).map((id) => ({ value: id, label: nameOf(id) }));
    const shown = viewOptions.some((o) => o.value === viewId)
        ? viewId
        : viewOptions[0]?.value ?? '';
    const leftOutCount = (result?.leftOut ?? []).reduce((sum, l) => sum + l.count, 0);
    const publishable = useMemo(
        () => (result && !stale ? classesOf(input, result, nameOf) : null),
        // nameOf only reads input and loaded options, which are listed.
        // eslint-disable-next-line react-hooks/exhaustive-deps
        [result, stale, input, teacherOptions, batches]
    );

    return (
        <div className="flex max-w-6xl flex-col gap-5">
            <PageHeader title={title} description={t('intro')} />

            <div className="flex flex-wrap items-end gap-3">
                <SearchableSelect
                    options={(plans.data ?? []).map((p) => ({ value: p.id, label: p.name }))}
                    value={planId ?? ''}
                    onChange={(id) => id && open.mutate(id)}
                    placeholder={t('plans.open')}
                    className="w-full sm:w-64"
                />
                <MyInput
                    inputType="text"
                    label={t('plans.name')}
                    inputPlaceholder={t('plans.defaultName')}
                    input={name}
                    onChangeFunction={(e) => {
                        setName(e.target.value);
                        setDirty(true);
                    }}
                    className="w-full sm:w-64"
                />
                <MyButton type="button" disable={save.isPending} onClick={() => save.mutate()}>
                    <FloppyDisk /> {save.isPending ? t('plans.saving') : t('plans.save')}
                </MyButton>
                <MyButton type="button" buttonType="secondary" onClick={startNew}>
                    <Plus /> {t('plans.new')}
                </MyButton>
                {planId && (
                    <MyButton
                        type="button"
                        buttonType="text"
                        disable={remove.isPending}
                        onClick={() => window.confirm(t('plans.deleteConfirm')) && remove.mutate()}
                    >
                        <Trash /> {t('plans.delete')}
                    </MyButton>
                )}
                <span className="pb-2 text-caption text-neutral-500">
                    {dirty ? t('plans.unsaved') : planId ? t('plans.saved') : ''}
                </span>
            </div>
            {(save.error || open.error || remove.error) && (
                <Problem text={failed(save.error ?? open.error ?? remove.error)} />
            )}

            <WeekStep input={input} onChange={setInput} />
            <BatchesStep
                input={input}
                onChange={setInput}
                batchOptions={batches}
                teacherOptions={teacherOptions}
                branches={branches}
                guessedBranch={guessedBranch}
            />
            <TeachersStep
                input={input}
                onChange={setInput}
                teacherOptions={teacherOptions}
                known={knownByTeacher}
            />
            <RoomsStep
                input={input}
                onChange={setInput}
                venues={venues.data ?? []}
                branches={branches}
            />

            <Step title={t('check.title')}>
                {gaps.length > 0 && <Problem text={gaps.map((g) => t(`gaps.${g}`)).join(' ')} />}
                <div>
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        disable={gaps.length > 0 || runCheck.isPending}
                        onClick={() => runCheck.mutate()}
                    >
                        {runCheck.isPending ? t('check.running') : t('check.run')}
                    </MyButton>
                </div>
                {runCheck.error && <Problem text={failed(runCheck.error)} />}
                {check && (
                    <>
                        {check.problems.length ? (
                            <Problem
                                text={t('check.doesNotFit')}
                                lines={check.problems.map(problemText)}
                            />
                        ) : (
                            <p className="flex items-center gap-2 text-body text-success-600">
                                <CheckCircle /> {t('check.fits')}
                            </p>
                        )}
                        <div className="overflow-x-auto rounded-xl border border-neutral-200">
                            <Table>
                                <TableHeader>
                                    <TableRow>
                                        {(
                                            ['subject', 'needed', 'available', 'teachers'] as const
                                        ).map((c) => (
                                            <TableHead key={c}>{t(`check.${c}`)}</TableHead>
                                        ))}
                                    </TableRow>
                                </TableHeader>
                                <TableBody>
                                    {check.subjects.map((s) => (
                                        <TableRow key={s.subject}>
                                            <TableCell className="font-semibold">
                                                {s.subject}
                                            </TableCell>
                                            <TableCell>{s.needed}</TableCell>
                                            <TableCell
                                                className={
                                                    s.needed > s.available ? 'text-danger-600' : ''
                                                }
                                            >
                                                {s.available}
                                            </TableCell>
                                            <TableCell>{s.teachers}</TableCell>
                                        </TableRow>
                                    ))}
                                </TableBody>
                            </Table>
                        </div>
                    </>
                )}
            </Step>

            <Step title={t('make.title')}>
                <div className="flex flex-wrap gap-3">
                    <MyButton
                        type="button"
                        disable={gaps.length > 0 || solve.isPending}
                        onClick={() => solve.mutate()}
                    >
                        {result && locks.length ? t('make.again') : t('make.run')}
                    </MyButton>
                </div>
                {solve.isPending && (
                    <p className="text-body text-neutral-500">
                        {t('make.running', { seconds: SECONDS })}
                    </p>
                )}
                {solve.error && <Problem text={failed(solve.error)} />}
                {result && (
                    <>
                        {stale && <Problem text={t('make.changed')} />}
                        {result.complete ? (
                            <p className="flex items-center gap-2 text-body text-success-600">
                                <CheckCircle /> {t('make.complete')}
                            </p>
                        ) : (
                            <Problem
                                text={t('make.partial', { count: leftOutCount })}
                                lines={[
                                    ...result.leftOut.map((l) =>
                                        t('make.leftOut', {
                                            batch: nameOf(l.batchId),
                                            subject: l.subject,
                                            count: l.count,
                                        })
                                    ),
                                    ...result.check.problems.map(problemText),
                                ]}
                            />
                        )}
                        {Object.keys(result.quality).length > 0 && (
                            <div className="text-body text-neutral-600">
                                {t('make.quality')}
                                {Object.entries(result.quality).map(([rule, count]) => (
                                    <span
                                        key={rule}
                                        className="block text-caption text-neutral-500"
                                    >
                                        {t(`make.rule.${rule}`, {
                                            count,
                                            defaultValue: `${rule}: ${count}`,
                                        })}
                                    </span>
                                ))}
                                {movedByHand && (
                                    <span className="block text-caption text-neutral-500">
                                        {t('make.movedByHand')}
                                    </span>
                                )}
                            </div>
                        )}
                        {result.placements.length > 0 && (
                            <>
                                <div className="flex flex-wrap items-center gap-3">
                                    <span className="text-body text-neutral-600">
                                        {t('make.by')}
                                    </span>
                                    <Tabs value={by} onValueChange={(v) => setBy(v as GridBy)}>
                                        <TabsList>
                                            <TabsTrigger value="BATCH">
                                                {t('make.BATCH')}
                                            </TabsTrigger>
                                            <TabsTrigger value="TEACHER">
                                                {t('make.TEACHER')}
                                            </TabsTrigger>
                                            {input.rooms.length > 0 && (
                                                <TabsTrigger value="ROOM">
                                                    {t('make.ROOM')}
                                                </TabsTrigger>
                                            )}
                                        </TabsList>
                                    </Tabs>
                                    <SearchableSelect
                                        options={viewOptions}
                                        value={shown}
                                        onChange={setViewId}
                                        className="w-full sm:w-80"
                                    />
                                </div>
                                <p className="text-caption text-neutral-500">
                                    {t('make.lockHint')}
                                </p>
                                <PlanGrid
                                    input={input}
                                    placements={result.placements}
                                    by={by}
                                    id={shown}
                                    nameOf={nameOf}
                                    onToggleLock={toggleLock}
                                    onMove={moveByHand}
                                />
                            </>
                        )}
                    </>
                )}
            </Step>

            {publishable && publishable.classes.length > 0 && (
                <PublishClasses
                    classes={publishable.classes}
                    defaultRooms={publishable.rooms}
                    nameOf={nameOf}
                    titles={{ dates: t('publish.dates'), review: t('publish.review') }}
                    notice={
                        <>
                            <p className="text-caption text-neutral-500">{t('publish.hint')}</p>
                            {leftOutCount > 0 && (
                                <Problem text={t('publish.partial', { count: leftOutCount })} />
                            )}
                            {recordPublished.isSuccess && (
                                <p className="text-caption text-neutral-500">
                                    {t('publish.recorded')}
                                </p>
                            )}
                        </>
                    }
                    onCreated={(res) => {
                        const ids = res.results.flatMap((r) =>
                            r.success && r.session_id ? [r.session_id] : []
                        );
                        if (planId && ids.length) recordPublished.mutate(ids);
                    }}
                />
            )}
        </div>
    );
}
