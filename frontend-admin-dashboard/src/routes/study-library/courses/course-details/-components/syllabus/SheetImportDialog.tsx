import { useEffect, useRef, useState } from 'react';
import { toast } from 'sonner';
import { DownloadSimple, FileArrowUp, WarningCircle } from '@phosphor-icons/react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { MyDialog } from '@/components/design-system/dialog';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { Label } from '@/components/ui/label';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import {
    importStartDates,
    importSyllabusSheet,
    syllabusError,
    syllabusKeys,
    type ImportResult,
    type ImportRow,
    type Pacing,
    type RowError,
    type StartDateRow,
    type StartDatesResult,
} from '@/services/syllabus-tracking';
import {
    asAliases,
    missingColumns,
    readSheetFile,
    rowsOf,
    START_DATE_COLUMNS,
    SYLLABUS_COLUMNS,
    templateCsv,
} from './sheet-rows';
import { fmtDate } from './format';

type Mode = 'syllabus' | 'start-dates';

interface Props {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    mode: Mode;
    packageId: string;
}

const TEMPLATES: Record<Mode, { file: string; header: string[]; example: string[][] }> = {
    syllabus: {
        file: 'syllabus-template.csv',
        header: ['Level', 'Unit path', 'Length', 'Portion'],
        example: [
            ['Adya', 'Trimester 1 > Month 1 > Weeks 1-2', '2', 'Tatta adavu 1 to 4'],
            ['Adya', 'Trimester 1 > Month 1 > Weeks 1-2', '', 'Natta adavu 1 to 2'],
        ],
    },
    'start-dates': {
        file: 'batch-start-dates-template.csv',
        header: ['Batch', 'Start date', 'End date', 'Week offset'],
        example: [['TU11AM-TH11AM', '2026-01-01', '2027-01-31', '0']],
    },
};

/**
 * Sheet import with a dry run first: the server says what it would create and lists every row it
 * cannot read; nothing is written until the admin confirms a clean sheet.
 */
