import { useEffect, useMemo, useRef, useState } from 'react';
import { toast } from 'sonner';
import { FileArrowUp, WarningCircle } from '@phosphor-icons/react';
import { AiMark } from '@/components/design-system/ai-mark';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { MyDialog } from '@/components/design-system/dialog';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { Label } from '@/components/ui/label';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import {
    draftSyllabusWithAi,
    importSyllabusSheet,
    syllabusError,
    syllabusKeys,
    type AiSyllabusDraft,
    type ImportResult,
    type Pacing,
} from '@/services/syllabus-tracking';

interface Props {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    packageId: string;
    levelId: string;
    levelName: string;
}

const MAX_BYTES = 10 * 1024 * 1024;

interface TreeUnit {
    title: string;
    length: string;
    portions: string[];
    children: TreeUnit[];
}

/** Rows back into a tree for the preview (rows are in order; a path names its units). */
function toTree(draft: AiSyllabusDraft): TreeUnit[] {
    const roots: TreeUnit[] = [];
    const index = new Map<string, TreeUnit>();
    for (const r of draft.rows) {
        const parts = r.path.split('>').map((p) => p.trim()).filter(Boolean);
        let siblings = roots;
        let key = '';
        let unit: TreeUnit | undefined;
        for (const part of parts) {
            key += `>${part}`;
            unit = index.get(key);
            if (!unit) {
                unit = { title: part, length: '', portions: [], children: [] };
                index.set(key, unit);
                siblings.push(unit);
            }
            siblings = unit.children;
        }
        if (!unit) continue;
        if (r.length) unit.length = r.length;
        if (r.portion) unit.portions.push(r.portion);
    }
    return roots;
}

/**
 * Draft a level's syllabus from a document with AI, preview it, and import it through the same dry
 * run as a sheet. The admin edits it afterwards in the syllabus editor.
 */
