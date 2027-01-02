import { useEffect, useState } from 'react';
import { useFormContext, useWatch } from 'react-hook-form';
import { useQueryClient } from '@tanstack/react-query';
import { BookOpen, ChalkboardTeacher, ListChecks } from '@phosphor-icons/react';
import { AiMark } from '@/components/design-system/ai-mark';
import { toast } from 'sonner';
import type { z } from 'zod';
import { MyButton } from '@/components/design-system/button';
import { Label } from '@/components/ui/label';
import { Skeleton } from '@/components/ui/skeleton';
import { Switch } from '@/components/ui/switch';
import { LoadProblem, WarningNote } from '../../-components/ai-class/AiClassBits';
import { useAiClassText } from '../../-components/ai-class/useAiClassText';
import type { CalendarBatch } from '../../-components/calendar/calendar-utils';
import {
    aiClassItemKey,
    prepareAiClassItem,
    useAiClassAvailability,
    useAiClassItem,
    useAiClassLessons,
    useAiClassSetup,
    type AiClassItem,
    type AiClassLanguage,
} from '../../-services/ai-class';
import {
    NOTHING_PICKED,
    agendaCount,
    courseLessonCount,
    estimateLessons,
    isPreparing,
    pickLanguage,
    picksFromSetup,
    refreshLessons,
    refusalSentence,
    teachableLessons,
    upsertItem,
    type AiClassPicks,
} from '../../-utils/ai-class';
import type { sessionFormSchema } from '../-schema/schema';
import { PickedLessons } from './AiClassAgenda';
import { AiClassAssistants } from './AiClassAssistants';
import { AiClassAnswerFields } from './AiClassAnswerFields';
import { AiClassCoursePicker } from './AiClassCoursePicker';
import { AiClassItemDialog, type ItemEditor } from './AiClassItemDialog';
import { AiClassLearnerFields } from './AiClassLearnerFields';
import { AiClassTeacherFields } from './AiClassTeacherFields';
import { SectionCard } from './SectionCard';

type FormValues = z.infer<typeof sessionFormSchema>;

const DEFAULT_MAX_AGENDA = 12;
const DEFAULT_MAX_ASSISTANTS = 10;

/** Asks after a topic that is being prepared until it is done. Draws nothing. */
function PreparingItem({
    itemId,
    onChange,
}: {
    itemId: string;
    onChange: (item: AiClassItem) => void;
}) {
    const { data } = useAiClassItem(itemId, { poll: true });
    useEffect(() => {
        if (data) onChange(data);
    }, [data, onChange]);
    return null;
}

interface AiClassEditorProps {
    batches: CalendarBatch[];
    /** Why the last save of these picks was refused. */
    saveError: string | null;
    /** In a Vacademy Meet class: who teaches there. Missing = a class on the AI class screen. */
    meeting?: 'TEACHER' | 'AI';
}