export function SheetImportDialog({ open, onOpenChange, mode, packageId }: Props) {
    const queryClient = useQueryClient();
    const fileInput = useRef<HTMLInputElement>(null);
    const [fileName, setFileName] = useState('');
    const [readError, setReadError] = useState<string | null>(null);
    const [syllabusRows, setSyllabusRows] = useState<ImportRow[]>([]);
    const [dateRows, setDateRows] = useState<StartDateRow[]>([]);
    const [pacing, setPacing] = useState<Pacing>('WEEKS');
    const [labels, setLabels] = useState<[string, string, string]>(['Trimester', 'Month', 'Week']);
    const [preview, setPreview] = useState<ImportResult | StartDatesResult | null>(null);

    useEffect(() => {
        if (!open) return;
        setFileName('');
        setReadError(null);
        setSyllabusRows([]);
        setDateRows([]);
        setPreview(null);
    }, [open]);

    const run = useMutation({
        mutationFn: async (dryRun: boolean) =>
            mode === 'syllabus'
                ? importSyllabusSheet(packageId, { pacing, labels, rows: syllabusRows }, dryRun)
                : importStartDates({ package_id: packageId, rows: dateRows }, dryRun),
        onSuccess: (result, dryRun) => {
            if (dryRun || result.errors.length > 0) {
                setPreview(result);
                return;
            }
            queryClient.invalidateQueries({ queryKey: syllabusKeys.all });
            toast.success(mode === 'syllabus' ? 'Syllabus imported' : 'Start dates saved');
            onOpenChange(false);
        },
        onError: (e) => toast.error(syllabusError(e, 'The sheet could not be checked')),
    });

    const onFile = async (file: File | undefined) => {
        if (!file) return;
        setFileName(file.name);
        setPreview(null);
        setReadError(null);
        try {
            const cells = await readSheetFile(file);
            if (mode === 'syllabus') {
                const aliases = asAliases(SYLLABUS_COLUMNS);
                const missing = missingColumns(cells, aliases, ['level', 'path']);
                if (missing.length) throw new Error(`The sheet needs these columns: ${missing.join(', ')}`);
                setSyllabusRows(rowsOf(cells, aliases));
            } else {
                const aliases = asAliases(START_DATE_COLUMNS);
                const missing = missingColumns(cells, aliases, ['batch', 'start_date']);
                if (missing.length) throw new Error(`The sheet needs these columns: ${missing.join(', ')}`);
                setDateRows(rowsOf(cells, aliases));
            }
        } catch (e) {
            setReadError(e instanceof Error ? e.message : 'This file could not be read');
        }
    };

    const downloadTemplate = () => {
        const t = TEMPLATES[mode];
        const blob = new Blob([templateCsv(t.header, t.example)], { type: 'text/csv;charset=utf-8' });
        const url = URL.createObjectURL(blob);
        const a = document.createElement('a');
        a.href = url;
        a.download = t.file;
        a.click();
        URL.revokeObjectURL(url);
    };

    const rowCount = mode === 'syllabus' ? syllabusRows.length : dateRows.length;
    const errors: RowError[] = preview?.errors ?? [];
    const clean = !!preview && errors.length === 0;

    return (
        <MyDialog
            heading={mode === 'syllabus' ? 'Import syllabus from a sheet' : 'Batch start dates from a sheet'}
            open={open}
            onOpenChange={onOpenChange}
            dialogWidth="max-w-2xl"
            footerLeft={
                <MyButton buttonType="text" scale="small" onClick={downloadTemplate}>
                    <DownloadSimple className="size-4" /> Template
                </MyButton>
            }
            footer={
                <div className="flex justify-end gap-3">
                    <MyButton buttonType="secondary" onClick={() => onOpenChange(false)}>
                        Cancel
                    </MyButton>
                    {clean ? (
                        <MyButton buttonType="primary" disable={run.isPending} onClick={() => run.mutate(false)}>
                            {run.isPending ? 'Saving…' : 'Confirm and save'}
                        </MyButton>
                    ) : (
                        <MyButton
                            buttonType="primary"
                            disable={run.isPending || rowCount === 0 || !!readError}
                            onClick={() => run.mutate(true)}
                        >
                            {run.isPending ? 'Checking…' : 'Check sheet'}
                        </MyButton>
                    )}
                </div>
            }
        >
            <div className="space-y-4">
                <p className="text-body text-neutral-600">
                    {mode === 'syllabus'
                        ? 'One row per portion. The unit path names up to three levels separated by ">". Put the length (weeks or classes) on the first row of each lowest unit. A level whose syllabus already has taught portions cannot be replaced.'
                        : 'One row per batch: its name (or id), start date and, if you know it, the end date. Week offset makes week numbers continue from an earlier level.'}
                </p>
                {mode === 'syllabus' && (
                    <div className="grid gap-4 sm:grid-cols-2">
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
                        </div>
                        <div className="space-y-2">
                            <Label className="text-subtitle font-regular">Words for the three levels</Label>
                            <div className="grid grid-cols-3 gap-2">
                                {labels.map((l, i) => (
                                    <MyInput
                                        key={i}
                                        size="small"
                                        className="sm:w-full"
                                        input={l}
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
                        </div>
                    </div>
                )}
                <div className="flex flex-wrap items-center gap-3 rounded-md border border-dashed border-neutral-300 p-4">
                    <FileArrowUp className="size-6 text-primary-500" />
                    <div className="flex-1 text-body text-neutral-700">
                        {fileName ? (
                            <>
                                {fileName} · {rowCount} {rowCount === 1 ? 'row' : 'rows'}
                            </>
                        ) : (
                            'Choose an .xlsx or .csv file'
                        )}
                    </div>
                    <MyButton buttonType="secondary" scale="small" onClick={() => fileInput.current?.click()}>
                        {fileName ? 'Choose another' : 'Choose file'}
                    </MyButton>
                    <input
                        ref={fileInput}
                        type="file"
                        accept=".xlsx,.xls,.csv"
                        className="hidden"
                        onChange={(e) => {
                            void onFile(e.target.files?.[0]);
                            e.target.value = '';
                        }}
                    />
                </div>
                {readError && (
                    <p className="flex items-center gap-2 text-body text-danger-600">
                        <WarningCircle className="size-4" /> {readError}
                    </p>
                )}
                {preview && mode === 'syllabus' && 'levels' in preview && (
                    <ul className="divide-y divide-neutral-200 rounded-md border border-neutral-200">
                        {preview.levels.map((l) => (
                            <li key={l.level_id} className="p-3 text-body text-neutral-700">
                                <span className="font-semibold text-neutral-800">{l.level_name}</span>: {l.units}{' '}
                                units, {l.portions} portions, {l.total_length} {pacing === 'WEEKS' ? 'weeks' : 'classes'}
                                {l.replaces_existing && (
                                    <span className="text-warning-700"> · replaces the current syllabus</span>
                                )}
                            </li>
                        ))}
                    </ul>
                )}
                {preview && mode === 'start-dates' && 'rows' in preview && preview.rows.length > 0 && (
                    <div className="space-y-1">
                        <p className="text-body text-neutral-700">
                            {preview.creates} new {preview.creates === 1 ? 'plan' : 'plans'}, {preview.updates}{' '}
                            {preview.updates === 1 ? 'plan' : 'plans'} with new dates
                        </p>
                        <ul className="max-h-48 divide-y divide-neutral-100 overflow-y-auto rounded-md border border-neutral-200">
                            {preview.rows.map((r) => (
                                <li key={r.row} className="flex justify-between gap-3 p-2 text-caption text-neutral-700">
                                    <span>{r.batch_name}</span>
                                    <span>
                                        {fmtDate(r.start_date)}
                                        {r.end_date ? ` → ${fmtDate(r.end_date)}` : ''}
                                        {r.week_offset ? ` · from week ${r.week_offset + 1}` : ''}
                                    </span>
                                </li>
                            ))}
                        </ul>
                    </div>
                )}
                {errors.length > 0 && (
                    <div className="space-y-1 rounded-md border border-danger-200 bg-danger-50 p-3">
                        <p className="text-subtitle font-semibold text-danger-700">
                            Fix {errors.length === 1 ? 'this' : `these ${errors.length}`} and choose the file again
                        </p>
                        <ul className="max-h-48 list-disc space-y-1 overflow-y-auto ps-5 text-body text-danger-700">
                            {errors.map((e, i) => (
                                <li key={i}>
                                    {e.row > 0 ? `Row ${e.row}: ` : ''}
                                    {e.message}
                                </li>
                            ))}
                        </ul>
                    </div>
                )}
                {clean && (
                    <p className="text-body text-success-700">The sheet is ready. Nothing is saved until you confirm.</p>
                )}
            </div>
        </MyDialog>
    );
}
