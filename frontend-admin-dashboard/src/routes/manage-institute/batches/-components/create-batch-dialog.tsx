import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { Steps, wizardSteps } from '@/components/design-system/steps';
import {
    Dialog,
    DialogContent,
    DialogDescription,
    DialogHeader,
    DialogTitle,
} from '@/components/ui/dialog';
import { useEffect, useState } from 'react';
import { CreateCourseStep } from './create-course-step';
import { CreateSessionStep } from './create-session-step';
import { CreateLevelStep } from './create-level-step';
import { FormProvider, useForm, useFormContext } from 'react-hook-form';
import { toast } from 'sonner';
import { useAddCourse } from '@/services/study-library/course-operations/add-course';
import { CourseFormData } from '@/components/common/study-library/add-course/add-course-form';
import { useCopyCourseContent } from '@/services/study-library/course-operations/copy-course-content';
import { useSeedBatchStructure } from '@/services/study-library/course-operations/seed-batch-structure';
import { fetchCourseBatches } from '@/routes/admin-package-management/-services/package-service';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { Plus } from '@phosphor-icons/react';
import { getTerminology } from '@/components/common/layout-container/sidebar/utils';
import { ContentTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { useTranslation } from 'react-i18next';
import dayjs from 'dayjs';
import { DEFAULT_LEVEL_ID, DEFAULT_SESSION_ID } from '../-utils/batch-defaults';

interface FormData {
    // Course step
    courseCreationType: 'existing' | 'new';
    selectedCourse: { id: string; name: string } | null;

    // Session step
    sessionCreationType: 'existing' | 'new';
    selectedSession: { id: string; name: string } | null;
    selectedStartDate: string | null;

    // Level step
    levelCreationType: 'existing' | 'new';
    selectedLevel: { id: string; name: string } | null;
    selectedLevelDuration: number | null;
    duplicateStudyMaterials: boolean;
    selectedDuplicateSession: { id: string; name: string } | null;

    // Review step. Optional: blank = the batch shows as level + course name.
    batchName: string;
}

const DEFAULT_VALUES: FormData = {
    courseCreationType: 'existing',
    selectedCourse: null,
    sessionCreationType: 'existing',
    selectedSession: null,
    selectedStartDate: null,
    levelCreationType: 'existing',
    selectedLevel: null,
    selectedLevelDuration: null,
    duplicateStudyMaterials: false,
    selectedDuplicateSession: null,
    batchName: '',
};

const BATCH_NAME_MAX_LENGTH = 255;

// Session and level are optional; skipping either lands on the shared default.
const hasSession = (values: FormData) =>
    values.sessionCreationType === 'new'
        ? !!values.selectedSession?.name
        : !!values.selectedSession?.id;
const hasLevel = (values: FormData) =>
    values.levelCreationType === 'new' ? !!values.selectedLevel?.name : !!values.selectedLevel?.id;

const REVIEW_STEP = 3;

const ReviewRow = ({
    label,
    value,
    hint,
    isNew,
}: {
    label: string;
    value: string;
    hint?: string | null;
    isNew?: boolean;
}) => {
    const { t } = useTranslation('manageInstituteCreateBatchDialog');
    return (
        <div className="flex items-baseline justify-between gap-4 py-3">
            <dt className="shrink-0 text-body text-neutral-600">{label}</dt>
            <dd className="flex min-w-0 flex-col items-end text-end">
                <span className="max-w-full truncate text-body font-medium text-neutral-900">
                    {value || '—'}
                </span>
                {(isNew || hint) && (
                    <span className="text-caption text-neutral-600">
                        {[isNew ? t('review.new') : null, hint].filter(Boolean).join(' · ')}
                    </span>
                )}
            </dd>
        </div>
    );
};

const ReviewStep = () => {
    const { t } = useTranslation('manageInstituteCreateBatchDialog');
    const { getValues, watch, setValue } = useFormContext<FormData>();
    const values = getValues();
    const batchName = watch('batchName');
    const courseTerm = getTerminology(ContentTerms.Course, SystemTerms.Course);
    const sessionTerm = getTerminology(ContentTerms.Session, SystemTerms.Session);
    const levelTerm = getTerminology(ContentTerms.Level, SystemTerms.Level);
    const batchTerm = getTerminology(ContentTerms.Batch, SystemTerms.Batch);
    const startDate = values.selectedStartDate ? dayjs(values.selectedStartDate) : null;
    const sessionChosen = hasSession(values);
    const levelChosen = hasLevel(values);
    // What the card shows when no name is given (mirrors the batches query).
    const fallbackName = [
        levelChosen ? values.selectedLevel?.name : 'default',
        values.selectedCourse?.name,
    ]
        .filter(Boolean)
        .join(' ');

    return (
        <div className="flex flex-col gap-6">
            <div className="flex flex-col gap-1">
                <h3 className="text-title text-neutral-900">{t('review.title')}</h3>
                <p className="text-body text-neutral-600">{t('review.subtitle')}</p>
            </div>
            <div className="flex flex-col gap-1.5">
                <MyInput
                    inputType="text"
                    label={t('review.batchName', { batchTerm })}
                    input={batchName}
                    onChangeFunction={(e) => setValue('batchName', e.target.value)}
                    inputPlaceholder={fallbackName}
                    maxLength={BATCH_NAME_MAX_LENGTH}
                    size="large"
                    className="w-full"
                />
                <span className="text-caption text-neutral-500">{t('review.batchNameHint')}</span>
            </div>
            <dl className="flex flex-col divide-y divide-neutral-100 border-y border-neutral-100">
                <ReviewRow label={courseTerm} value={values.selectedCourse?.name ?? ''} />
                <ReviewRow
                    label={sessionTerm}
                    value={
                        sessionChosen
                            ? values.selectedSession?.name ?? ''
                            : t('review.defaultValue')
                    }
                    hint={
                        sessionChosen &&
                        values.sessionCreationType === 'new' &&
                        startDate?.isValid()
                            ? t('review.startsOn', { date: startDate.format('DD MMM YYYY') })
                            : null
                    }
                    isNew={sessionChosen && values.sessionCreationType === 'new'}
                />
                <ReviewRow
                    label={levelTerm}
                    value={
                        levelChosen ? values.selectedLevel?.name ?? '' : t('review.defaultValue')
                    }
                    hint={
                        levelChosen &&
                        values.levelCreationType === 'new' &&
                        values.selectedLevelDuration
                            ? t('review.duration', { count: values.selectedLevelDuration })
                            : null
                    }
                    isNew={levelChosen && values.levelCreationType === 'new'}
                />
                {values.duplicateStudyMaterials && values.selectedDuplicateSession && (
                    <ReviewRow
                        label={t('review.copyFrom')}
                        value={values.selectedDuplicateSession.name}
                    />
                )}
            </dl>
            <p className="text-body text-neutral-600">{t('review.inviteNote')}</p>
        </div>
    );
};

interface CreateBatchDialogProps {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    /** Pre-selects this course, e.g. when opened from a course's own menu. */
    initialCourse?: { id: string; name: string } | null;
}

export const CreateBatchDialog = ({
    open,
    onOpenChange,
    initialCourse,
}: CreateBatchDialogProps) => {
    const { t } = useTranslation('manageInstituteCreateBatchDialog');
    const [currentStep, setCurrentStep] = useState(0);
    const addCourseMutation = useAddCourse();
    const copyCourseContent = useCopyCourseContent();
    const seedBatchStructureAndRefresh = useSeedBatchStructure();
    const { getPackageSessionId } = useInstituteDetailsStore();
    const methods = useForm<FormData>({ defaultValues: DEFAULT_VALUES });

    // Every opening starts clean, on the course step, with the caller's course if any.
    useEffect(() => {
        if (!open) return;
        setCurrentStep(0);
        methods.reset({ ...DEFAULT_VALUES, selectedCourse: initialCourse ?? null });
    }, [open, initialCourse]);

    const batchTerm = getTerminology(ContentTerms.Batch, SystemTerms.Batch);

    const nextStep = async () => {
        const values = methods.getValues();
        if (currentStep === 0) {
            if (values.courseCreationType === 'new') {
                toast.error(t('validation.createCourseFirst'));
                return;
            }
            if (await methods.trigger(['courseCreationType', 'selectedCourse'])) setCurrentStep(1);
        } else if (currentStep === 1) {
            // A new session needs both a name and a date; neither = the default session.
            if (
                values.sessionCreationType === 'new' &&
                !!values.selectedSession?.name !== !!values.selectedStartDate
            ) {
                toast.error(t('validation.sessionDetails'));
                return;
            }
            if (await methods.trigger(['sessionCreationType', 'selectedSession']))
                setCurrentStep(2);
        } else if (currentStep === 2) {
            if (await methods.trigger(['selectedLevel', 'selectedDuplicateSession']))
                setCurrentStep(REVIEW_STEP);
        }
    };

    const prevStep = () => setCurrentStep(currentStep - 1);

    const handleAddCourse = ({
        requestData,
        duplicateFromSession,
        duplicationSessionId,
        courseId,
        levelId,
    }: {
        requestData: CourseFormData;
        duplicateFromSession: boolean;
        duplicationSessionId: string;
        courseId: string;
        levelId: string;
        sessionId: string;
    }) => {
        void (async () => {
            // The batch ids before creation: the new batch is the one that appears after it.
            // (A course can have several batches for one session + level, so a lookup by
            // session + level could pick an older batch.)
            let before: Set<string> = new Set();
            try {
                before = new Set((await fetchCourseBatches(courseId)).map((b) => b.id));
            } catch {
                before = new Set();
            }
            addCourseMutation.mutate(
                { requestData: requestData },
                {
                    onSuccess: async () => {
                        toast.success(t('toast.batchCreatedSuccess'));
                        onOpenChange(false);
                        try {
                            const after = await fetchCourseBatches(courseId);
                            const created = after
                                // A new session has no id until it is saved, so match on
                                // "did not exist before" rather than on session + level.
                                .filter((b) => !before.has(b.id) && b.status !== 'INVITED')
                                .map((b) => b.id);
                            if (created.length === 0) return;
                            const sourceBatchId = duplicateFromSession
                                ? getPackageSessionId({
                                      courseId,
                                      levelId,
                                      sessionId: duplicationSessionId,
                                  })
                                : null;
                            if (duplicateFromSession && sourceBatchId) {
                                // A real copy (new rows), never shared links: edits in one
                                // batch must not show in the other.
                                await copyCourseContent.mutateAsync({
                                    sourcePackageSessionId: sourceBatchId,
                                    targetPackageSessionIds: created,
                                    mode: 'VALUE',
                                });
                                toast.success(t('toast.studyMaterialCopiedSuccess'));
                            } else {
                                // Its own empty structure for the course depth.
                                await seedBatchStructureAndRefresh(created);
                            }
                        } catch (error) {
                            toast.error(
                                (error as Error)?.message ||
                                    (duplicateFromSession
                                        ? t('toast.studyMaterialCopyFailed')
                                        : t('toast.batchCreateFailed'))
                            );
                        }
                    },
                    onError: (error) => {
                        toast.error(error.message || t('toast.batchCreateFailed'));
                    },
                }
            );
        })();
    };

    const submit = () => {
        methods.handleSubmit((data) => {
            const levelChosen = hasLevel(data);
            const sessionChosen = hasSession(data);
            const newLevel = levelChosen && data.levelCreationType === 'new';
            // A name only for a new level: the backend renames an existing level
            // to whatever name is sent, and the default level is shared by every
            // institute.
            const levelData = {
                id: levelChosen ? data.selectedLevel?.id || '' : DEFAULT_LEVEL_ID,
                new_level: newLevel,
                level_name: newLevel ? data.selectedLevel?.name || '' : '',
                duration_in_days: levelChosen ? data.selectedLevelDuration || null : null,
                thumbnail_id: null,
                package_id: data.selectedCourse?.id || '',
                batch_name: data.batchName.trim() || undefined,
            };

            const sessionData = {
                id: sessionChosen ? data.selectedSession?.id || '' : DEFAULT_SESSION_ID,
                new_session: sessionChosen && data.sessionCreationType === 'new',
                session_name: sessionChosen ? data.selectedSession?.name || '' : '',
                start_date: sessionChosen ? data.selectedStartDate || '' : '',
                levels: [levelData],
                status: 'ACTIVE',
                duplicate_from_session_id: data.duplicateStudyMaterials
                    ? data.selectedDuplicateSession?.id
                    : undefined,
            };

            // The course step only lets an existing course through.
            //
            // useAddCourse posts this object as-is, and the endpoint reads the
            // snake_case session/level fields above (session_name, new_session,
            // start_date, ...). CourseFormData describes the course wizard's form
            // state (name, startDate, newSession, ...) instead, so the payload is
            // cast rather than reshaped — reshaping it would change what is sent.
            const courseData = {
                id: data.selectedCourse?.id || '',
                course_name: data.selectedCourse?.name || '',
                thumbnail_file_id: '',
                new_course: false,
                contain_levels: true,
                sessions: [sessionData],
            } as unknown as CourseFormData;
            handleAddCourse({
                requestData: courseData,
                duplicateFromSession: data.duplicateStudyMaterials,
                duplicationSessionId: data.selectedDuplicateSession?.id || '',
                courseId: data.selectedCourse?.id || '',
                levelId: levelData.id,
                sessionId: sessionData.id,
            });
        })();
    };

    const steps = [
        <CreateCourseStep key="course" />,
        <CreateSessionStep key="session" />,
        <CreateLevelStep key="level" />,
        <ReviewStep key="review" />,
    ];

    const stepTitles = [
        t('step.selectTerm', { term: getTerminology(ContentTerms.Course, SystemTerms.Course) }),
        t('step.selectTerm', { term: getTerminology(ContentTerms.Session, SystemTerms.Session) }),
        t('step.selectTerm', { term: getTerminology(ContentTerms.Level, SystemTerms.Level) }),
        t('step.review'),
    ];

    const isReview = currentStep === REVIEW_STEP;

    return (
        <Dialog open={open} onOpenChange={onOpenChange}>
            <DialogContent
                className="flex max-h-[90vh] w-11/12 max-w-3xl flex-col gap-0 p-0" // design-lint-ignore: viewport cap, as MyDialog
            >
                <DialogHeader className="shrink-0 gap-4 border-b border-neutral-200 p-4 sm:px-6">
                    <div className="flex flex-col gap-1 pe-8">
                        <DialogTitle>{t('dialog.title', { batchTerm })}</DialogTitle>
                        <DialogDescription>
                            {t('dialog.subtitle', { batchTerm: batchTerm.toLocaleLowerCase() })}
                        </DialogDescription>
                    </div>
                    <Steps steps={wizardSteps(stepTitles, currentStep)} />
                </DialogHeader>

                <div className="min-h-0 grow overflow-y-auto p-4 sm:p-6">
                    <FormProvider {...methods}>
                        <form onSubmit={(e) => e.preventDefault()}>{steps[currentStep]}</form>
                    </FormProvider>
                </div>

                <div className="flex shrink-0 items-center justify-between gap-3 border-t border-neutral-200 px-4 py-3 sm:px-6">
                    {currentStep === 0 ? (
                        <MyButton
                            buttonType="secondary"
                            scale="medium"
                            onClick={() => onOpenChange(false)}
                        >
                            {t('button.cancel')}
                        </MyButton>
                    ) : (
                        <MyButton
                            buttonType="secondary"
                            scale="medium"
                            onClick={prevStep}
                            disable={addCourseMutation.isPending}
                        >
                            {t('button.back')}
                        </MyButton>
                    )}
                    <MyButton
                        buttonType="primary"
                        scale="medium"
                        onClick={isReview ? submit : nextStep}
                        disable={addCourseMutation.isPending}
                    >
                        {isReview ? (
                            <>
                                <Plus size={16} />
                                {addCourseMutation.isPending
                                    ? t('button.creating')
                                    : t('trigger.createBatch', { term: batchTerm })}
                            </>
                        ) : (
                            t('button.nextStep')
                        )}
                    </MyButton>
                </div>
            </DialogContent>
        </Dialog>
    );
};
