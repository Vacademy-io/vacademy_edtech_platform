import { useMemo, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { CheckCircle, FileXls, Warning } from '@phosphor-icons/react';
import { useDropzone } from 'react-dropzone';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { MultiSelect } from '@/components/design-system/multi-select';
import { SearchableSelect } from '@/components/design-system/searchable-select';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Card } from '@/components/ui/card';
import { Checkbox } from '@/components/ui/checkbox';
import {
    Table,
    TableBody,
    TableCell,
    TableHead,
    TableHeader,
    TableRow,
} from '@/components/ui/table';
import { Tabs, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { BASE_URL_LEARNER_DASHBOARD } from '@/constants/urls';
import { useLiveSessionSettings } from '@/hooks/useLiveSessionSettings';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { fetchEligibleOrgUsers } from '@/routes/manage-institute/teams/-services/institute-users-service';
import {
    checkNewClassClashes,
    classHolidaysKey,
    getClassHolidays,
    type Clash,
} from '@/services/class-timetable';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { batchOptions } from '../../calendar/calendar-utils';
import {
    createLiveSessionsChunked,
    type BulkLiveSessionResponse,
} from '../../../schedule/-services/utils';
import { RoomSelect } from '../RoomSelect';
import { dayKey, shortDate } from '../timetable-utils';
import {
    clashesInPlan,
    datesOf,
    guess,
    isComplete,
    isPeriodValid,
    looksLikeNoClass,
    planClasses,
    toRequest,
    type Match,
    type PlannedClass,
    type TableIs,
} from './plan-classes';
import { readWorkbook, type Period, type SheetTimetable } from './read-timetable';

const MAX_DAYS = 400;

/** Turns a weekly timetable sheet into weekly in-person classes. */
export function TimetableUpload() {
    const { t } = useTranslation('timetableUpload');
    const queryClient = useQueryClient();
    const instituteId = getCurrentInstituteId() ?? '';
    const { settings } = useLiveSessionSettings();
    const details = useInstituteDetailsStore((s) => s.instituteDetails);

    const [fileName, setFileName] = useState('');
    const [sheets, setSheets] = useState<SheetTimetable[] | null>(null);
    const [readError, setReadError] = useState(false);
    const [sheetIndex, setSheetIndex] = useState(0);
    const [periods, setPeriods] = useState<Period[]>([]);
    const [tableIs, setTableIs] = useState<TableIs | null>(null);
    const [tableEdits, setTableEdits] = useState<Record<string, Match>>({});
    const [cellEdits, setCellEdits] = useState<Record<string, Match>>({});
    const [from, setFrom] = useState(() => dayKey(new Date()));
    const [to, setTo] = useState('');
    const [skipHolidays, setSkipHolidays] = useState(true);
    const [rooms, setRooms] = useState<Record<string, string>>({});
    const [saved, setSaved] = useState<Record<string, Clash[]> | null>(null);
    const [blocked, setBlocked] = useState(false);
    const [reason, setReason] = useState('');
    const [progress, setProgress] = useState<[number, number] | null>(null);
    const [result, setResult] = useState<BulkLiveSessionResponse | null>(null);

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

    const datesValid =
        !!from && !!to && from <= to && dayKey(new Date(Date.parse(from) + MAX_DAYS * 864e5)) >= to;
    const holidays = useQuery({
        queryKey: classHolidaysKey(instituteId, from, to),
        queryFn: () => getClassHolidays({ instituteId, from, to }),
        enabled: !!instituteId && datesValid,
    });
    const holidayDates = new Set(skipHolidays ? (holidays.data ?? []).map((h) => h.date) : []);

    const periodsValid = periods.length > 0 && periods.every(isPeriodValid);
    const classes: PlannedClass[] =
        sheet && periodsValid ? planClasses({ ...sheet, periods }, side, tables, cells) : [];
    const datesFor = (c: PlannedClass) =>
        datesValid ? datesOf(c.slots, from, to).filter((d) => !holidayDates.has(d.date)) : [];
    const totalDates = classes.reduce((sum, c) => sum + datesFor(c).length, 0);
    const inSheet = clashesInPlan(classes, rooms);
    const timeZone = settings.defaultTimeZone || Intl.DateTimeFormat().resolvedOptions().timeZone;
    const nameOf = (id: string) =>
        teacherOptions.find((o) => o.value === id)?.label ??
        batches.find((o) => o.value === id)?.label ??
        id;

    const load = async (file: File) => {
        setFileName(file.name);
        setReadError(false);
        setResult(null);
        setSaved(null);
        try {
            const found = await readWorkbook(await file.arrayBuffer());
            setSheets(found);
            setSheetIndex(0);
            setPeriods(found[0]?.periods ?? []);
            setTableIs(null);
            setTableEdits({});
            setCellEdits({});
            setRooms({});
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

    const check = useMutation({
        mutationFn: async () => {
            const found: Record<string, Clash[]> = {};
            let refused = false;
            for (const c of classes) {
                const slots = datesFor(c);
                if (!slots.length) continue;
                const res = await checkNewClassClashes({
                    instituteId,
                    timezone: timeZone,
                    slots: slots.slice(0, 1000),
                    teacherUserIds: [c.teacherId],
                    batchIds: c.batchIds,
                    venueId: rooms[c.key],
                });
                if (res.clashes.length) found[c.key] = res.clashes;
                refused = refused || res.blocked;
            }
            setBlocked(refused);
            return found;
        },
        onSuccess: setSaved,
    });
    const savedClashes = Object.values(saved ?? {}).flat();

    const create = useMutation({
        mutationFn: async () => {
            const learner = details?.learner_portal_base_url;
            const base = learner
                ? learner.startsWith('http')
                    ? learner
                    : `https://${learner}`
                : BASE_URL_LEARNER_DASHBOARD;
            const requests = classes.flatMap((c) => {
                const r = toRequest(c, {
                    instituteId,
                    from,
                    to,
                    timeZone,
                    venueId: rooms[c.key],
                    joinLink: `${base}/study-library/live-class`,
                    clashReason: reason.trim() || undefined,
                    skipHolidays,
                });
                return r ? [r] : [];
            });
            return createLiveSessionsChunked(
                requests.map((r) => r.step1),
                requests.map((r) => r.step2),
                { onProgress: (done, total) => setProgress([done, total]) }
            );
        },
        onSuccess: (res) => {
            setResult(res);
            setProgress(null);
            void queryClient.invalidateQueries({ queryKey: ['class-timetable'] });
            void queryClient.invalidateQueries({ queryKey: ['class-holidays'] });
        },
        onError: () => setProgress(null),
    });

    const changeSide = (next: TableIs) => {
        setTableIs(next);
        setTableEdits({});
        setCellEdits({});
    };

    return (
        <div className="flex max-w-6xl flex-col gap-5">
            <p className="text-body text-neutral-500">{t('intro')}</p>

            <Step title={t('file.title')}>
                <div
                    {...dropzone.getRootProps()}
                    className="flex cursor-pointer flex-col items-center gap-2 rounded-lg border border-dashed border-neutral-300 p-6 text-center hover:border-primary-300"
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

                    <Step title={t('dates.title')}>
                        <div className="flex flex-wrap gap-3">
                            <MyInput
                                inputType="date"
                                label={t('dates.from')}
                                input={from}
                                onChangeFunction={(e) => setFrom(e.target.value)}
                                className="w-44 sm:w-44"
                            />
                            <MyInput
                                inputType="date"
                                label={t('dates.to')}
                                input={to}
                                onChangeFunction={(e) => setTo(e.target.value)}
                                className="w-44 sm:w-44"
                            />
                        </div>
                        {!!to && !datesValid && <Problem text={t('dates.invalid')} />}
                        <label className="flex items-center gap-2 text-body text-neutral-700">
                            <Checkbox
                                checked={skipHolidays}
                                onCheckedChange={(v) => setSkipHolidays(v === true)}
                            />
                            {t('dates.skipHolidays')}
                        </label>
                        {datesValid && holidays.data && (
                            <p className="text-caption text-neutral-500">
                                {holidays.data.length
                                    ? t('dates.holidays', {
                                          count: holidays.data.length,
                                          names: holidays.data
                                              .map((h) => `${h.name} (${shortDate(h.date)})`)
                                              .join(', '),
                                      })
                                    : t('dates.noHolidays')}
                            </p>
                        )}
                    </Step>

                    <Step title={t('review.title')}>
                        {!classes.length || !datesValid ? (
                            <p className="text-body text-neutral-500">{t('review.empty')}</p>
                        ) : (
                            <>
                                <div className="overflow-x-auto rounded-lg border border-neutral-200">
                                    <Table>
                                        <TableHeader>
                                            <TableRow>
                                                {(
                                                    [
                                                        'class',
                                                        'teacher',
                                                        'batches',
                                                        'week',
                                                        'dates',
                                                        'room',
                                                    ] as const
                                                ).map((c) => (
                                                    <TableHead key={c}>
                                                        {t(`review.${c}`)}
                                                    </TableHead>
                                                ))}
                                            </TableRow>
                                        </TableHeader>
                                        <TableBody>
                                            {classes.map((c) => (
                                                <TableRow key={c.key} className="align-top">
                                                    <TableCell className="font-semibold">
                                                        {c.title}
                                                    </TableCell>
                                                    <TableCell>{nameOf(c.teacherId)}</TableCell>
                                                    <TableCell>
                                                        {c.batchIds.map(nameOf).join(', ')}
                                                    </TableCell>
                                                    <TableCell className="whitespace-nowrap">
                                                        {c.slots.map((s) => (
                                                            <span
                                                                key={s.day + s.start}
                                                                className="block"
                                                            >
                                                                {t(`day.${s.day}`)} {s.start}–
                                                                {s.end}
                                                            </span>
                                                        ))}
                                                    </TableCell>
                                                    <TableCell>{datesFor(c).length}</TableCell>
                                                    <TableCell>
                                                        <RoomSelect
                                                            value={rooms[c.key] ?? ''}
                                                            clearLabel={t('review.noRoom')}
                                                            onChange={(v) => {
                                                                setRooms({ ...rooms, [c.key]: v });
                                                                setSaved(null);
                                                            }}
                                                        />
                                                    </TableCell>
                                                </TableRow>
                                            ))}
                                        </TableBody>
                                    </Table>
                                </div>

                                {inSheet.length > 0 && (
                                    <Problem
                                        text={t('review.inSheet')}
                                        lines={inSheet.map((x) =>
                                            t('review.clashLine', {
                                                kind: t(`review.kind.${x.kind}`),
                                                day: t(`day.${x.day}`),
                                                time: x.start,
                                                first: x.titles[0],
                                                second: x.titles[1],
                                            })
                                        )}
                                    />
                                )}

                                <div className="flex flex-wrap items-center gap-3">
                                    <MyButton
                                        type="button"
                                        buttonType="secondary"
                                        disable={check.isPending || missing > 0}
                                        onClick={() => check.mutate()}
                                    >
                                        {check.isPending ? t('review.checking') : t('review.check')}
                                    </MyButton>
                                    {saved && !savedClashes.length && (
                                        <span className="flex items-center gap-1 text-body text-success-600">
                                            <CheckCircle /> {t('review.noClashes')}
                                        </span>
                                    )}
                                </div>
                                {savedClashes.length > 0 && (
                                    <Problem
                                        text={t('review.clashes', { count: savedClashes.length })}
                                        lines={savedClashes.slice(0, 20).map((x) =>
                                            t('review.savedClash', {
                                                name: x.resource.name,
                                                date: shortDate(x.date),
                                                time: x.startTime,
                                                other: x.otherTitle,
                                            })
                                        )}
                                    />
                                )}
                                {blocked && savedClashes.length > 0 && (
                                    <Problem text={t('review.blocked')} />
                                )}
                                {blocked && savedClashes.length > 0 && (
                                    <MyInput
                                        inputType="text"
                                        label={t('review.reason')}
                                        input={reason}
                                        onChangeFunction={(e) => setReason(e.target.value)}
                                        className="w-full sm:w-96"
                                    />
                                )}
                                <p className="text-caption text-neutral-500">
                                    {t('review.noMessages')}
                                </p>

                                {result ? (
                                    <Result result={result} />
                                ) : (
                                    <div>
                                        <MyButton
                                            type="button"
                                            disable={create.isPending || missing > 0 || !totalDates}
                                            onClick={() => create.mutate()}
                                        >
                                            {progress
                                                ? t('review.creating', {
                                                      done: progress[0],
                                                      total: progress[1],
                                                  })
                                                : t('review.create', {
                                                      count: classes.length,
                                                      dates: totalDates,
                                                  })}
                                        </MyButton>
                                    </div>
                                )}
                            </>
                        )}
                    </Step>
                </>
            )}
        </div>
    );
}

function Step({
    title,
    hint,
    children,
}: {
    title: string;
    hint?: string;
    children: React.ReactNode;
}) {
    return (
        <Card className="flex flex-col gap-3 border-neutral-200 p-5 shadow-none">
            <div>
                <h2 className="text-subtitle font-semibold text-neutral-700">{title}</h2>
                {hint && <p className="text-caption text-neutral-500">{hint}</p>}
            </div>
            {children}
        </Card>
    );
}

function Problem({ text, lines }: { text: string; lines?: string[] }) {
    return (
        <Alert className="border-warning-200 bg-warning-50">
            <Warning className="text-warning-600" />
            <AlertDescription className="text-neutral-700">
                {text}
                {lines?.map((line) => (
                    <span key={line} className="block text-caption">
                        {line}
                    </span>
                ))}
            </AlertDescription>
        </Alert>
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
            <h3 className="text-body font-semibold text-neutral-600">{heading}</h3>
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

function Result({ result }: { result: BulkLiveSessionResponse }) {
    const { t } = useTranslation('timetableUpload');
    const failed = result.results.filter((r) => !r.success);
    return (
        <div className="flex flex-col gap-2">
            {result.total_created > 0 && (
                <p className="flex items-center gap-2 text-body text-success-600">
                    <CheckCircle /> {t('review.created', { count: result.total_created })}
                </p>
            )}
            {failed.length > 0 && (
                <Problem
                    text={t('review.failed', { count: failed.length })}
                    lines={failed.map((r) => `${r.title ?? ''}: ${r.error ?? ''}`)}
                />
            )}
            <Link to="/study-library/live-session/timetable">
                <MyButton type="button" buttonType="secondary">
                    {t('review.open')}
                </MyButton>
            </Link>
        </div>
    );
}
