import { ArrowDown, ArrowUp, X } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { Checkbox } from '@/components/ui/checkbox';
import type { AiClassChapter } from '../../-services/ai-class';
import {
    moveLesson,
    teachableLessons,
    toggleLesson,
    type PickedLesson,
} from '../../-utils/ai-class';
import { useAiClassText } from '../../-components/ai-class/useAiClassText';

/** The course's lessons by chapter; only prepared ones can be ticked. */
export function LessonChecklist({
    chapters,
    picked,
    maxLessons,
    onChange,
}: {
    chapters: AiClassChapter[];
    picked: PickedLesson[];
    maxLessons: number;
    onChange: (lessons: PickedLesson[]) => void;
}) {
    const { t, minutes } = useAiClassText();
    const pickedIds = new Set(picked.map((lesson) => lesson.slideId));
    const full = teachableLessons(picked).length >= maxLessons;

    return (
        <div className="flex max-h-96 flex-col gap-4 overflow-y-auto rounded-md border border-neutral-200 p-3">
            {chapters
                .filter((chapter) => chapter.slides.length > 0)
                .map((chapter) => (
                    <fieldset key={chapter.chapter_id} className="flex min-w-0 flex-col gap-1">
                        <legend className="mb-1">
                            <span className="block text-body font-semibold text-neutral-700">
                                {chapter.chapter_name}
                            </span>
                            <span className="block text-caption text-neutral-500">
                                {[chapter.subject_name, chapter.module_name]
                                    .filter(Boolean)
                                    .join(' · ')}
                            </span>
                        </legend>
                        {chapter.slides.map((slide) => {
                            const checked = pickedIds.has(slide.slide_id);
                            const disabled = !checked && (!slide.teachable || full);
                            const title = slide.title || t('form.untitled');
                            return (
                                <label
                                    key={slide.slide_id}
                                    className={`flex items-start gap-3 rounded-md p-2 text-body ${
                                        disabled
                                            ? 'cursor-not-allowed text-neutral-400'
                                            : 'cursor-pointer text-neutral-700 hover:bg-neutral-50'
                                    }`}
                                >
                                    <Checkbox
                                        className="mt-0.5"
                                        checked={checked}
                                        disabled={disabled}
                                        onCheckedChange={() =>
                                            onChange(
                                                toggleLesson(
                                                    picked,
                                                    {
                                                        slideId: slide.slide_id,
                                                        title: slide.title,
                                                        minutes: slide.minutes,
                                                    },
                                                    maxLessons
                                                )
                                            )
                                        }
                                    />
                                    <span className="min-w-0 flex-1">
                                        <span className="block break-words">{title}</span>
                                        {slide.teachable ? null : (
                                            <span className="block text-caption">
                                                {t('form.notPrepared')}
                                            </span>
                                        )}
                                    </span>
                                    {slide.teachable && slide.minutes !== null ? (
                                        <span className="shrink-0 text-caption text-neutral-500">
                                            {minutes(slide.minutes)}
                                        </span>
                                    ) : null}
                                </label>
                            );
                        })}
                    </fieldset>
                ))}
        </div>
    );
}

/** The picked lessons in teaching order. Without `onChange` they can only be read. */
export function PickedLessons({
    lessons,
    onChange,
}: {
    lessons: PickedLesson[];
    onChange?: (lessons: PickedLesson[]) => void;
}) {
    const { t, minutes } = useAiClassText();
    if (lessons.length === 0) {
        return (
            <p className="rounded-md border border-dashed border-neutral-300 p-4 text-body text-neutral-500">
                {t('form.pickedNone')}
            </p>
        );
    }
    return (
        <ol className="flex flex-col gap-2">
            {lessons.map((lesson, index) => {
                const title = lesson.title || t('form.untitled');
                return (
                    <li
                        key={lesson.slideId}
                        className="flex items-start gap-3 rounded-md border border-neutral-200 p-3"
                    >
                        <span className="flex size-6 shrink-0 items-center justify-center rounded-full bg-primary-50 text-caption text-primary-500">
                            {index + 1}
                        </span>
                        <span className="min-w-0 flex-1 text-body text-neutral-700">
                            <span className="block break-words">{title}</span>
                            <span
                                className={`block text-caption ${
                                    lesson.unprepared ? 'text-warning-700' : 'text-neutral-500'
                                }`}
                            >
                                {lesson.unprepared
                                    ? t('form.noLongerPrepared')
                                    : lesson.minutes === null
                                      ? ''
                                      : minutes(lesson.minutes)}
                            </span>
                        </span>
                        {onChange ? (
                            <span className="flex shrink-0 items-center gap-1">
                                <MyButton
                                    type="button"
                                    buttonType="text"
                                    scale="medium"
                                    layoutVariant="icon"
                                    disable={index === 0}
                                    aria-label={t('form.moveUp', { title })}
                                    onClick={() => onChange(moveLesson(lessons, index, -1))}
                                >
                                    <ArrowUp size={16} />
                                </MyButton>
                                <MyButton
                                    type="button"
                                    buttonType="text"
                                    scale="medium"
                                    layoutVariant="icon"
                                    disable={index === lessons.length - 1}
                                    aria-label={t('form.moveDown', { title })}
                                    onClick={() => onChange(moveLesson(lessons, index, 1))}
                                >
                                    <ArrowDown size={16} />
                                </MyButton>
                                <MyButton
                                    type="button"
                                    buttonType="text"
                                    scale="medium"
                                    layoutVariant="icon"
                                    aria-label={t('form.remove', { title })}
                                    onClick={() =>
                                        onChange(
                                            lessons.filter((l) => l.slideId !== lesson.slideId)
                                        )
                                    }
                                >
                                    <X size={16} />
                                </MyButton>
                            </span>
                        ) : null}
                    </li>
                );
            })}
        </ol>
    );
}
