import { useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { CheckCircle, FileXls } from '@phosphor-icons/react';
import { useDropzone } from 'react-dropzone';
import { useTranslation } from 'react-i18next';
import { MyInput } from '@/components/design-system/input';
import { MultiSelect } from '@/components/design-system/multi-select';
import { SearchableSelect } from '@/components/design-system/searchable-select';
import { Checkbox } from '@/components/ui/checkbox';
import { Tabs, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { fetchEligibleOrgUsers } from '@/routes/manage-institute/teams/-services/institute-users-service';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { batchOptions } from '../../calendar/calendar-utils';
import {
    guess,
    isComplete,
    isPeriodValid,
    looksLikeNoClass,
    planClasses,
    type Match,
    type PlannedClass,
    type TableIs,
} from './plan-classes';
import { Problem, PublishClasses, Step } from './PublishClasses';
import { readWorkbook, type Period, type SheetTimetable } from './read-timetable';
import { PageHeader } from '@/components/design-system/page-header';

/** Turns a weekly timetable sheet into weekly in-person classes. */
export function TimetableUpload({ title }: { title: string }) {
    const { t } = useTranslation('timetableUpload');
    const instituteId = getCurrentInstituteId() ?? '';
    const details = useInstituteDetailsStore((s) => s.instituteDetails);

    const [fileName, setFileName] = useState('');
    const [sheets, setSheets] = useState<SheetTimetable[] | null>(null);
    const [readError, setReadError] = useState(false);
    const [sheetIndex, setSheetIndex] = useState(0);
    const [periods, setPeriods] = useState<Period[]>([]);
    const [tableIs, setTableIs] = useState<TableIs | null>(null);
    const [tableEdits, setTableEdits] = useState<Record<string, Match>>({});
    const [cellEdits, setCellEdits] = useState<Record<string, Match>>({});

    const staff = useQuery({
        queryKey: ['class-timetable-staff', instituteId],
        queryFn: () => fetchEligibleOrgUsers(instituteId),
        enabled: !!instituteId,
        staleTime: 5 * 60 * 1000,
    });
    const teacherOptions = useMemo(
        () =>
            (staff.data ?? []).map((u) => ({ value: u.id, label: u.full_name || u.email || u.id })),
        [staff.data]
    );
    const batches = useMemo(() => batchOptions(details?.batches_for_sessions ?? [], ''), [details]);

    const sheet = sheets?.[sheetIndex];
    const titles = useMemo(() => [...new Set(sheet?.tables.map((x) => x.title))], [sheet]);
    const labels = useMemo(
        () => [...new Set(sheet?.tables.flatMap((x) => x.cells.map((c) => c.label)))].sort(),
        [sheet]
    );
    const countOf = (label: string) =>
        sheet?.tables.flatMap((x) => x.cells).filter((c) => c.label === label).length ?? 0;

    // Most table names matching teachers means each table is a teacher.
    const guessedTableIs: TableIs =
        titles.filter((x) => guess(x, teacherOptions)).length >=
        titles.filter((x) => guess(x, batches)).length
            ? 'TEACHER'
            : 'BATCH';
    const side = tableIs ?? guessedTableIs;
    const cellSide: TableIs = side === 'TEACHER' ? 'BATCH' : 'TEACHER';
    const suggest = (name: string, as: TableIs): Match => {
        if (as === 'TEACHER') {
            const teacherId = guess(name, teacherOptions);
            return teacherId ? { teacherId } : {};
        }
        if (looksLikeNoClass(name)) return { skip: true };
        const batchId = guess(name, batches);
        return batchId ? { batchIds: [batchId] } : {};
    };
    const tables = Object.fromEntries(
        titles.map((x) => [x, tableEdits[x] ?? suggest(x, side)])
    ) as Record<string, Match>;
    const cells = Object.fromEntries(
        labels.map((x) => [x, cellEdits[x] ?? suggest(x, cellSide)])
    ) as Record<string, Match>;
    const missing =
        titles.filter((x) => !isComplete(tables[x], side)).length +
        labels.filter((x) => !isComplete(cells[x], cellSide)).length;

    const periodsValid = periods.length > 0 && periods.every(isPeriodValid);
    const classes: PlannedClass[] =
        sheet && periodsValid ? planClasses({ ...sheet, periods }, side, tables, cells) : [];
    const nameOf = (id: string) =>
        teacherOptions.find((o) => o.value === id)?.label ??
        batches.find((o) => o.value === id)?.label ??
        id;

    const load = async (file: File) => {
        setFileName(file.name);
        setReadError(false);
        try {
            const found = await readWorkbook(await file.arrayBuffer());
            setSheets(found);
            setSheetIndex(0);
            setPeriods(found[0]?.periods ?? []);
            setTableIs(null);
            setTableEdits({});
            setCellEdits({});
        } catch {
            setSheets(null);
            setReadError(true);
        }
    };
    const dropzone = useDropzone({
        multiple: false,
        accept: {
            'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet': ['.xlsx'],
            'application/vnd.ms-excel': ['.xls'],
            'text/csv': ['.csv'],
        },
        onDrop: ([file]) => file && void load(file),
    });

    const changeSide = (next: TableIs) => {
        setTableIs(next);
        setTableEdits({});
        setCellEdits({});
    };

    return (
        <div className="flex max-w-6xl flex-col gap-5">
            <PageHeader title={title} description={t('intro')} />

            <Step title={t('file.title')}>
                <div
                    {...dropzone.getRootProps()}
                    className="flex cursor-pointer flex-col items-center gap-2 rounded-lg border border-dashed border-neutral-300 bg-neutral-50 p-6 text-center hover:border-primary-300"
                >
                    <input {...dropzone.getInputProps()} aria-label={t('file.drop')} />
                    <FileXls size={32} className="text-primary-500" />
                    <span className="text-body font-semibold text-neutral-700">
                        {fileName || t('file.drop')}
                    </span>
                    <span className="text-caption text-neutral-500">
                        {fileName ? t('file.change') : t('file.types')}
                    </span>
                </div>
                {readError && <Problem text={t('file.failed')} />}
                {sheets && !sheets.length && <Problem text={t('file.none')} />}
                {sheets && sheets.length > 1 && (
                    <SearchableSelect
                        options={sheets.map((s, i) => ({ value: String(i), label: s.sheet }))}
                        value={String(sheetIndex)}
                        onChange={(v) => {
                            setSheetIndex(Number(v));
                            setPeriods(sheets[Number(v)]?.periods ?? []);
                            setTableEdits({});
                            setCellEdits({});
                        }}
                        placeholder={t('file.sheet')}
                        className="w-full sm:w-72"
                    />
                )}
                {sheet && (
                    <p className="flex items-center gap-2 text-body text-success-600">
                        <CheckCircle />
                        {t('file.found', {
                            tables: sheet.tables.length,
                            periods: sheet.periods.length,
                            sheet: sheet.sheet,
                        })}
                    </p>
                )}
            </Step>

            {sheet && (
                <>
                    <Step title={t('tableIs.title')}>
                        <Tabs value={side} onValueChange={(v) => changeSide(v as TableIs)}>
                            <TabsList>
                                <TabsTrigger value="TEACHER">{t('tableIs.TEACHER')}</TabsTrigger>
                                <TabsTrigger value="BATCH">{t('tableIs.BATCH')}</TabsTrigger>
                            </TabsList>
                        </Tabs>
                        <p className="text-caption text-neutral-500">{t(`tableIs.hint_${side}`)}</p>
                    </Step>

                    <Step title={t('periods.title')} hint={t('periods.hint')}>
                        <div className="flex flex-col gap-2">
                            {periods.map((p, i) => (
                                <div key={p.label} className="flex flex-wrap items-end gap-3">
                                    <span className="w-full pb-2 text-body text-neutral-700 sm:w-40">
                                        {p.label}
                                    </span>
                                    {(['start', 'end'] as const).map((field) => (
                                        <MyInput
                                            key={field}
                                            inputType="time"
                                            label={t(`periods.${field}`)}
                                            input={p[field]}
                                            onChangeFunction={(e) =>
                                                setPeriods(
                                                    periods.map((x, j) =>
                                                        j === i
                                                            ? { ...x, [field]: e.target.value }
                                                            : x
                                                    )
                                                )
                                            }
                                            className="w-32 sm:w-32"
                                        />
                                    ))}
                                </div>
                            ))}
                        </div>
                        {!periodsValid && <Problem text={t('periods.invalid')} />}
                    </Step>

                    <Step title={t('names.title')} hint={t('names.hint')}>
                        <NameList
                            heading={t('names.tables')}
                            names={titles}
                            as={side}
                            matches={tables}
                            onChange={(name, m) => setTableEdits({ ...tableEdits, [name]: m })}
                            teacherOptions={teacherOptions}
                            batchOptions={batches}
                        />
                        <NameList
                            heading={t('names.cells')}
                            names={labels}
                            as={cellSide}
                            matches={cells}
                            onChange={(name, m) => setCellEdits({ ...cellEdits, [name]: m })}
                            teacherOptions={teacherOptions}
                            batchOptions={batches}
                            countOf={countOf}
                        />
                        {missing > 0 && <Problem text={t('names.missing', { count: missing })} />}
                    </Step>

                    <PublishClasses
                        key={`${fileName}|${sheetIndex}`}
                        classes={classes}
                        nameOf={nameOf}
                        disabled={missing > 0}
                    />
                </>
            )}
        </div>
    );
}

interface NameListProps {
    heading: string;
    names: string[];
    as: TableIs;
    matches: Record<string, Match>;
    onChange: (name: string, match: Match) => void;
    teacherOptions: { value: string; label: string }[];
    batchOptions: { value: string; label: string }[];
    countOf?: (name: string) => number;
}

function NameList({
    heading,
    names,
    as,
    matches,
    onChange,
    teacherOptions,
    batchOptions,
    countOf,
}: NameListProps) {
    const { t } = useTranslation('timetableUpload');
    return (
        <div className="flex flex-col gap-2">
            <h3 className="text-body font-semibold text-neutral-900">{heading}</h3>
            {names.map((name) => {
                const m = matches[name] ?? {};
                return (
                    <div
                        key={name}
                        className="flex flex-wrap items-center gap-3 border-b border-neutral-100 pb-2 last:border-0"
                    >
                        <span className="min-w-48 flex-1 text-body text-neutral-700">
                            {name}
                            {countOf && (
                                <span className="block text-caption text-neutral-500">
                                    {t('names.times', { count: countOf(name) })}
                                </span>
                            )}
                        </span>
                        {!m.skip &&
                            (as === 'TEACHER' ? (
                                <>
                                    <SearchableSelect
                                        options={teacherOptions}
                                        value={m.teacherId ?? ''}
                                        onChange={(teacherId) =>
                                            onChange(name, { ...m, teacherId })
                                        }
                                        placeholder={t('names.pickTeacher')}
                                        className="w-full sm:w-60"
                                    />
                                    <MyInput
                                        inputType="text"
                                        input={m.subject ?? ''}
                                        inputPlaceholder={t('names.subjectPlaceholder')}
                                        onChangeFunction={(e) =>
                                            onChange(name, { ...m, subject: e.target.value })
                                        }
                                        className="w-full sm:w-44"
                                    />
                                </>
                            ) : (
                                <MultiSelect
                                    options={batchOptions}
                                    selected={m.batchIds ?? []}
                                    onChange={(batchIds) => onChange(name, { ...m, batchIds })}
                                    placeholder={t('names.pickBatches')}
                                    className="w-full sm:w-80"
                                />
                            ))}
                        <label className="flex items-center gap-2 text-caption text-neutral-600">
                            <Checkbox
                                checked={!!m.skip}
                                onCheckedChange={(v) => onChange(name, { ...m, skip: v === true })}
                            />
                            {t('names.skip')}
                        </label>
                    </div>
                );
            })}
        </div>
    );
}