export function AiDraftDialog({ open, onOpenChange, packageId, levelId, levelName }: Props) {
    const queryClient = useQueryClient();
    const fileInput = useRef<HTMLInputElement>(null);
    const [file, setFile] = useState<File | null>(null);
    const [pacing, setPacing] = useState<Pacing>('WEEKS');
    const [draft, setDraft] = useState<AiSyllabusDraft | null>(null);
    const [labels, setLabels] = useState<[string, string, string]>(['Unit', 'Topic', 'Lesson']);
    const [check, setCheck] = useState<ImportResult | null>(null);

    useEffect(() => {
        if (!open) return;
        setFile(null);
        setDraft(null);
        setCheck(null);
        setPacing('WEEKS');
    }, [open]);

    const body = (d: AiSyllabusDraft) => ({ pacing: d.pacing, labels: [...labels], rows: d.rows });

    const dryRun = useMutation({
        mutationFn: (d: AiSyllabusDraft) => importSyllabusSheet(packageId, body(d), true),
        onSuccess: setCheck,
        onError: (e) => toast.error(syllabusError(e, 'The draft could not be checked')),
    });

    const drafting = useMutation({
        mutationFn: () => draftSyllabusWithAi(packageId, levelId, pacing, file as File),
        onSuccess: (d) => {
            setDraft(d);
            setLabels([d.labels[0] ?? 'Unit', d.labels[1] ?? 'Topic', d.labels[2] ?? 'Lesson']);
            dryRun.mutate(d);
        },
        onError: (e) => toast.error(syllabusError(e, 'The AI could not draft a syllabus')),
    });

    const importing = useMutation({
        mutationFn: (d: AiSyllabusDraft) => importSyllabusSheet(packageId, body(d), false),
        onSuccess: (r) => {
            if (r.errors.length) {
                setCheck(r);
                toast.error(r.errors[0]?.message ?? 'The syllabus could not be imported');
                return;
            }
            queryClient.invalidateQueries({ queryKey: syllabusKeys.all });
            toast.success(`Syllabus for ${levelName} created. Check it in the editor and adjust lengths.`);
            onOpenChange(false);
        },
        onError: (e) => toast.error(syllabusError(e, 'The syllabus could not be imported')),
    });

    const tree = useMemo(() => (draft ? toTree(draft) : []), [draft]);
    const summary = check?.levels[0];
    const errors = check?.errors ?? [];
    const unit = pacing === 'WEEKS' ? 'weeks' : 'classes';

    const pick = (f: File | undefined) => {
        if (!f) return;
        if (f.size > MAX_BYTES) {
            toast.error('Files up to 10 MB.');
            return;
        }
        setFile(f);
    };

    const footer = draft ? (
        <div className="flex w-full flex-wrap justify-end gap-2">
            <MyButton buttonType="secondary" scale="medium" onClick={() => setDraft(null)} disable={importing.isPending}>
                Start again
            </MyButton>
            <MyButton
                buttonType="primary"
                scale="medium"
                disable={!check || errors.length > 0 || dryRun.isPending || importing.isPending}
                onClick={() => importing.mutate(draft)}
            >
                {importing.isPending ? 'Creating…' : 'Create syllabus'}
            </MyButton>
        </div>
    ) : (
        <div className="flex w-full justify-end gap-2">
            <MyButton buttonType="secondary" scale="medium" onClick={() => onOpenChange(false)}>
                Cancel
            </MyButton>
            <MyButton
                buttonType="primary"
                scale="medium"
                disable={!file || drafting.isPending}
                onClick={() => drafting.mutate()}
            >
                <AiMark className="size-4" /> {drafting.isPending ? 'Reading the document…' : 'Draft with AI'}
            </MyButton>
        </div>
    );

    return (
        <MyDialog
            heading={`Draft the ${levelName} syllabus from a document`}
            open={open}
            onOpenChange={(o) => !drafting.isPending && !importing.isPending && onOpenChange(o)}
            dialogWidth="max-w-3xl"
            footer={footer}
        >
            {!draft ? (
                <div className="space-y-5">
                    <p className="text-body text-neutral-600">
                        Upload the syllabus as a PDF, Word or text file. The AI lays it out as units and portions with
                        lengths; you check it here before anything is saved. Uses your institute&apos;s AI credits.
                    </p>
                    <div className="space-y-2">
                        <Label>Document</Label>
                        <input
                            ref={fileInput}
                            type="file"
                            accept=".pdf,.docx,.txt,.md,application/pdf"
                            className="hidden"
                            onChange={(e) => pick(e.target.files?.[0])}
                        />
                        <button
                            type="button"
                            onClick={() => fileInput.current?.click()}
                            className="flex w-full flex-col items-center gap-2 rounded-lg border border-dashed border-neutral-300 p-6 text-center hover:border-primary-300 hover:bg-primary-50"
                        >
                            <FileArrowUp className="size-6 text-primary-500" />
                            <span className="text-body font-medium text-neutral-800">
                                {file ? file.name : 'Choose a file'}
                            </span>
                            <span className="text-caption text-neutral-500">
                                PDF with selectable text, Word or text · up to 10 MB
                            </span>
                        </button>
                    </div>
                    <div className="space-y-2">
                        <Label>Plan the syllabus in</Label>
                        <RadioGroup
                            value={pacing}
                            onValueChange={(v) => setPacing(v as Pacing)}
                            className="flex flex-wrap gap-4"
                        >
                            <label className="flex items-center gap-2 text-body text-neutral-700">
                                <RadioGroupItem value="WEEKS" /> Weeks
                            </label>
                            <label className="flex items-center gap-2 text-body text-neutral-700">
                                <RadioGroupItem value="CLASSES" /> Classes
                            </label>
                        </RadioGroup>
                    </div>
                    {drafting.isPending && (
                        <p className="text-caption text-neutral-500" aria-live="polite">
                            This can take up to two minutes for a long document.
                        </p>
                    )}
                </div>
            ) : (
                <div className="space-y-4">
                    {draft.trimmed && (
                        <p className="flex items-start gap-2 rounded-md border border-warning-200 bg-warning-50 p-3 text-caption text-warning-700">
                            <WarningCircle className="mt-0.5 size-4 shrink-0" />
                            The document was long, so only its first part was read. Check that nothing at the end is
                            missing.
                        </p>
                    )}
                    <div className="grid gap-3 sm:grid-cols-3">
                        {(['Top level', 'Second level', 'Third level'] as const).map((title, i) => (
                            <MyInput
                                key={title}
                                label={`${title} is called`}
                                inputType="text"
                                input={labels[i]}
                                onChangeFunction={(e) => {
                                    const next = [...labels] as [string, string, string];
                                    next[i] = e.target.value;
                                    setLabels(next);
                                    setCheck(null);
                                }}
                                onBlur={() => draft && dryRun.mutate(draft)}
                            />
                        ))}
                    </div>
                    <p className="text-body text-neutral-700">
                        {summary
                            ? `${summary.units} units, ${summary.portions} portions, ${summary.total_length} ${unit}`
                            : `${draft.units} units, ${draft.portions} portions`}
                        {summary?.replaces_existing && (
                            <span className="text-warning-700"> · replaces the current syllabus for {levelName}</span>
                        )}
                    </p>
                    <div className="max-h-96 overflow-y-auto rounded-md border border-neutral-200 p-3">
                        <DraftTree units={tree} unit={unit} />
                    </div>
                    {dryRun.isPending && <p className="text-caption text-neutral-500">Checking the draft…</p>}
                    {errors.length > 0 && (
                        <div className="rounded-md border border-danger-200 bg-danger-50 p-3">
                            <p className="text-body font-semibold text-danger-700">This draft cannot be created yet</p>
                            <ul className="mt-1 list-disc space-y-0.5 pl-5 text-caption text-danger-700">
                                {errors.slice(0, 8).map((e, i) => (
                                    <li key={i}>{e.message}</li>
                                ))}
                            </ul>
                        </div>
                    )}
                    {check && errors.length === 0 && (
                        <p className="text-body text-success-700">
                            Ready. Nothing is saved until you choose Create syllabus; you can edit everything afterwards.
                        </p>
                    )}
                </div>
            )}
        </MyDialog>
    );
}

function DraftTree({ units, unit }: { units: TreeUnit[]; unit: string }) {
    return (
        <ul className="space-y-2">
            {units.map((u, i) => (
                <li key={`${u.title}-${i}`}>
                    <p className="text-body font-medium text-neutral-800">
                        {u.title}
                        {u.length && (
                            <span className="ml-2 text-caption font-normal text-neutral-500">
                                {u.length} {Number(u.length) === 1 ? unit.replace(/s$/, '') : unit}
                            </span>
                        )}
                    </p>
                    {u.portions.length > 0 && (
                        <ul className="ml-4 mt-1 list-disc space-y-0.5 pl-4 text-caption text-neutral-600">
                            {u.portions.map((p, j) => (
                                <li key={j}>{p}</li>
                            ))}
                        </ul>
                    )}
                    {u.children.length > 0 && (
                        <div className="ml-4 mt-1 border-l border-neutral-200 pl-3">
                            <DraftTree units={u.children} unit={unit} />
                        </div>
                    )}
                </li>
            ))}
        </ul>
    );
}
