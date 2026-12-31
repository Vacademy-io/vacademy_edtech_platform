import { Fragment, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { CaretDown, CaretLeft, CaretRight, DownloadSimple, Info } from '@phosphor-icons/react';
import Papa from 'papaparse';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { SearchableSelect } from '@/components/design-system/searchable-select';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Skeleton } from '@/components/ui/skeleton';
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
import { cn } from '@/lib/utils';
import { apiMessage } from '@/services/class-timetable';
import {
    TEACHER_REPORT_KEY,
    getTeacherReport,
    type TeachingRecord,
} from '@/services/teacher-report';
import { TeacherClassesTable } from './TeacherClassesTable';
import { TeachingTimeDialog } from './TeachingTimeDialog';
import {
    RANGES,
    csvRows,
    moveRange,
    rangeLabel,
    rangeOf,
    type Range,
} from './teacher-report-utils';
import { PageHeader } from '@/components/design-system/page-header';

/** Hours, arrivals and cover per teacher, opening to the classes behind each number. */
export function TeacherReport({ title }: { title: string }) {
    const { t } = useTranslation('teacherReport');
    const instituteId = getCurrentInstituteId() ?? '';
    const [range, setRange] = useState<Range>('week');
    const [anchor, setAnchor] = useState(() => new Date());
    const [teacherId, setTeacherId] = useState('');
    const [open, setOpen] = useState('');
    const [editing, setEditing] = useState<TeachingRecord | null>(null);

    const dates = rangeOf(range, anchor);
    const query = { instituteId, ...dates };
    const report = useQuery({
        queryKey: [TEACHER_REPORT_KEY, query],
        queryFn: () => getTeacherReport(query),
        enabled: !!instituteId,
    });
    const everyone = report.data?.teachers ?? [];
    const only = everyone.some((s) => s.teacher.id === teacherId) ? teacherId : '';
    const teachers = everyone.filter((s) => !only || s.teacher.id === only);
    const records = (report.data?.records ?? []).filter((r) => !only || r.teacher.id === only);
    const pending = records.filter((r) => r.reportPending).length;

    const length = (minutes: number) =>
        minutes < 60
            ? t('minutes', { minutes })
            : t('hours', { hours: Math.floor(minutes / 60), minutes: minutes % 60 });

    const download = () => {
        const csv = Papa.unparse(csvRows(records, (key) => t(key)));
        const url = URL.createObjectURL(new Blob(['﻿', csv], { type: 'text/csv;charset=utf-8' }));
        const link = document.createElement('a');
        link.href = url;
        link.download = `teacher-report_${dates.from}_${dates.to}.csv`;
        link.click();
        URL.revokeObjectURL(url);
    };

    return (
        <div className="flex flex-col gap-5">
            <PageHeader title={title} description={t('intro')} />
            <div className="flex flex-wrap items-center justify-between gap-3">
                <div className="flex flex-wrap items-center gap-3">
                    <Tabs value={range} onValueChange={(next) => setRange(next as Range)}>
                        <TabsList>
                            {RANGES.map((r) => (
                                <TabsTrigger key={r} value={r}>
                                    {t(`range.${r}`)}
                                </TabsTrigger>
                            ))}
                        </TabsList>
                    </Tabs>
                    <div className="flex items-center gap-2">
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            layoutVariant="icon"
                            aria-label={t('range.previous')}
                            onClick={() => setAnchor(moveRange(range, anchor, -1))}
                        >
                            <CaretLeft />
                        </MyButton>
                        <span className="min-w-32 text-center text-body text-neutral-700">
                            {rangeLabel(dates)}
                        </span>
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            layoutVariant="icon"
                            aria-label={t('range.next')}
                            onClick={() => setAnchor(moveRange(range, anchor, 1))}
                        >
                            <CaretRight />
                        </MyButton>
                    </div>
                </div>
                <div className="flex flex-wrap items-center gap-3">
                    {everyone.length > 1 && (
                        <SearchableSelect
                            options={[
                                { value: '', label: t('allTeachers') },
                                ...everyone.map((s) => ({
                                    value: s.teacher.id,
                                    label: s.teacher.name || t('noName'),
                                })),
                            ]}
                            value={only}
                            onChange={setTeacherId}
                            placeholder={t('allTeachers')}
                            className="w-full sm:w-60"
                        />
                    )}
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        disable={!records.length}
                        onClick={download}
                    >
                        <DownloadSimple /> {t('download')}
                    </MyButton>
                </div>
            </div>

            {pending > 0 && (
                <Alert>
                    <Info />
                    <AlertDescription>{t('pending', { count: pending })}</AlertDescription>
                </Alert>
            )}

            {report.isLoading ? (
                <Skeleton className="h-96 rounded-lg" />
            ) : report.isError || !teachers.length ? (
                <p className="px-4 py-8 text-center text-body text-neutral-600">
                    {report.isError ? apiMessage(report.error) ?? t('loadFailed') : t('empty')}
                </p>
            ) : (
                <div className="overflow-x-auto rounded-xl border border-neutral-200">
                    <Table>
                        <TableHeader>
                            <TableRow>
                                {(
                                    [
                                        'teacher',
                                        'classes',
                                        'taught',
                                        'noRecord',
                                        'scheduledHours',
                                        'taughtHours',
                                        'onTime',
                                        'cover',
                                    ] as const
                                ).map((column) => (
                                    <TableHead key={column} className="whitespace-nowrap">
                                        {t(`column.${column}`)}
                                    </TableHead>
                                ))}
                            </TableRow>
                        </TableHeader>
                        <TableBody>
                            {teachers.map((s) => {
                                const id = s.teacher.id;
                                const name = s.teacher.name || t('noName');
                                const expanded = open === id || only === id;
                                return (
                                    <Fragment key={id}>
                                        <TableRow>
                                            <TableCell>
                                                <button
                                                    type="button"
                                                    aria-expanded={expanded}
                                                    aria-label={t('showClasses', { name })}
                                                    onClick={() => setOpen(open === id ? '' : id)}
                                                    className="flex items-center gap-2 text-start text-body font-semibold text-neutral-700 hover:text-primary-500"
                                                >
                                                    <CaretDown
                                                        className={cn(
                                                            'shrink-0',
                                                            !expanded && '-rotate-90 rtl:rotate-90'
                                                        )}
                                                    />
                                                    {name}
                                                </button>
                                            </TableCell>
                                            <TableCell>{s.classes}</TableCell>
                                            <TableCell>{s.taught}</TableCell>
                                            <TableCell
                                                title={t('noRecordHint')}
                                                className={cn(s.noRecord > 0 && 'text-warning-600')}
                                            >
                                                {s.noRecord}
                                            </TableCell>
                                            <TableCell className="whitespace-nowrap">
                                                {length(s.scheduledMinutes)}
                                            </TableCell>
                                            <TableCell className="whitespace-nowrap font-semibold">
                                                {length(s.taughtMinutes)}
                                            </TableCell>
                                            <TableCell className="whitespace-nowrap">
                                                {s.arrivalsMeasured
                                                    ? t('onTimeOf', {
                                                          onTime: s.onTime,
                                                          measured: s.arrivalsMeasured,
                                                      })
                                                    : t('notMeasured')}
                                            </TableCell>
                                            <TableCell className="whitespace-nowrap">
                                                {s.coveredForOthers || s.coveredByOthers
                                                    ? t('covered', {
                                                          forOthers: s.coveredForOthers,
                                                          byOthers: s.coveredByOthers,
                                                      })
                                                    : '–'}
                                            </TableCell>
                                        </TableRow>
                                        {expanded && (
                                            <TableRow className="bg-neutral-50 hover:bg-neutral-50">
                                                <TableCell colSpan={8} className="p-3">
                                                    <TeacherClassesTable
                                                        records={records.filter(
                                                            (r) => r.teacher.id === id
                                                        )}
                                                        graceMinutes={
                                                            report.data?.graceMinutes ?? 0
                                                        }
                                                        onCorrect={
                                                            report.data?.canCorrect
                                                                ? setEditing
                                                                : undefined
                                                        }
                                                    />
                                                </TableCell>
                                            </TableRow>
                                        )}
                                    </Fragment>
                                );
                            })}
                        </TableBody>
                    </Table>
                </div>
            )}
            {!!teachers.length && (
                <p className="text-caption text-neutral-500">
                    {t('onTimeHint', { minutes: report.data?.graceMinutes })}
                </p>
            )}
            {editing && (
                <TeachingTimeDialog
                    key={`${editing.scheduleId}-${editing.teacher.id}`}
                    record={editing}
                    onClose={() => setEditing(null)}
                />
            )}
        </div>
    );
}
