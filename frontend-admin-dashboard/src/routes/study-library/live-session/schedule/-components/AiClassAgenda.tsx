import { ArrowClockwise, ArrowDown, ArrowUp, PencilSimple, X } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { Badge } from '@/components/ui/badge';
import { useAiClassText } from '../../-components/ai-class/useAiClassText';
import { isPreparing, isStuckItem, moveLesson, type PickedLesson } from '../../-utils/ai-class';

/** Where one entry stands: its length, or why it cannot be taught yet. */
function EntryState({ lesson }: { lesson: PickedLesson }) {
    const { t, minutes } = useAiClassText();
    const length = lesson.minutes === null ? '' : minutes(lesson.minutes);
    let text = length;
    let tone = 'text-neutral-500';
    if (lesson.itemId) {
        if (isPreparing(lesson)) {
            text =
                lesson.kind === 'topic' && lesson.parts
                    ? t('form.preparingParts', {
                          ready: lesson.parts.ready,
                          total: lesson.parts.wanted,
                      })
                    : t('form.preparing');
        } else if (isStuckItem(lesson)) {
            tone = 'text-danger-600';
            text = lesson.error
                ? t('form.prepareFailed', { error: lesson.error })
                : t('form.notPreparedYet');
        } else {
            text = length ? t('form.readyAbout', { minutes: length }) : t('form.ready');
        }
    } else if (lesson.unprepared) {
        tone = 'text-warning-700';
        text = t('form.noLongerPrepared');
    }
    return (
        <span
            role={isPreparing(lesson) ? 'status' : undefined}
            className={`block text-caption ${tone}`}
        >
            {text}
        </span>
    );
}

/** What the class does, in order. Without `onChange` it can only be read. */
export function PickedLessons({
    lessons,
    onChange,
    onEdit,
    onRetry,
    retryingId,
    emptyNote,
}: {
    lessons: PickedLesson[];
    onChange?: (lessons: PickedLesson[]) => void;
    onEdit?: (lesson: PickedLesson) => void;
    onRetry?: (itemId: string) => void;
    retryingId?: string | null;
    /** What to say while nothing is picked, where an empty class is fine. */
    emptyNote?: string;
}) {
    const { t } = useAiClassText();
    if (lessons.length === 0) {
        return (
            <p className="rounded-md border border-dashed border-neutral-300 p-4 text-body text-neutral-500">
                {emptyNote ?? t('form.nothingYet')}
            </p>
        );
    }
    return (
        <ol className="flex flex-col gap-2">
            {lessons.map((lesson, index) => {
                const title = lesson.title || t('form.untitled');
                const itemId = lesson.itemId;
                return (
                    <li
                        key={lesson.slideId}
                        className="flex flex-wrap items-start gap-3 rounded-md border border-neutral-200 p-3"
                    >
                        <span className="flex size-6 shrink-0 items-center justify-center rounded-full bg-primary-50 text-caption text-primary-500">
                            {index + 1}
                        </span>
                        <span className="min-w-0 flex-1 text-body text-neutral-700">
                            <Badge variant="secondary">
                                {t(`form.kind.${lesson.kind ?? 'lesson'}`)}
                            </Badge>
                            <span className="block break-words">{title}</span>
                            <EntryState lesson={lesson} />
                            {onChange && lesson.status === 'REJECTED' ? (
                                <span className="block text-caption text-neutral-500">
                                    {t('form.changeAndRetry')}
                                </span>
                            ) : null}
                            {onRetry &&
                            itemId &&
                            (lesson.status === 'FAILED' || lesson.status === 'DRAFT') ? (
                                <MyButton
                                    type="button"
                                    buttonType="secondary"
                                    scale="small"
                                    disable={retryingId === itemId}
                                    onClick={() => onRetry(itemId)}
                                >
                                    <ArrowClockwise size={14} className="me-1.5" />
                                    {t('form.tryAgain')}
                                </MyButton>
                            ) : null}
                        </span>
                        {onChange ? (
                            <span className="ms-auto flex shrink-0 items-center gap-1">
                                {onEdit && itemId ? (
                                    <MyButton
                                        type="button"
                                        buttonType="text"
                                        scale="medium"
                                        layoutVariant="icon"
                                        aria-label={t('form.edit', { title })}
                                        onClick={() => onEdit(lesson)}
                                    >
                                        <PencilSimple size={16} />
                                    </MyButton>
                                ) : null}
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