/** What the AI teacher does, who runs it with them, and what it costs. */
export function AiClassEditor({ batches, saveError, meeting }: AiClassEditorProps) {
    const { t, minutes, credits } = useAiClassText();
    const queryClient = useQueryClient();
    const {
        control,
        getValues,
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
        if (saved) return;
        if (savedSetup) setValue('aiClass', picksFromSetup(savedSetup));
        // Beside a teacher nothing has to be picked, so the empty list must be there to save.
        else if (meeting && (!liveSessionId || savedSetup === null)) {
            setValue('aiClass', NOTHING_PICKED);
        }
    }, [saved, savedSetup, setValue, meeting, liveSessionId]);
    const [showCourse, setShowCourse] = useState(false);
    const [editor, setEditor] = useState<ItemEditor | null>(null);
    const [retryingId, setRetryingId] = useState<string | null>(null);

    const availability = useAiClassAvailability();
    const isOff = meeting
        ? !!availability.data && !availability.data.meeting
        : availability.data?.enabled === false;
    const lessons = useAiClassLessons(isOff ? undefined : picks.packageSessionId || undefined);
    const course = lessons.data;
    // The course's teacher once lessons are picked from one; else the institute's own.
    const teacher =
        course?.teacher ?? (picks.packageSessionId ? undefined : availability.data?.teacher);

    useEffect(() => {
        if (!saved) return;
        const nextLessons = course ? refreshLessons(saved.lessons, course.chapters) : saved.lessons;
        const nextLanguage = teacher?.languages.length
            ? pickLanguage(teacher.languages, saved.language)
            : saved.language;
        if (nextLessons !== saved.lessons || nextLanguage !== saved.language) {
            setValue('aiClass', { ...saved, lessons: nextLessons, language: nextLanguage });
        }
    }, [saved, course, teacher, setValue]);

    /** Works on what the form holds now: answers from the server can arrive at any time. */
    const change = (next: (current: AiClassPicks) => Partial<AiClassPicks>) => {
        const current = getValues('aiClass') ?? NOTHING_PICKED;
        setValue(
            'aiClass',
            { ...current, ...next(current) },
            { shouldDirty: true, shouldValidate: isSubmitted }
        );
    };
    const update = (next: Partial<AiClassPicks>) => change(() => next);

    const itemChanged = (item: AiClassItem) => {
        const current = getValues('aiClass');
        if (!current) return;
        const next = upsertItem(current.lessons, item);
        // Only an entry still in the list: a removed one must not come back.
        if (next !== current.lessons && next.length === current.lessons.length) {
            update({ lessons: next });
        }
    };

    const retry = async (itemId: string) => {
        setRetryingId(itemId);
        try {
            const item = await prepareAiClassItem(itemId);
            queryClient.setQueryData(aiClassItemKey(itemId), item);
            itemChanged(item);
        } catch (error) {
            toast.error(refusalSentence(error) ?? t('form.tryAgainFailed'));
        } finally {
            setRetryingId(null);
        }
    };

    const maxLessons = course?.max_lessons ?? availability.data?.max_lessons;
    const maxAgenda = availability.data?.max_agenda ?? DEFAULT_MAX_AGENDA;
    const agendaFull = agendaCount(picks.lessons) >= maxAgenda;
    const rate = course?.credits_per_minute ?? availability.data?.credits_per_minute;
    const estimate = rate === undefined ? null : estimateLessons(picks.lessons, rate);
    const preparing = picks.lessons.filter(isPreparing);
    const courseOpen = showCourse || lessons.isError;
    const language = (
        teacher ? pickLanguage(teacher.languages, picks.language) : picks.language
    ) as AiClassLanguage | undefined;
    const errors = formErrors.aiClass;

    const renderEditable = () => (
        <>
            <div className="flex flex-col gap-3">
                <p className="text-body font-semibold text-neutral-700">{t('form.inThisClass')}</p>
                <PickedLessons
                    lessons={picks.lessons}
                    onChange={(next) => update({ lessons: next })}
                    onEdit={(lesson) =>
                        setEditor({
                            kind: lesson.kind === 'quiz' ? 'quiz' : 'topic',
                            itemId: lesson.itemId,
                        })
                    }
                    onRetry={(itemId) => void retry(itemId)}
                    retryingId={retryingId}
                    emptyNote={meeting === 'TEACHER' ? t('meeting.optional') : undefined}
                />
                {errors?.lessons?.message ? (
                    <p role="alert" className="text-caption text-danger-600">
                        {errors.lessons.message}
                    </p>
                ) : null}
                {maxLessons !== undefined && courseLessonCount(picks.lessons) >= maxLessons ? (
                    <p role="status" className="text-caption text-neutral-500">
                        {t('form.limitReached', { max: maxLessons })}
                    </p>
                ) : null}
                {agendaFull ? (
                    <p role="status" className="text-caption text-neutral-500">
                        {t('form.agendaFull', { max: maxAgenda })}
                    </p>
                ) : null}
                <div className="flex flex-wrap gap-2">
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="medium"
                        aria-expanded={courseOpen}
                        onClick={() => setShowCourse(!courseOpen)}
                    >
                        <BookOpen size={16} />
                        {t('form.addLessons')}
                    </MyButton>
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="medium"
                        disable={agendaFull}
                        onClick={() => setEditor({ kind: 'topic' })}
                    >
                        <ChalkboardTeacher size={16} />
                        {t('form.addTopic')}
                    </MyButton>
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="medium"
                        disable={agendaFull}
                        onClick={() => setEditor({ kind: 'quiz' })}
                    >
                        <ListChecks size={16} />
                        {t('form.addQuiz')}
                    </MyButton>
                </div>
            </div>
            {courseOpen ? (
                <AiClassCoursePicker
                    batches={batches}
                    packageSessionId={picks.packageSessionId}
                    lessons={lessons}
                    picked={picks.lessons}
                    maxAgenda={maxAgenda}
                    onCourse={(packageSessionId) => update({ packageSessionId })}
                    onPick={(next) => update({ lessons: next })}
                />
            ) : null}
            {teacher ? (
                <AiClassTeacherFields
                    teacher={teacher}
                    language={picks.language}
                    face={picks.face}
                    onChange={update}
                />
            ) : null}
            {/* In a meeting, whoever hosts it runs the class, and cameras and names are the meeting's. */}
            {meeting ? null : (
                <AiClassAssistants
                    assistants={picks.assistants}
                    waitForAssistant={picks.waitForAssistant}
                    lead={picks.lead}
                    max={availability.data?.max_assistants ?? DEFAULT_MAX_ASSISTANTS}
                    onChange={update}
                />
            )}
            <AiClassAnswerFields answers={picks.answers} inMeeting={!!meeting} onChange={update} />
            {meeting ? null : (
                <AiClassLearnerFields
                    camera={picks.camera}
                    showNames={picks.showNames}
                    onChange={update}
                />
            )}
            {/* A class a person teaches in a meeting is recorded by the meeting. */}
            {meeting === 'TEACHER' ? null : (
                <div className="flex items-start justify-between gap-4 border-t border-neutral-100 pt-4">
                    <div>
                        <Label htmlFor="ai-class-record">{t('form.record')}</Label>
                        <p className="text-caption text-neutral-500">
                            {t(meeting ? 'meeting.recordHint' : 'form.recordHint')}
                        </p>
                    </div>
                    <Switch
                        id="ai-class-record"
                        checked={picks.record}
                        onCheckedChange={(record) => update({ record })}
                    />
                </div>
            )}
            {estimate ? (
                <div
                    aria-live="polite"
                    className="rounded-md border border-neutral-200 bg-neutral-50 p-4"
                >
                    <p className="text-caption text-neutral-500">{t('estimate.title')}</p>
                    <p className="text-subtitle text-neutral-700">
                        {teachableLessons(picks.lessons).length === 0
                            ? t(meeting === 'TEACHER' ? 'meeting.nothingToCharge' : 'estimate.none')
                            : t('estimate.about', {
                                  minutes: minutes(estimate.minutes),
                                  credits: credits(estimate.credits),
                              })}
                    </p>
                    {estimate.partial ? (
                        <p className="text-caption text-neutral-500">{t('estimate.partial')}</p>
                    ) : null}
                    {preparing.length > 0 ? (
                        <p className="text-caption text-neutral-500">{t('estimate.preparing')}</p>
                    ) : null}
                    <p className="text-caption text-neutral-500">
                        {t(meeting === 'TEACHER' ? 'meeting.charge' : 'estimate.charge')}
                    </p>
                </div>
            ) : null}
            {preparing.map((lesson) =>
                lesson.itemId ? (
                    <PreparingItem
                        key={lesson.itemId}
                        itemId={lesson.itemId}
                        onChange={itemChanged}
                    />
                ) : null
            )}
            {editor ? (
                <AiClassItemDialog
                    editor={editor}
                    availability={availability.data}
                    language={language}
                    onClose={() => setEditor(null)}
                    onSaved={(item) => {
                        change((current) => ({ lessons: upsertItem(current.lessons, item) }));
                        setEditor(null);
                    }}
                />
            ) : null}
        </>
    );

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
        if (isOff || picks.locked) {
            return (
                <>
                    <WarningNote>
                        {t(
                            !isOff
                                ? 'form.locked'
                                : meeting
                                  ? 'meeting.featureOff'
                                  : 'form.featureOff'
                        )}
                    </WarningNote>
                    <PickedLessons lessons={picks.lessons} />
                </>
            );
        }
        return renderEditable();
    };

    return (
        <div className="flex flex-col gap-6">
            {saveError ? (
                <WarningNote>
                    {t('saved.savedButNotLessons')} {saveError}
                </WarningNote>
            ) : null}
            {renderBody()}
        </div>
    );
}

/** Step 1, AI class only. */
export function AiClassFields({ batches, saveError }: Omit<AiClassEditorProps, 'meeting'>) {
    const { t } = useAiClassText();
    return (
        <SectionCard
            icon={<AiMark size={18} />}
            title={t('form.title')}
            description={t('form.description')}
        >
            <AiClassEditor batches={batches} saveError={saveError} />
        </SectionCard>
    );
}
