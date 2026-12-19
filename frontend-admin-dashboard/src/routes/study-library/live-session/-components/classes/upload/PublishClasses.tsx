import { useEffect, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { CheckCircle, Warning } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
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
import { BASE_URL_LEARNER_DASHBOARD } from '@/constants/urls';
import { useLiveSessionSettings } from '@/hooks/useLiveSessionSettings';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import {
    checkNewClassClashes,
    classHolidaysKey,
    getClassHolidays,
    type Clash,
} from '@/services/class-timetable';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import {
    createLiveSessionsChunked,
    type BulkLiveSessionResponse,
} from '../../../schedule/-services/utils';
import { RoomSelect } from '../RoomSelect';
import { dayKey, shortDate } from '../timetable-utils';
import { clashesInPlan, datesOf, toRequest, type PlannedClass } from './plan-classes';

const MAX_DAYS = 400;

interface PublishClassesProps {
    classes: PlannedClass[];
    nameOf: (id: string) => string;
    /** Something above still needs an answer: nothing can be checked or created. */
    disabled?: boolean;
    /** Rooms to start with, by class key. */
    defaultRooms?: Record<string, string>;
    onCreated?: (result: BulkLiveSessionResponse) => void;
    /** Step titles when the steps are numbered differently from the upload page. */
    titles?: { dates: string; review: string };
    /** Shown at the top of the review step. */
    notice?: React.ReactNode;
}

/**
 * The last two steps of turning a weekly plan into classes: the dates, then a review with rooms, a check against
 * saved classes and Create. Used by the timetable upload and the planner.
 */
export function PublishClasses({
    classes,
    nameOf,
    disabled = false,
    defaultRooms,
    onCreated,
    titles,
    notice,
}: PublishClassesProps) {
    const { t } = useTranslation('timetableUpload');
    const queryClient = useQueryClient();
    const instituteId = getCurrentInstituteId() ?? '';
    const { settings } = useLiveSessionSettings();
    const details = useInstituteDetailsStore((s) => s.instituteDetails);

    const [from, setFrom] = useState(() => dayKey(new Date()));
    const [to, setTo] = useState('');
    const [skipHolidays, setSkipHolidays] = useState(true);
    const [roomEdits, setRoomEdits] = useState<Record<string, string>>({});
    const [saved, setSaved] = useState<Record<string, Clash[]> | null>(null);
    const [blocked, setBlocked] = useState(false);
    const [reason, setReason] = useState('');
    const [progress, setProgress] = useState<[number, number] | null>(null);
    const [result, setResult] = useState<BulkLiveSessionResponse | null>(null);

    // A different set of classes needs a fresh check.
    const signature = classes.map((c) => `${c.key}:${c.slots.length}`).join(',');
    useEffect(() => {
        setSaved(null);
        setResult(null);
    }, [signature]);

    const rooms: Record<string, string> = { ...defaultRooms, ...roomEdits };
    const datesValid =
        !!from && !!to && from <= to && dayKey(new Date(Date.parse(from) + MAX_DAYS * 864e5)) >= to;
    const holidays = useQuery({
        queryKey: classHolidaysKey(instituteId, from, to),
        queryFn: () => getClassHolidays({ instituteId, from, to }),
        enabled: !!instituteId && datesValid,
    });
    const holidayDates = new Set(skipHolidays ? (holidays.data ?? []).map((h) => h.date) : []);
    const datesFor = (c: PlannedClass) =>
        datesValid ? datesOf(c.slots, from, to).filter((d) => !holidayDates.has(d.date)) : [];
    const totalDates = classes.reduce((sum, c) => sum + datesFor(c).length, 0);
    const inSheet = clashesInPlan(classes, rooms);
    const timeZone = settings.defaultTimeZone || Intl.DateTimeFormat().resolvedOptions().timeZone;
    const setRooms = (next: Record<string, string>) => setRoomEdits(next);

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
            onCreated?.(res);
            void queryClient.invalidateQueries({ queryKey: ['class-timetable'] });
            void queryClient.invalidateQueries({ queryKey: ['class-holidays'] });
        },
        onError: () => setProgress(null),
    });

    return (
        <>
            <Step title={titles?.dates ?? t('dates.title')}>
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

            <Step title={titles?.review ?? t('review.title')}>
                {notice}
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
                                            <TableHead key={c}>{t(`review.${c}`)}</TableHead>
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
                                                    <span key={s.day + s.start} className="block">
                                                        {t(`day.${s.day}`)} {s.start}–{s.end}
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
                                disable={check.isPending || disabled}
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
                        <p className="text-caption text-neutral-500">{t('review.noMessages')}</p>

                        {result ? (
                            <Result result={result} />
                        ) : (
                            <div>
                                <MyButton
                                    type="button"
                                    disable={create.isPending || disabled || !totalDates}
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
    );
}

export function Step({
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

export function Problem({ text, lines }: { text: string; lines?: string[] }) {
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
