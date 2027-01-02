import { Badge } from '@/components/ui/badge';
import { Checkbox } from '@/components/ui/checkbox';
import type { AiClassChapter } from '../../-services/ai-class';
import {
    agendaCount,
    courseLessonCount,
    toggleLesson,
    type PickedLesson,
} from '../../-utils/ai-class';
import { useAiClassText } from '../../-components/ai-class/useAiClassText';

/** The course's lessons by chapter; only prepared ones can be ticked. */
export function LessonChecklist({
    chapters,
    picked,
    maxLessons,
    maxAgenda,
    onChange,
}: {
    chapters: AiClassChapter[];
    picked: PickedLesson[];
    maxLessons: number;
    maxAgenda: number;
    onChange: (lessons: PickedLesson[]) => void;
}) {
    const { t, minutes } = useAiClassText();
    const pickedIds = new Set(picked.map((lesson) => lesson.slideId));
    const full = courseLessonCount(picked) >= maxLessons || agendaCount(picked) >= maxAgenda;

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
                                                    maxLessons,
                                                    maxAgenda
                                                )
                                            )
                                        }
                                    />
                                    <span className="min-w-0 flex-1">
                                        <span className="block break-words">{title}</span>
                                        {slide.kind === 'quiz' ? (
                                            <Badge variant="secondary">{t('form.kind.quiz')}</Badge>
                                        ) : null}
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
