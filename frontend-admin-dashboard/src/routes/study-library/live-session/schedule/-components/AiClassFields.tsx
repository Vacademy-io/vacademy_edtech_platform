import { useEffect, useMemo, useState } from 'react';
import { useFormContext, useWatch } from 'react-hook-form';
import { Robot } from '@phosphor-icons/react';
import type { z } from 'zod';
import { getTerminology } from '@/components/common/layout-container/sidebar/utils';
import { SearchableSelect } from '@/components/design-system/searchable-select';
import SelectField from '@/components/design-system/select-field';
import { Label } from '@/components/ui/label';
import { Skeleton } from '@/components/ui/skeleton';
import { Switch } from '@/components/ui/switch';
import { ContentTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { AiTeacherPicture, LoadProblem, WarningNote } from '../../-components/ai-class/AiClassBits';
import { useAiClassText } from '../../-components/ai-class/useAiClassText';
import { batchOptions, type CalendarBatch } from '../../-components/calendar/calendar-utils';
import {
    useAiClassAvailability,
    useAiClassLessons,
    useAiClassSetup,
} from '../../-services/ai-class';
import {
    estimateLessons,
    pickLanguage,
    picksFromSetup,
    refreshLessons,
    refusalSentence,
    teachableLessons,
    type AiClassPicks,
} from '../../-utils/ai-class';
import type { sessionFormSchema } from '../-schema/schema';
import { LessonChecklist, PickedLessons } from './AiClassLessonPicker';
import { SectionCard } from './SectionCard';

type FormValues = z.infer<typeof sessionFormSchema>;

const NOTHING_PICKED: AiClassPicks = { packageSessionId: '', lessons: [], face: true };

function FieldError({ message }: { message?: string }) {
    return message ? (
        <p role="alert" className="text-caption text-danger-600">
            {message}
        </p>
    ) : null;
}

/** Step 1, AI class only: whose lessons are taught, which ones, by which teacher, at what cost. */
export function AiClassFields({
    batches,
    saveError,
}: {
    batches: CalendarBatch[];
    /** Why the last save of these picks was refused. */
    saveError: string | null;
}) {
    const { t, minutes, credits, language } = useAiClassText();
    const {
        control,
        setValue,
        formState: { errors: formErrors, isSubmitted },
    } = useFormContext<FormValues>();
    const liveSessionId = useWatch({ control, name: 'id' });
    const saved = useWatch({ control, name: 'aiClass' });
    const picks = saved ?? NOTHING_PICKED;

    // A class opened for editing: what it teaches is kept by the AI service, not in the session.
    // Never start from a remembered answer while the current one is still on its way: saving
    // would put the old lessons back.
    const setup = useAiClassSetup(saved ? undefined : liveSessionId);
    const savedSetup = setup.isFetching || setup.isError ? undefined : setup.data;
    useEffect(() => {
        if (!saved && savedSetup) setValue('aiClass', picksFromSetup(savedSetup));
    }, [saved, savedSetup, setValue]);
    const [picksDropped, setPicksDropped] = useState(false);

    const availability = useAiClassAvailability();
    const isOff = availability.data?.enabled === false;
    const lessons = useAiClassLessons(isOff ? undefined : picks.packageSessionId || undefined);
    const course = lessons.data;

    useEffect(() => {
        if (!saved || !course) return;
        const nextLessons = refreshLessons(saved.lessons, course.chapters);
        const nextLanguage = pickLanguage(course.teacher.languages, saved.language);
        if (nextLessons !== saved.lessons || nextLanguage !== saved.language) {
            setValue('aiClass', { ...saved, lessons: nextLessons, language: nextLanguage });
        }
    }, [saved, course, setValue]);

    const update = (next: Partial<AiClassPicks>) =>
        setValue(
            'aiClass',
            { ...picks, ...next },
            { shouldDirty: true, shouldValidate: isSubmitted }
        );

    const batchTerm = getTerminology(ContentTerms.Batch, SystemTerms.Batch).toLowerCase();
    const options = useMemo(() => batchOptions(batches, ''), [batches]);
    const errors = formErrors.aiClass;

    const slides = course?.chapters.flatMap((chapter) => chapter.slides) ?? [];
    const taught = teachableLessons(picks.lessons);
    const maxLessons = course?.max_lessons ?? availability.data?.max_lessons;
    const rate = course?.credits_per_minute ?? availability.data?.credits_per_minute;
    const estimate = rate === undefined ? null : estimateLessons(picks.lessons, rate);

    const renderCourse = () => {
        if (!picks.packageSessionId) {
            return (
                <p className="rounded-md border border-dashed border-neutral-300 p-4 text-body text-neutral-500">
                    {t('form.noBatchYet', { batch: batchTerm })}
                </p>
            );
        }
        if (lessons.isPending) {
            return (
                <div role="status" aria-label={t('form.loading')} className="flex flex-col gap-2">
                    <Skeleton className="h-10 w-full" />
                    <Skeleton className="h-10 w-full" />
                    <Skeleton className="h-10 w-full" />
                </div>
            );
        }
        if (!course) {
            return (
                <LoadProblem
                    text={refusalSentence(lessons.error) ?? t('form.loadFailed')}
                    onRetry={() => void lessons.refetch()}
                />
            );
        }
        const nothingPrepared = !slides.some((slide) => slide.teachable);
        return (
            <>
                {nothingPrepared ? (
                    <WarningNote>
                        {t(slides.length === 0 ? 'form.noLessons' : 'form.nonePrepared', {
                            course: course.course_name,
                        })}
                    </WarningNote>
                ) : null}
                <div className="grid gap-6 lg:grid-cols-2">
                    {slides.length > 0 ? (
                        <div className="flex min-w-0 flex-col gap-2">
                            <div>
                                <p className="text-body font-semibold text-neutral-700">
                                    {t('form.lessons')}
                                </p>
                                <p className="text-caption text-neutral-500">
                                    {t('form.lessonsHint', { max: course.max_lessons })}
                                </p>
                            </div>
                            <LessonChecklist
                                chapters={course.chapters}
                                picked={picks.lessons}
                                maxLessons={course.max_lessons}
                                onChange={(next) => update({ lessons: next })}
                            />
                        </div>
                    ) : null}
                    {nothingPrepared && picks.lessons.length === 0 ? null : (
                        <div className="flex min-w-0 flex-col gap-2">
                            <p className="text-body font-semibold text-neutral-700">
                                {t('form.picked')}
                            </p>
                            {maxLessons !== undefined && taught.length >= maxLessons ? (
                                <p role="status" className="text-caption text-neutral-500">
                                    {t('form.limitReached', { max: maxLessons })}
                                </p>
                            ) : null}
                            <PickedLessons
                                lessons={picks.lessons}
                                onChange={(next) => update({ lessons: next })}
                            />
                            <FieldError message={errors?.lessons?.message} />
                        </div>
                    )}
                </div>
                <div className="flex flex-col gap-4 border-t border-neutral-100 pt-4">
                    <div className="flex items-center gap-3">
                        <AiTeacherPicture
                            name={course.teacher.name}
                            fileId={course.teacher.avatar_file_id}
                        />
                        <div className="min-w-0">
                            <p className="text-caption text-neutral-500">{t('form.teacher')}</p>
                            <p className="truncate text-body font-semibold text-neutral-700">
                                {course.teacher.name}
                            </p>
                        </div>
                    </div>
                    <div className="flex flex-col gap-4 sm:flex-row sm:items-end sm:gap-8">
                        <SelectField
                            label={t('form.language')}
                            name="aiClass.language"
                            control={control}
                            options={course.teacher.languages.map((code) => ({
                                _id: code,
                                value: code,
                                label: language(code),
                            }))}
                            className="w-full sm:w-56"
                        />
                        {course.teacher.face_available ? (
                            <div className="flex items-start gap-3">
                                <Switch
                                    id="ai-class-face"
                                    checked={picks.face}
                                    onCheckedChange={(face) => update({ face })}
                                />
                                <div>
                                    <Label htmlFor="ai-class-face">{t('form.face')}</Label>
                                    <p className="text-caption text-neutral-500">
                                        {t('form.faceHint')}
                                    </p>
                                </div>
                            </div>
                        ) : null}
                    </div>
                </div>
                {estimate ? (
                    <div
                        aria-live="polite"
                        className="rounded-md border border-neutral-200 bg-neutral-50 p-4"
                    >
                        <p className="text-caption text-neutral-500">{t('estimate.title')}</p>
                        <p className="text-subtitle text-neutral-700">
                            {taught.length === 0
                                ? t('estimate.none')
                                : t('estimate.about', {
                                      minutes: minutes(estimate.minutes),
                                      credits: credits(estimate.credits),
                                  })}
                        </p>
                        {estimate.partial ? (
                            <p className="text-caption text-neutral-500">{t('estimate.partial')}</p>
                        ) : null}
                        <p className="text-caption text-neutral-500">{t('estimate.charge')}</p>
                    </div>
                ) : null}
            </>
        );
    };

    const renderBody = () => {
        if (!saved && liveSessionId && (setup.isPending || (setup.data && setup.isFetching))) {
            return <Skeleton className="h-24 w-full" />;
        }
        if (!saved && setup.isError) {
            return (
                <LoadProblem
                    text={refusalSentence(setup.error) ?? t('form.setupFailed')}
                    onRetry={() => void setup.refetch()}
                />
            );
        }
        if (isOff) {
            return (
                <>
                    <WarningNote>{t('form.featureOff')}</WarningNote>
                    <PickedLessons lessons={picks.lessons} />
                </>
            );
        }
        if (picks.locked) {
            return (
                <>
                    <WarningNote>{t('form.locked')}</WarningNote>
                    <PickedLessons lessons={picks.lessons} />
                </>
            );
        }
        return (
            <>
                <div className="flex flex-col gap-2">
                    <Label>
                        {t('form.batch', {
                            batch: getTerminology(ContentTerms.Batch, SystemTerms.Batch),
                        })}
                    </Label>
                    <SearchableSelect
                        options={options}
                        value={picks.packageSessionId}
                        onChange={(packageSessionId) => {
                            // Another course: its lessons are different ones.
                            if (packageSessionId !== picks.packageSessionId) {
                                setPicksDropped(picks.lessons.length > 0);
                                update({ packageSessionId, lessons: [], language: undefined });
                            }
                        }}
                        placeholder={t('form.batchPlaceholder', { batch: batchTerm })}
                        searchPlaceholder={t('form.batchSearch')}
                        emptyText={t('form.batchNone', { batch: batchTerm })}
                        className="sm:max-w-md"
                    />
                    <p className="text-caption text-neutral-500">
                        {t('form.batchHint', { batch: batchTerm })}
                    </p>
                    <FieldError message={errors?.packageSessionId?.message} />
                </div>
                {picksDropped && picks.lessons.length === 0 ? (
                    <WarningNote>{t('form.picksDropped', { batch: batchTerm })}</WarningNote>
                ) : null}
                {renderCourse()}
            </>
        );
    };

    return (
        <SectionCard
            icon={<Robot size={18} />}
            title={t('form.title')}
            description={t('form.description')}
        >
            <div className="flex flex-col gap-6">
                {saveError ? (
                    <WarningNote>
                        {t('saved.savedButNotLessons')} {saveError}
                    </WarningNote>
                ) : null}
                {renderBody()}
            </div>
        </SectionCard>
    );
}
