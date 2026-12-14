import { useEffect, useMemo, useState } from 'react';
import { toast } from 'sonner';
import { ArrowDown, ArrowUp, CaretDown, CaretRight, Plus, Trash } from '@phosphor-icons/react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { MyDialog } from '@/components/design-system/dialog';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { Skeleton } from '@/components/ui/skeleton';
import { Textarea } from '@/components/ui/textarea';
import { Label } from '@/components/ui/label';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import { cn } from '@/lib/utils';
import {
    createSyllabus,
    fetchSyllabus,
    saveSyllabus,
    syllabusError,
    syllabusKeys,
    type CoverageMode,
    type Pacing,
} from '@/services/syllabus-tracking';
import {
    blankUnit,
    countLeaves,
    droppedTaught,
    moveUnit,
    removeUnit,
    toEdit,
    toSave,
    treeProblem,
    updateUnit,
    type EditUnit,
} from './editor-tree';

interface Props {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    /** Existing syllabus to edit, or null to create one for this course level. */
    syllabusId: string | null;
    packageId: string;
    levelId: string;
    levelName: string;
}

const DEFAULT_LABELS: [string, string, string] = ['Unit', 'Chapter', 'Topic'];

/** Admin editor for a course level's syllabus: settings, then the unit tree with portions. */
export function SyllabusEditorDialog({ open, onOpenChange, syllabusId, packageId, levelId, levelName }: Props) {
    const queryClient = useQueryClient();
    const [name, setName] = useState(levelName);
    const [pacing, setPacing] = useState<Pacing>('WEEKS');
    const [coverage, setCoverage] = useState<CoverageMode>('FROM_ATTENDANCE');
    const [labels, setLabels] = useState<[string, string, string]>(DEFAULT_LABELS);
    const [units, setUnits] = useState<EditUnit[]>([]);
    const [openKeys, setOpenKeys] = useState<Set<string>>(new Set());
    const [lostTaught, setLostTaught] = useState<string[] | null>(null);

    const loaded = useQuery({
        queryKey: syllabusKeys.syllabus(syllabusId ?? 'new'),
        queryFn: () => fetchSyllabus(syllabusId as string),
        enabled: open && !!syllabusId,
        staleTime: 0,
    });

    useEffect(() => {
        if (!open) return;
        setLostTaught(null);
        if (!syllabusId) {
            setName(levelName);
            setPacing('WEEKS');
            setCoverage('FROM_ATTENDANCE');
            setLabels(DEFAULT_LABELS);
            setUnits([blankUnit('')]);
            return;
        }
        const s = loaded.data;
        if (!s) return;
        setName(s.name);
        setPacing(s.pacing);
        setCoverage(s.coverage_mode);
        setLabels(s.labels);
        setUnits(toEdit(s.units));
        setOpenKeys(new Set());
    }, [open, syllabusId, loaded.data, levelName]);

    const problem = treeProblem(units);
    const totals = useMemo(() => countLeaves(units), [units]);

    const save = useMutation({
        mutationFn: async () => {
            const tree = toSave(units);
            const body = { name, pacing, coverage_mode: coverage, labels, alert_depth: 'TOP' as const, units: tree };
            let id = syllabusId;
            if (!id) {
                const created = await createSyllabus({
                    package_id: packageId,
                    level_id: levelId,
                    name,
                    pacing,
                    coverage_mode: coverage,
                    labels,
                });
                id = created.id;
            }
            return saveSyllabus(id, body);
        },
        onSuccess: () => {
            queryClient.invalidateQueries({ queryKey: syllabusKeys.all });
            toast.success('Syllabus saved. Batch plans have been updated.');
            onOpenChange(false);
        },
        onError: (e) => toast.error(syllabusError(e, 'Could not save the syllabus')),
    });

    const onSave = () => {
        if (problem) {
            toast.error(problem);
            return;
        }
        if (loaded.data) {
            const lost = droppedTaught(loaded.data.units, toSave(units));
            if (lost.length > 0 && !lostTaught) {
                setLostTaught(lost);
                return;
            }
        }
        save.mutate();
    };

    const toggleOpen = (key: string) =>
        setOpenKeys((prev) => {
            const next = new Set(prev);
            if (next.has(key)) next.delete(key);
            else next.add(key);
            return next;
        });

    const lengthWord = pacing === 'WEEKS' ? 'weeks' : 'classes';

    const renderUnits = (list: EditUnit[], depth: number) => (
        <ul className={cn('space-y-2', depth > 1 && 'ms-4 border-s border-neutral-200 ps-3')}>
            {list.map((u, i) => {
                const leaf = u.children.length === 0;
                const isOpen = openKeys.has(u.key);
                const lines = u.portionsText.split('\n').filter((l) => l.trim()).length;
                return (
                    <li key={u.key} className="space-y-2">
                        <div className="flex flex-wrap items-center gap-2 rounded-md border border-neutral-200 bg-white p-2">
                            <span className="text-caption text-neutral-500">{labels[depth - 1]}</span>
                            <div className="min-w-48 flex-1">
                                <MyInput
                                    size="small"
                                    className="sm:w-full"
                                    inputPlaceholder={`${labels[depth - 1]} name`}
                                    input={u.title}
                                    onChangeFunction={(e) =>
                                        setUnits((all) => updateUnit(all, u.key, (x) => ({ ...x, title: e.target.value })))
                                    }
                                />
                            </div>
                            {leaf && (
                                <div className="flex items-center gap-1">
                                    <MyInput
                                        size="small"
                                        inputType="number"
                                        className="sm:w-16"
                                        input={u.length}
                                        onChangeFunction={(e) =>
                                            setUnits((all) =>
                                                updateUnit(all, u.key, (x) => ({ ...x, length: e.target.value }))
                                            )
                                        }
                                    />
                                    <span className="text-caption text-neutral-500">{lengthWord}</span>
                                </div>
                            )}
                            {leaf && (
                                <MyButton buttonType="text" scale="small" onClick={() => toggleOpen(u.key)}>
                                    {isOpen ? <CaretDown className="size-4" /> : <CaretRight className="size-4" />}
                                    {lines} {lines === 1 ? 'portion' : 'portions'}
                                </MyButton>
                            )}
                            <div className="ms-auto flex items-center">
                                {depth < 3 && (
                                    <MyButton
                                        buttonType="text"
                                        scale="small"
                                        aria-label={`Add ${labels[depth]}`}
                                        onClick={() =>
                                            setUnits((all) =>
                                                updateUnit(all, u.key, (x) => ({
                                                    ...x,
                                                    portionsText: '',
                                                    children: [...x.children, blankUnit('')],
                                                }))
                                            )
                                        }
                                    >
                                        <Plus className="size-4" /> {labels[depth]}
                                    </MyButton>
                                )}
                                <MyButton
                                    buttonType="text"
                                    scale="small"
                                    aria-label="Move up"
                                    disable={i === 0}
                                    onClick={() => setUnits((all) => moveUnit(all, u.key, -1))}
                                >
                                    <ArrowUp className="size-4" />
                                </MyButton>
                                <MyButton
                                    buttonType="text"
                                    scale="small"
                                    aria-label="Move down"
                                    disable={i === list.length - 1}
                                    onClick={() => setUnits((all) => moveUnit(all, u.key, 1))}
                                >
                                    <ArrowDown className="size-4" />
                                </MyButton>
                                <MyButton
                                    buttonType="text"
                                    scale="small"
                                    aria-label="Remove"
                                    onClick={() => setUnits((all) => removeUnit(all, u.key))}
                                >
                                    <Trash className="size-4 text-danger-600" />
                                </MyButton>
                            </div>
                        </div>
                        {leaf && isOpen && (
                            <div className="ms-4 space-y-1">
                                <Textarea
                                    value={u.portionsText}
                                    rows={Math.min(10, Math.max(3, lines + 1))}
                                    placeholder="One portion per line, in teaching order"
                                    onChange={(e) =>
                                        setUnits((all) =>
                                            updateUnit(all, u.key, (x) => ({ ...x, portionsText: e.target.value }))
                                        )
                                    }
                                />
                                <p className="text-caption text-neutral-500">
                                    A portion is what a teacher marks as taught. With no portions, the{' '}
                                    {labels[depth - 1]?.toLowerCase()} itself becomes one.
                                </p>
                            </div>
                        )}
                        {!leaf && renderUnits(u.children, depth + 1)}
                    </li>
                );
            })}
        </ul>
    );

    return (
        <MyDialog
            heading={syllabusId ? `Edit syllabus · ${levelName}` : `New syllabus · ${levelName}`}
            open={open}
            onOpenChange={onOpenChange}
            dialogWidth="max-w-4xl"
            footerLeft={
                <span className="text-caption text-neutral-500">
                    {totals.leaves} lowest units · {totals.portions} portions · {totals.length} {lengthWord}
                </span>
            }
            footer={
                <div className="flex justify-end gap-3">
                    <MyButton buttonType="secondary" onClick={() => onOpenChange(false)}>
                        Cancel
                    </MyButton>
                    <MyButton buttonType="primary" disable={save.isPending || loaded.isLoading} onClick={onSave}>
                        {save.isPending ? 'Saving…' : 'Save syllabus'}
                    </MyButton>
                </div>
            }
        >
            {syllabusId && loaded.isLoading ? (
                <div className="space-y-3">
                    <Skeleton className="h-9 w-1/2" />
                    <Skeleton className="h-24 w-full" />
                </div>
            ) : syllabusId && loaded.isError ? (
                <div className="rounded-md border border-danger-200 bg-danger-50 p-3 text-body text-danger-700">
                    {syllabusError(loaded.error, 'Could not load the syllabus')}
                </div>
            ) : (
                <div className="space-y-6">
                    <section className="grid gap-4 sm:grid-cols-2">
                        <MyInput
                            label="Name"
                            required
                            className="sm:w-full"
                            input={name}
                            onChangeFunction={(e) => setName(e.target.value)}
                        />
                        <div className="space-y-2">
                            <Label className="text-subtitle font-regular">Lengths are counted in</Label>
                            <RadioGroup
                                value={pacing}
                                onValueChange={(v) => setPacing(v as Pacing)}
                                className="flex gap-4"
                            >
                                <label className="flex items-center gap-2 text-body">
                                    <RadioGroupItem value="WEEKS" /> Weeks
                                </label>
                                <label className="flex items-center gap-2 text-body">
                                    <RadioGroupItem value="CLASSES" /> Classes
                                </label>
                            </RadioGroup>
                            <p className="text-caption text-neutral-500">
                                Weeks suit fixed weekly batches; classes follow the batch&apos;s timetable.
                            </p>
                        </div>
                        <div className="space-y-2 sm:col-span-2">
                            <Label className="text-subtitle font-regular">A student covers a portion when</Label>
                            <RadioGroup
                                value={coverage}
                                onValueChange={(v) => setCoverage(v as CoverageMode)}
                                className="space-y-1"
                            >
                                <label className="flex items-center gap-2 text-body">
                                    <RadioGroupItem value="FROM_ATTENDANCE" /> They attended the class it was
                                    taught in (teachers mark only exceptions)
                                </label>
                                <label className="flex items-center gap-2 text-body">
                                    <RadioGroupItem value="TEACHER_MARKS" /> The teacher ticks it for them
                                    (skill-based courses)
                                </label>
                            </RadioGroup>
                        </div>
                        <div className="space-y-2 sm:col-span-2">
                            <Label className="text-subtitle font-regular">Your words for the three levels</Label>
                            <div className="grid gap-2 sm:grid-cols-3">
                                {labels.map((l, i) => (
                                    <MyInput
                                        key={i}
                                        size="small"
                                        className="sm:w-full"
                                        input={l}
                                        inputPlaceholder={DEFAULT_LABELS[i]}
                                        onChangeFunction={(e) =>
                                            setLabels((prev) => {
                                                const next = [...prev] as [string, string, string];
                                                next[i] = e.target.value;
                                                return next;
                                            })
                                        }
                                    />
                                ))}
                            </div>
                            <p className="text-caption text-neutral-500">
                                For example Trimester / Month / Week, or Unit / Chapter / Topic.
                            </p>
                        </div>
                    </section>
                    {lostTaught && (
                        <div className="space-y-2 rounded-md border border-warning-300 bg-warning-50 p-3">
                            <p className="text-body text-warning-700">
                                {lostTaught.length} removed{' '}
                                {lostTaught.length === 1 ? 'portion was' : 'portions were'} already marked
                                taught: {lostTaught.slice(0, 3).join(', ')}
                                {lostTaught.length > 3 ? '…' : ''}. They will be archived with their
                                records, not deleted. Press Save syllabus again to confirm.
                            </p>
                        </div>
                    )}
                    <section className="space-y-3">
                        <div className="flex items-center justify-between">
                            <h3 className="text-subtitle font-semibold text-neutral-800">Units</h3>
                            <MyButton
                                buttonType="secondary"
                                scale="small"
                                onClick={() => setUnits((all) => [...all, blankUnit('')])}
                            >
                                <Plus className="size-4" /> {labels[0]}
                            </MyButton>
                        </div>
                        {units.length === 0 ? (
                            <p className="rounded-md border border-dashed border-neutral-300 p-4 text-center text-body text-neutral-500">
                                No units yet. Add the first {labels[0]?.toLowerCase()}.
                            </p>
                        ) : (
                            renderUnits(units, 1)
                        )}
                        {problem && <p className="text-caption text-danger-600">{problem}</p>}
                    </section>
                </div>
            )}
        </MyDialog>
    );
}
