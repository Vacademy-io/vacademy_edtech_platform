import { useMemo } from 'react';
import { SearchableSelect } from '@/components/design-system/searchable-select';
import { Label } from '@/components/ui/label';
import { Skeleton } from '@/components/ui/skeleton';
import { LoadProblem, WarningNote } from '../../-components/ai-class/AiClassBits';
import { useAiClassText } from '../../-components/ai-class/useAiClassText';
import { batchOptions, type CalendarBatch } from '../../-components/calendar/calendar-utils';
import type { useAiClassLessons } from '../../-services/ai-class';
import { refusalSentence, type PickedLesson } from '../../-utils/ai-class';
import { LessonChecklist } from './AiClassLessonPicker';

/** Takes lessons from a course. It only chooses content: not who attends. */
export function AiClassCoursePicker({
    batches,
    packageSessionId,
    lessons,
    picked,
    maxAgenda,
    onCourse,
    onPick,
}: {
    batches: CalendarBatch[];
    packageSessionId: string;
    lessons: ReturnType<typeof useAiClassLessons>;
    picked: PickedLesson[];
    maxAgenda: number;
    onCourse: (packageSessionId: string) => void;
    onPick: (lessons: PickedLesson[]) => void;
}) {
    const { t } = useAiClassText();
    // Level and session names that are only the "DEFAULT" placeholder are left out of the labels.
    const options = useMemo(() => batchOptions(batches, ''), [batches]);
    const course = lessons.data;

    const renderLessons = () => {
        if (!packageSessionId) return null;
        if (lessons.isPending) {
            return (
                <div role="status" aria-label={t('form.loading')} className="flex flex-col gap-2">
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
        const slides = course.chapters.flatMap((chapter) => chapter.slides);
        return (
            <>
                {slides.some((slide) => slide.teachable) ? null : (
                    <WarningNote>
                        {t(slides.length === 0 ? 'form.noLessons' : 'form.nonePrepared', {
                            course: course.course_name,
                        })}
                    </WarningNote>
                )}
                {slides.length > 0 ? (
                    <div className="flex min-w-0 flex-col gap-2">
                        <p className="text-caption text-neutral-500">
                            {t('form.lessonsHint', { max: course.max_lessons })}
                        </p>
                        <LessonChecklist
                            chapters={course.chapters}
                            picked={picked}
                            maxLessons={course.max_lessons}
                            maxAgenda={maxAgenda}
                            onChange={onPick}
                        />
                    </div>
                ) : null}
            </>
        );
    };

    return (
        <div className="flex flex-col gap-3 rounded-md border border-neutral-200 p-4">
            <div className="flex flex-col gap-2">
                <Label>{t('form.course')}</Label>
                <SearchableSelect
                    options={options}
                    value={packageSessionId}
                    onChange={onCourse}
                    placeholder={t('form.coursePlaceholder')}
                    searchPlaceholder={t('form.courseSearch')}
                    emptyText={t('form.courseNone')}
                    className="sm:max-w-md"
                />
                <p className="text-caption text-neutral-500">{t('form.courseHint')}</p>
            </div>
            {renderLessons()}
        </div>
    );
}
