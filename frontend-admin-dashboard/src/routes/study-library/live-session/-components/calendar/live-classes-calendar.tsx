import { useEffect, useMemo, useState } from 'react';
import { useNavigate } from '@tanstack/react-router';
import {
    addMonths,
    eachDayOfInterval,
    format,
    isSameMonth,
    isToday,
    subMonths,
    type Locale,
} from 'date-fns';
import { ar, enUS, es, fr, hi, kk, ru } from 'date-fns/locale';
import { useTranslation } from 'react-i18next';
import { CaretLeft, CaretRight, Chalkboard } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { SearchableSelect } from '@/components/design-system/searchable-select';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import { SettingsQuickAccessButton } from '@/components/settings/quick-access/SettingsQuickAccessButton';
import { SettingsTabs } from '@/routes/settings/-constants/terms';
import { ContentTerms, RoleTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import {
    getTerminology,
    getTerminologyPlural,
} from '@/components/common/layout-container/sidebar/utils';
import { getCurrentInstituteId, getRolesForCurrentInstitute } from '@/lib/auth/instituteUtils';
import { getUserId } from '@/utils/userDetails';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { useLiveSessionSettings } from '@/hooks/useLiveSessionSettings';
import { cn } from '@/lib/utils';
import { useSessionDetailsStore } from '../../-store/useSessionDetailsStore';
import { useLiveSessionStore } from '../../schedule/-store/sessionIdstore';
import {
    batchIdsFor,
    batchOptions,
    classStatus,
    courseOptions,
    dayKey,
    groupByDay,
    isAssignedTo,
    monthRange,
    teacherOptions,
    type CalendarClass,
} from './calendar-utils';
import { STATUS_STYLE } from './calendar-class-card';
import { CalendarDayDialog } from './calendar-day-dialog';
import { useCalendarSessions } from './useCalendarSessions';
import { useLiveCalendarStore } from './useLiveCalendarStore';

const DATE_FNS_LOCALES: Record<string, Locale> = { en: enUS, ar, es, fr, hi, kk, ru };
const MAX_CHIPS = 3;
const ALL = 'all';

/**
 * Month calendar of published live classes. Admins see every class and can narrow by
 * course and batch; a teacher sees only the classes assigned to them.
 */
export default function LiveClassesCalendar() {
    const { t, i18n } = useTranslation('studyLibraryLiveClassesCalendar');
    const locale = DATE_FNS_LOCALES[i18n.language] ?? enUS;
    const navigate = useNavigate();
    const { setNavHeading } = useNavHeadingStore();
    const { clearSessionDetails } = useSessionDetailsStore();
    const { clearSessionId } = useLiveSessionStore();
    const { instituteDetails } = useInstituteDetailsStore();
    const { settings, isLoading: settingsLoading } = useLiveSessionSettings();
    const canSchedule =
        !settingsLoading && (settings.singleScheduleEnabled || settings.bulkScheduleEnabled);

    const { month, courseId, batchId, teacher, setMonth, setCourseId, setBatchId, setTeacher } =
        useLiveCalendarStore();
    const [selectedDay, setSelectedDay] = useState<Date | null>(null);

    useEffect(() => {
        setNavHeading(getTerminologyPlural(ContentTerms.LiveSession, SystemTerms.LiveSession));
        clearSessionDetails();
        clearSessionId();
    }, [setNavHeading, clearSessionDetails, clearSessionId]);

    const roles = getRolesForCurrentInstitute();
    const isTeacher = roles.includes('TEACHER') && !roles.includes('ADMIN');

    const batches = useMemo(
        () => instituteDetails?.batches_for_sessions ?? [],
        [instituteDetails?.batches_for_sessions]
    );

    const { gridStart, gridEnd, from, to } = monthRange(month);
    const days = eachDayOfInterval({ start: gridStart, end: gridEnd });

    const { data, isLoading, isError, refetch } = useCalendarSessions({
        instituteId: getCurrentInstituteId() ?? '',
        from,
        to,
        batchIds: batchIdsFor(batches, courseId, batchId),
        teacherUserId: isTeacher ? getUserId() : undefined,
    });

    // A teacher only ever sees their own classes, so the team member filter is for others.
    const teacherId = isTeacher ? '' : teacher?.value ?? '';
    const byDay = useMemo(() => {
        const sessions = data?.sessions ?? [];
        return groupByDay(
            teacherId ? sessions.filter((s) => isAssignedTo(s, teacherId)) : sessions
        );
    }, [data, teacherId]);
    const teachers = useMemo(() => teacherOptions(data?.sessions ?? []), [data]);
    // Keep the chosen person listed in a month where nothing is assigned to them.
    const teacherChoices =
        teacher && !teachers.some((o) => o.value === teacher.value)
            ? [teacher, ...teachers]
            : teachers;
    const monthCount = days
        .filter((d) => isSameMonth(d, month))
        .reduce((sum, d) => sum + (byDay.get(dayKey(d))?.length ?? 0), 0);

    const coursesTerm = getTerminologyPlural(ContentTerms.Course, SystemTerms.Course);
    const batchesTerm = getTerminologyPlural(ContentTerms.Batch, SystemTerms.Batch);
    const teachersTerm = getTerminologyPlural(RoleTerms.Teacher, SystemTerms.Teacher);

    const renderChip = (c: CalendarClass) => {
        const heading = `${format(c.start, 'h:mm a', { locale })} ${c.item.title}`;
        return (
            <span
                key={c.item.schedule_id}
                title={[heading, c.batches.join(', '), c.teachers.join(', ')]
                    .filter(Boolean)
                    .join('\n')}
                className={cn(
                    'flex min-w-0 flex-col rounded px-1.5 py-0.5 text-caption',
                    STATUS_STYLE[classStatus(c)].chip
                )}
            >
                <span className="truncate font-medium">{heading}</span>
                {c.batches.length ? (
                    <span className="truncate text-neutral-600">{c.batches.join(', ')}</span>
                ) : null}
                {/* Its own line, so a long batch name cannot push the teacher out. */}
                {!isTeacher && c.teachers.length ? (
                    <span className="flex min-w-0 items-start gap-1 text-neutral-500">
                        <Chalkboard size={12} className="mt-1 shrink-0" />
                        <span className="min-w-0 break-words">{c.teachers.join(', ')}</span>
                    </span>
                ) : null}
            </span>
        );
    };

    return (
        <div className="rounded-lg border border-neutral-200 bg-white">
            <div className="flex flex-wrap items-center justify-between gap-3 border-b border-neutral-100 p-3 sm:px-4">
                <div className="flex items-center gap-2">
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="small"
                        layoutVariant="icon"
                        onClick={() => setMonth(subMonths(month, 1))}
                        aria-label={t('previousMonth')}
                    >
                        <CaretLeft size={16} />
                    </MyButton>
                    <h2 className="min-w-36 text-center text-subtitle font-semibold text-neutral-700">
                        {format(month, 'LLLL yyyy', { locale })}
                    </h2>
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="small"
                        layoutVariant="icon"
                        onClick={() => setMonth(addMonths(month, 1))}
                        aria-label={t('nextMonth')}
                    >
                        <CaretRight size={16} />
                    </MyButton>
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="small"
                        onClick={() => setMonth(new Date())}
                    >
                        {t('today')}
                    </MyButton>
                </div>

                <div className="flex w-full flex-wrap items-center gap-2 sm:w-auto">
                    <div className="w-full sm:w-52">
                        <SearchableSelect
                            options={[
                                { value: ALL, label: t('allOf', { items: coursesTerm }) },
                                ...courseOptions(batches),
                            ]}
                            value={courseId || ALL}
                            onChange={(v) => setCourseId(v === ALL ? '' : v)}
                        />
                    </div>
                    <div className="w-full sm:w-60">
                        <SearchableSelect
                            options={[
                                { value: ALL, label: t('allOf', { items: batchesTerm }) },
                                ...batchOptions(batches, courseId),
                            ]}
                            value={batchId || ALL}
                            onChange={(v) => setBatchId(v === ALL ? '' : v)}
                        />
                    </div>
                    {!isTeacher && (
                        <div className="w-full sm:w-52">
                            <SearchableSelect
                                options={[
                                    { value: ALL, label: t('allOf', { items: teachersTerm }) },
                                    ...teacherChoices,
                                ]}
                                value={teacherId || ALL}
                                onChange={(v) =>
                                    setTeacher(teacherChoices.find((o) => o.value === v) ?? null)
                                }
                            />
                        </div>
                    )}
                    <SettingsQuickAccessButton
                        settingsKey={SettingsTabs.LiveSession}
                        label={t('settingsButtonLabel')}
                    />
                    {canSchedule && (
                        <MyButton
                            type="button"
                            buttonType="primary"
                            onClick={() => navigate({ to: '/study-library/live-session/schedule' })}
                        >
                            {t('schedule')}
                        </MyButton>
                    )}
                </div>
            </div>

            <div className="flex flex-wrap items-center justify-between gap-2 px-4 py-2 text-caption text-neutral-500">
                <span>
                    {isLoading ? null : t('monthCount', { count: monthCount })}
                    {isTeacher ? ` · ${t('assignedOnly')}` : null}
                </span>
                <span className="flex items-center gap-3">
                    {(['live', 'upcoming', 'past'] as const).map((status) => (
                        <span key={status} className="flex items-center gap-1.5">
                            <span className={cn('size-2 rounded-full', STATUS_STYLE[status].dot)} />
                            {t(`status.${status}`)}
                        </span>
                    ))}
                </span>
            </div>

            {data?.truncated ? (
                <p className="bg-warning-50 px-4 py-2 text-caption text-warning-600">
                    {t('truncated')}
                </p>
            ) : null}

            <div className="grid grid-cols-7 border-y border-neutral-100">
                {days.slice(0, 7).map((d) => (
                    <div
                        key={d.toISOString()}
                        className="py-2 text-center text-caption font-medium uppercase text-neutral-400"
                    >
                        {format(d, 'EEE', { locale })}
                    </div>
                ))}
            </div>

            {isLoading ? (
                <div className="flex h-64 items-center justify-center">
                    <DashboardLoader />
                </div>
            ) : isError ? (
                <div className="flex h-64 flex-col items-center justify-center gap-3">
                    <p className="text-body text-danger-600">{t('error')}</p>
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="small"
                        onClick={() => void refetch()}
                    >
                        {t('retry')}
                    </MyButton>
                </div>
            ) : (
                <div className="grid grid-cols-7">
                    {days.map((day) => {
                        const classes = byDay.get(dayKey(day)) ?? [];
                        const clickable = classes.length > 0;
                        return (
                            <button
                                key={day.toISOString()}
                                type="button"
                                disabled={!clickable}
                                onClick={() => setSelectedDay(day)}
                                aria-label={t('dayAriaLabel', {
                                    count: classes.length,
                                    date: format(day, 'd MMMM yyyy', { locale }),
                                })}
                                className={cn(
                                    'flex min-h-16 min-w-0 flex-col items-stretch justify-start gap-1 border-b border-r border-neutral-100 p-1 text-left sm:min-h-32 sm:p-1.5',
                                    !isSameMonth(day, month) && 'bg-neutral-50',
                                    clickable &&
                                        'cursor-pointer transition-colors hover:bg-primary-50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-300'
                                )}
                            >
                                <span
                                    className={cn(
                                        'flex size-6 items-center justify-center self-end rounded-full text-caption',
                                        isToday(day)
                                            ? 'bg-primary-500 font-semibold text-white'
                                            : isSameMonth(day, month)
                                              ? 'text-neutral-600'
                                              : 'text-neutral-300'
                                    )}
                                >
                                    {format(day, 'd', { locale })}
                                </span>
                                {/* Phones have no room for titles: show how many instead. */}
                                {clickable ? (
                                    <span className="self-center rounded-full bg-primary-50 px-2 text-caption font-semibold text-primary-500 sm:hidden">
                                        {classes.length}
                                    </span>
                                ) : null}
                                <span className="hidden min-w-0 flex-col gap-1 sm:flex">
                                    {classes.slice(0, MAX_CHIPS).map(renderChip)}
                                    {classes.length > MAX_CHIPS ? (
                                        <span className="px-1 text-caption font-medium text-primary-500">
                                            {t('more', { count: classes.length - MAX_CHIPS })}
                                        </span>
                                    ) : null}
                                </span>
                            </button>
                        );
                    })}
                </div>
            )}

            <CalendarDayDialog
                day={selectedDay}
                classes={selectedDay ? byDay.get(dayKey(selectedDay)) ?? [] : []}
                locale={locale}
                onClose={() => setSelectedDay(null)}
            />
        </div>
    );
}
