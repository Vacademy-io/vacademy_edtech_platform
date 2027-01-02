import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { addWeeks } from 'date-fns';
import { Link } from '@tanstack/react-router';
import {
    CaretLeft,
    CaretRight,
    CheckCircle,
    MapPin,
    UploadSimple,
    UserSwitch,
} from '@phosphor-icons/react';
import { AiMark } from '@/components/design-system/ai-mark';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { SearchableSelect } from '@/components/design-system/searchable-select';
import { Skeleton } from '@/components/ui/skeleton';
import { Tabs, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { cn } from '@/lib/utils';
import { fetchEligibleOrgUsers } from '@/routes/manage-institute/teams/-services/institute-users-service';
import {
    apiMessage,
    classHolidaysKey,
    getClassHolidays,
    getTimetable,
    type TimetableClass,
} from '@/services/class-timetable';
import { isUserAdmin } from '@/utils/userDetails';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { batchOptions } from '../calendar/calendar-utils';
import { ClassDateSheet } from './ClassDateSheet';
import { HolidayBanner } from './HolidayBanner';
import { RoomSelect } from './RoomSelect';
import {
    dayKey,
    groupByDay,
    longDate,
    placeLabel,
    shortDate,
    timeRange,
    weekDays,
} from './timetable-utils';
import { PageHeader } from '@/components/design-system/page-header';

const VIEWS = ['mine', 'teacher', 'room', 'batch'] as const;
type View = (typeof VIEWS)[number];
const PARAM = { teacher: 'teacherUserId', room: 'venueId', batch: 'batchId' } as const;

/** One week of classes: the viewer's own, or those of a teacher, room or batch. */
export function ClassTimetable({ title }: { title: string }) {
    const { t } = useTranslation('classTimetable');
    const instituteId = getCurrentInstituteId() ?? '';
    const [anchor, setAnchor] = useState(() => new Date());
    const [view, setView] = useState<View>('mine');
    const [picked, setPicked] = useState('');
    const [open, setOpen] = useState<TimetableClass | null>(null);
    const batches = useInstituteDetailsStore((s) => s.instituteDetails?.batches_for_sessions);

    const staff = useQuery({
        queryKey: ['class-timetable-staff', instituteId],
        queryFn: () => fetchEligibleOrgUsers(instituteId),
        enabled: view === 'teacher' && !!instituteId,
        staleTime: 5 * 60 * 1000,
    });

    const days = weekDays(anchor);
    const query = {
        instituteId,
        from: days[0] ?? '',
        to: days[6] ?? '',
        ...(view === 'mine' ? {} : { [PARAM[view]]: picked }),
    };
    const timetable = useQuery({
        queryKey: ['class-timetable', query],
        queryFn: () => getTimetable(query),
        enabled: !!instituteId && (view === 'mine' || !!picked),
    });
    const byDay = groupByDay(timetable.data ?? []);
    const today = dayKey(new Date());
    const isAdmin = isUserAdmin();
    const holidays = useQuery({
        queryKey: classHolidaysKey(instituteId, query.from, query.to),
        queryFn: () => getClassHolidays({ instituteId, from: query.from, to: query.to }),
        enabled: !!instituteId,
        staleTime: 5 * 60 * 1000,
    });
    const holidayOn = new Map((holidays.data ?? []).map((h) => [h.date, h]));

    return (
        <div className="flex flex-col gap-5">
            <PageHeader title={title} />
            <div className="flex flex-wrap items-center justify-between gap-3">
                <Tabs
                    value={view}
                    onValueChange={(next) => {
                        setView(next as View);
                        setPicked('');
                    }}
                >
                    <TabsList>
                        {VIEWS.map((v) => (
                            <TabsTrigger key={v} value={v}>
                                {t(`view.${v}`)}
                            </TabsTrigger>
                        ))}
                    </TabsList>
                </Tabs>
                <div className="flex items-center gap-2">
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        layoutVariant="icon"
                        aria-label={t('week.previous')}
                        onClick={() => setAnchor(addWeeks(anchor, -1))}
                    >
                        <CaretLeft />
                    </MyButton>
                    <span className="min-w-32 text-center text-body text-neutral-700">
                        {shortDate(query.from)} – {shortDate(query.to)}
                    </span>
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        layoutVariant="icon"
                        aria-label={t('week.next')}
                        onClick={() => setAnchor(addWeeks(anchor, 1))}
                    >
                        <CaretRight />
                    </MyButton>
                    <MyButton
                        type="button"
                        buttonType="text"
                        disable={days.includes(today)}
                        onClick={() => setAnchor(new Date())}
                    >
                        {t('week.today')}
                    </MyButton>
                    {isAdmin && (
                        <Link to="/study-library/live-session/timetable/upload">
                            <MyButton type="button" buttonType="secondary">
                                <UploadSimple /> {t('upload.open')}
                            </MyButton>
                        </Link>
                    )}
                    {isAdmin && (
                        <Link to="/study-library/live-session/timetable/planner">
                            <MyButton type="button" buttonType="secondary">
                                <AiMark /> {t('planner.open')}
                            </MyButton>
                        </Link>
                    )}
                </div>
            </div>

            {view === 'teacher' && (
                <SearchableSelect
                    options={(staff.data ?? []).map((u) => ({
                        value: u.id,
                        label: u.full_name || u.email || u.id,
                    }))}
                    value={picked}
                    onChange={setPicked}
                    disabled={staff.isLoading}
                    placeholder={t('view.pickTeacher')}
                    className="w-full sm:w-72"
                />
            )}
            {view === 'room' && <RoomSelect value={picked} onChange={setPicked} />}
            {view === 'batch' && (
                <SearchableSelect
                    options={batchOptions(batches ?? [], '')}
                    value={picked}
                    onChange={setPicked}
                    placeholder={t('view.pickBatch')}
                    className="w-full sm:w-72"
                />
            )}

            {view !== 'mine' && !picked ? (
                <Message text={t(`view.choose.${view}`)} />
            ) : timetable.isLoading ? (
                <Skeleton className="h-96 rounded-lg" />
            ) : timetable.isError ? (
                <Message text={apiMessage(timetable.error) ?? t('week.loadFailed')} />
            ) : !timetable.data?.length && !holidayOn.size ? (
                <Message text={t('week.empty')} />
            ) : (
                <div className="grid gap-3 md:grid-cols-2 lg:grid-cols-7">
                    {days.map((day) => (
                        <section
                            key={day}
                            aria-label={longDate(day)}
                            className={cn(
                                'flex flex-col gap-2 rounded-lg border p-2',
                                day === today
                                    ? 'border-primary-400 bg-card'
                                    : 'border-neutral-200 bg-white',
                                !byDay.has(day) && !holidayOn.has(day) && 'hidden lg:flex'
                            )}
                        >
                            <h2 className="px-1 text-caption font-semibold text-neutral-600">
                                {new Date(`${day}T00:00`).toLocaleDateString(undefined, {
                                    weekday: 'short',
                                })}{' '}
                                {shortDate(day)}
                            </h2>
                            {holidayOn.has(day) && (
                                <HolidayBanner
                                    holiday={holidayOn.get(day)!}
                                    instituteId={instituteId}
                                    canCancel={isAdmin}
                                    upcoming={day >= today}
                                />
                            )}
                            {(byDay.get(day) ?? []).map((c) => (
                                <ClassCard key={c.scheduleId} item={c} onOpen={() => setOpen(c)} />
                            ))}
                        </section>
                    ))}
                </div>
            )}

            <ClassDateSheet item={open} onClose={() => setOpen(null)} onChanged={setOpen} />
        </div>
    );
}

function Message({ text }: { text: string }) {
    return <p className="px-4 py-8 text-center text-body text-neutral-600">{text}</p>;
}

function ClassCard({ item, onOpen }: { item: TimetableClass; onOpen: () => void }) {
    const { t } = useTranslation('classTimetable');
    return (
        <button
            type="button"
            onClick={onOpen}
            className="flex flex-col gap-1 rounded-md border border-neutral-200 bg-white p-2 text-start hover:border-primary-300 focus-visible:outline focus-visible:outline-primary-500"
        >
            <span className="text-caption text-neutral-500">{timeRange(item)}</span>
            <span className="text-body font-semibold text-neutral-700">{item.title}</span>
            <span className="text-caption text-neutral-500">
                {item.batches.map((b) => b.name ?? '').join(', ')}
            </span>
            <span className="text-caption text-neutral-500">
                {item.teachers.map((x) => x.name ?? '').join(', ')}
            </span>
            <span className="flex items-center gap-1 text-caption text-neutral-600">
                {item.deliveryMode !== 'ONLINE' && <MapPin />}
                {placeLabel(item) || t(`mode.${item.deliveryMode}`)}
                {item.deliveryMode === 'BOTH' && placeLabel(item) && `, ${t('mode.ONLINE')}`}
            </span>
            {item.substituted && (
                <span className="flex items-center gap-1 text-caption text-warning-600">
                    <UserSwitch /> {t('detail.substitute')}
                </span>
            )}
            {item.rollCallTaken && (
                <span className="flex items-center gap-1 text-caption text-success-600">
                    <CheckCircle /> {t('rollCall.taken')}
                </span>
            )}
        </button>
    );
}
