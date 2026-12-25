'use client';

import { useEffect, useRef, useState } from 'react';
import { useForm, useFieldArray, FormProvider } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { uploadQuestionPaperFormSchema } from '@/routes/assessment/question-papers/-utils/upload-question-paper-form-schema';
import { UploadQuestionPaperFormType } from '@/routes/assessment/question-papers/-components/QuestionPaperUpload';
import { Button } from '@/components/ui/button';
import { Dialog, DialogContent, DialogClose } from '@/components/ui/dialog';
import { Plus, Trash, Warning } from '@phosphor-icons/react';
import { MainViewComponentFactory } from '@/routes/assessment/question-papers/-components/QuestionPaperTemplatesTypes/MainViewComponentFactory';
import { QuestionType } from '@/constants/dummy-data';
import { useContentStore } from '../-stores/chapter-sidebar-store';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { useSlidesMutations } from '../-hooks/use-slides';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';

// Import our new components and utilities
import {
    QuizPreviewProps,
    TransformedQuestion,
    BackendQuestion,
    transformQuestion,
    createQuizSlidePayload,
    QuestionDisplay,
    QuestionTypeSelector,
    DeleteConfirmDialog,
} from './quiz';
import QuizAddQuestionsDropdown from './quiz/components/QuizAddQuestionsDropdown';
import QuizAddViaAIDialog from './quiz/components/QuizAddViaAIDialog';
import QuizAddViaDocumentDialog from './quiz/components/QuizAddViaDocumentDialog';
import QuizAddViaCSVDialog from './quiz/components/QuizAddViaCSVDialog';
import QuizAddViaQuestionPaperDialog from './quiz/components/QuizAddViaQuestionPaperDialog';
import QuizQuestionsPreviewDialog from './quiz/components/QuizQuestionsPreviewDialog';
import QuizSettingsPanel, { QuizSettings } from './quiz/components/QuizSettingsPanel';
import { useTranslation } from 'react-i18next';
import { buildBlankQuizQuestion, withNumericEditDefaults } from './quiz/utils/blank-question';
import { mergeCbeSecret } from '@/components/cbe/types';
import {
    ensureCbeConfig,
    isCbeQuestionType,
    validateCbeConfig,
} from '@/routes/assessment/question-papers/-utils/cbe-question';
import { CbeSlideSecretContext } from '@/routes/assessment/question-papers/-components/QuestionPaperTemplatesTypes/CbeResponse/cbe-slide-secret-context';
import { fetchQuizQuestionCbeSecret } from '../-services/cbe-evaluation-secret';
import { useCourseSettings } from '@/hooks/useCourseSettings';

const QuizPreview = ({ activeItem, routeParams }: QuizPreviewProps) => {
    const { t } = useTranslation('studyLibraryQuizPreview');
    // "Show translation" is offered only when the institute has quiz translation on.
    const quizTranslationEnabled = useCourseSettings().settings.quizTranslationEnabled === true;
    // Get route parameters for API calls
    const { chapterId, moduleId, subjectId, sessionId } = routeParams || {};

    // Get package session ID from institute details store
    const { getPackageSessionId } = useInstituteDetailsStore();

    // Get the slides mutations hook with correct package session ID
    const { addUpdateQuizSlide } = useSlidesMutations(
        chapterId || '',
        moduleId || '',
        subjectId || '',
        getPackageSessionId({
            courseId: routeParams?.courseId || '',
            levelId: routeParams?.levelId || '',
            sessionId: sessionId || '',
        }) || ''
    );

    const form = useForm<UploadQuestionPaperFormType>({
        resolver: zodResolver(uploadQuestionPaperFormSchema()),
        mode: 'onChange',
        defaultValues: {
            questionPaperId: '1',
            isFavourite: false,
            title: '',
            createdOn: new Date(),
            yearClass: '',
            subject: '',
            questionsType: '',
            optionsType: '',
            answersType: '',
            explanationsType: '',
            fileUpload: undefined,
            questions: [],
        },
    });

    const { fields, append, replace, update } = useFieldArray({
        control: form.control,
        name: 'questions',
    });

    const [editIndex, setEditIndex] = useState<number | null>(null);
    const [isAddQuestionDialogOpen, setIsAddQuestionDialogOpen] = useState(false);
    const [isQuestionTypeDialogOpen, setIsQuestionTypeDialogOpen] = useState(false);
    const [selectedQuestionType, setSelectedQuestionType] = useState<string>('');
    const [isDeleteConfirmDialogOpen, setIsDeleteConfirmDialogOpen] = useState(false);
    const [questionToDelete, setQuestionToDelete] = useState<number | null>(null);
    const [isDeletingQuestion, setIsDeletingQuestion] = useState(false);

    // Quiz-level settings (time limit, marks, negative marking)
    const [quizSettings, setQuizSettings] = useState<QuizSettings>({
        timeLimitEnabled: false,
        timeLimitMinutes: 30,
        marksPerQuestion: 1,
        negativeMarkingEnabled: false,
        negativeMarking: 0,
        partialMarking: false,
        passPercentageEnabled: false,
        passPercentage: 50,
        reAttemptCountEnabled: false,
        reAttemptCount: 3,
        showAnswerAfterEachQuestion: false,
        showTranslation: false,
    });
    const [isSavingSettings, setIsSavingSettings] = useState(false);

    // External question adding (document / AI / CSV / saved question paper)
    const [isDocDialogOpen, setIsDocDialogOpen] = useState(false);
    const [isAIDialogOpen, setIsAIDialogOpen] = useState(false);
    const [isCSVDialogOpen, setIsCSVDialogOpen] = useState(false);
    const [isQuestionPaperDialogOpen, setIsQuestionPaperDialogOpen] = useState(false);
    const [isPreviewDialogOpen, setIsPreviewDialogOpen] = useState(false);
    const [pendingQuestions, setPendingQuestions] = useState<UploadQuestionPaperFormType['questions']>([]);
    const [isAddingExternal, setIsAddingExternal] = useState(false);

    const editForm = useForm<UploadQuestionPaperFormType>({
        resolver: zodResolver(uploadQuestionPaperFormSchema()),
        mode: 'onChange',
    });

    const closeRef = useRef<HTMLButtonElement | null>(null);
    const { setActiveItem } = useContentStore();

    // The `activeItem` prop is the copy this editor was opened with. A rename from the
    // header (or a refetch) replaces the store's copy, so read the store whenever we
    // build a payload or write back; otherwise an old title or old settings go out.
    const latestItem = (): typeof activeItem => {
        const current = useContentStore.getState().activeItem;
        return current && current.id === activeItem.id ? (current as typeof activeItem) : activeItem;
    };

    // Keep the store's questions in step with the form. Settings are NOT written here:
    // they only change when the admin clicks Save (syncToStore). Writing them from the
    // settings state let a question edit (or the first load, before that state is
    // initialised) put defaults into the store, and the next rename saved those
    // defaults, wiping the time limit, pass mark and attempt limit.
    useEffect(() => {
        const subscription = form.watch((_, { name }) => {
            if (name?.startsWith('questions')) {
                const currentQuestions = form.getValues('questions');
                const base = latestItem();
                setActiveItem({
                    ...base,
                    title: base.title || 'Quiz',
                    source_id: base.source_id || '',
                    source_type: base.source_type || 'QUIZ',
                    image_file_id: base.image_file_id || '',
                    quiz_slide: {
                        ...base.quiz_slide,
                        id: base.quiz_slide?.id || '',
                        title: base.quiz_slide?.title || '',
                        description: base.quiz_slide?.description || {
                            id: '',
                            content: '',
                            type: 'TEXT',
                        },
                        questions: currentQuestions,
                    },
                });
            }
        });

        return () => subscription.unsubscribe(); // cleanup
    // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [form, activeItem.id, setActiveItem]);

    // Only re-populate the form when navigating to a different slide (id change).
    // Depending on the questions reference causes a circular loop:
    //   form watch → setActiveItem(questions) → useEffect → replace → form watch → ...
    useEffect(() => {
        if (activeItem?.quiz_slide?.questions) {
            const questions = activeItem.quiz_slide.questions;

            const transformedQuestions = questions.map((question: BackendQuestion) => {
                const transformed = transformQuestion(question);
                return transformed;
            });

            replace(transformedQuestions);
        } else {
            replace([]);
        }
    // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [activeItem.quiz_slide?.id]);

    // Initialise quiz settings whenever the active slide changes
    useEffect(() => {
        const qs = activeItem?.quiz_slide;
        if (qs) {
            const timeLimitMinutes = qs.time_limit_in_minutes ?? 30;
            const marksPerQuestion = qs.marks_per_question ?? 1;
            const negativeMarking = qs.negative_marking ?? 0;
            const passPercentage = (qs as any).pass_percentage ?? null;
            setQuizSettings({
                timeLimitEnabled: qs.time_limit_in_minutes != null,
                timeLimitMinutes: timeLimitMinutes > 0 ? timeLimitMinutes : 30,
                marksPerQuestion: marksPerQuestion > 0 ? marksPerQuestion : 1,
                negativeMarkingEnabled: negativeMarking > 0,
                negativeMarking: negativeMarking,
                partialMarking: qs.partial_marking === true,
                passPercentageEnabled: passPercentage != null,
                passPercentage: passPercentage ?? 50,
                reAttemptCountEnabled: (qs as any).re_attempt_count != null,
                reAttemptCount: (qs as any).re_attempt_count ?? 3,
                showAnswerAfterEachQuestion: qs.show_answer_after_each_question === true,
                showTranslation: qs.show_translation === true,
            });
        }
    // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [activeItem.quiz_slide?.id]);

    // Check if the slide is deleted
    if (activeItem?.status === 'DELETED') {
        return (
            <div className="flex size-full flex-col overflow-hidden rounded border border-neutral-200 bg-white shadow-sm">
                {/* Header */}
                <div className="flex items-center justify-between border-b bg-red-50 px-6 py-4">
                    <h2 className="text-lg font-semibold text-red-700">{t('studyLibraryQuizPreview:header')}</h2>
                    <div className="flex items-center gap-2">
                        <span className="rounded-full bg-red-100 px-2 py-1 text-xs font-medium text-red-600">
                            {t('studyLibraryQuizPreview:deletedBadge')}
                        </span>
                    </div>
                </div>

                {/* Deleted Content */}
                <div className="flex flex-1 flex-col items-center justify-center bg-white px-6 py-12">
                    <div className="text-center">
                        <div className="mb-4 flex size-16 items-center justify-center rounded-full bg-red-100">
                            <Trash size={24} className="text-red-500" />
                        </div>
                        <h3 className="mb-2 text-lg font-medium text-slate-600">
                            {t('studyLibraryQuizPreview:quizDeletedTitle')}
                        </h3>
                        <p className="text-sm text-slate-400">
                            {t('studyLibraryQuizPreview:quizDeletedSubtitle')}
                        </p>
                    </div>
                </div>
            </div>
        );
    }

    const syncToStore = () => {
        const currentQuestions = form.getValues('questions');
        const base = latestItem();
        setActiveItem({
            ...base,
            title: base.title || 'Quiz',
            source_id: base.source_id || '',
            source_type: base.source_type || 'QUIZ',
            image_file_id: base.image_file_id || '',
            quiz_slide: {
                ...base.quiz_slide,
                id: base.quiz_slide?.id || '',
                title: base.quiz_slide?.title || '',
                description: base.quiz_slide?.description || {
                    id: '',
                    content: '',
                    type: 'TEXT',
                },
                // Just saved from quizSettings, so the store must match it exactly.
                time_limit_in_minutes: quizSettings.timeLimitEnabled ? quizSettings.timeLimitMinutes : null,
                marks_per_question: quizSettings.marksPerQuestion,
                negative_marking: quizSettings.negativeMarkingEnabled ? quizSettings.negativeMarking : 0,
                partial_marking: quizSettings.partialMarking,
                pass_percentage: quizSettings.passPercentageEnabled ? quizSettings.passPercentage : null,
                re_attempt_count: quizSettings.reAttemptCountEnabled ? quizSettings.reAttemptCount : undefined,
                show_answer_after_each_question: quizSettings.showAnswerAfterEachQuestion,
                show_translation: quizSettings.showTranslation,
                questions: currentQuestions,
            },
        });
    };

    const initializeQuestionFields = (question: any) => {
        // Initialize MCQ single choice options
        if (question.questionType === 'MCQS' && !question.singleChoiceOptions) {
            question.singleChoiceOptions = Array(4).fill({
                id: '',
                name: '',
                isSelected: false,
            });
        }

        // Initialize MCQ multiple choice options
        if (question.questionType === 'MCQM' && !question.multipleChoiceOptions) {
            question.multipleChoiceOptions = Array(4).fill({
                id: '',
                name: '',
                isSelected: false,
            });
        }

        // Initialize Comprehensive MCQ single choice options
        if (question.questionType === 'CMCQS' && !question.csingleChoiceOptions) {
            question.csingleChoiceOptions = Array(4).fill({
                id: '',
                name: '',
                isSelected: false,
            });
        }

        // Initialize Comprehensive MCQ multiple choice options
        if (question.questionType === 'CMCQM' && !question.cmultipleChoiceOptions) {
            question.cmultipleChoiceOptions = Array(4).fill({
                id: '',
                name: '',
                isSelected: false,
            });
        }

        // Initialize True/False options
        if (question.questionType === 'TRUE_FALSE' && !question.trueFalseOptions) {
            question.trueFalseOptions = Array(2).fill({
                id: '',
                name: '',
                isSelected: false,
            });
        }

        // Initialize Numeric question fields (the saved answers are kept)
        withNumericEditDefaults(question);

        // Initialize Subjective answer fields
        if ((question.questionType === 'LONG_ANSWER' || question.questionType === 'ONE_WORD') && !question.subjectiveAnswerText) {
            question.subjectiveAnswerText = '';
        }

        return question;
    };

    // Converts UI settings state to the QuizSettings payload shape
    const buildSettingsPayload = (s: typeof quizSettings) => ({
        timeLimitInMinutes: s.timeLimitEnabled ? s.timeLimitMinutes : null,
        marksPerQuestion: s.marksPerQuestion,
        negativeMarking: s.negativeMarkingEnabled ? s.negativeMarking : 0,
        partialMarking: s.partialMarking,
        passPercentage: s.passPercentageEnabled ? s.passPercentage : null,
        reAttemptCount: s.reAttemptCountEnabled ? s.reAttemptCount : null,
        showAnswerAfterEachQuestion: s.showAnswerAfterEachQuestion,
        showTranslation: s.showTranslation,
    });

    const handleSaveSettings = async () => {
        setIsSavingSettings(true);
        try {
            const currentQuestions = form.getValues('questions');
            const payload = createQuizSlidePayload(currentQuestions, latestItem(), buildSettingsPayload(quizSettings));
            await addUpdateQuizSlide(payload);
            syncToStore();
            toast.success(t('studyLibraryQuizPreview:toast.settingsSaved'));
        } catch {
            toast.error(t('studyLibraryQuizPreview:toast.saveSettingsFailed'));
        } finally {
            setIsSavingSettings(false);
        }
    };

    const handleQuestionsReady = (questions: UploadQuestionPaperFormType['questions']) => {
        setPendingQuestions(questions);
        setIsPreviewDialogOpen(true);
    };

    // Assign stable IDs to a question AND its options so that every subsequent
    // save reuses the same IDs.  Without this, `createOptionStructure` generates
    // a fresh UUID on every payload build → backend treats them as new options → duplicates.
    const assignStableIds = (q: any) => {
        const assignOptionIds = (opts: any[] | undefined) =>
            opts?.map((o: any) => ({ ...o, id: o.id || crypto.randomUUID() }));

        return {
            ...q,
            id: q.id || crypto.randomUUID(),
            singleChoiceOptions: assignOptionIds(q.singleChoiceOptions),
            multipleChoiceOptions: assignOptionIds(q.multipleChoiceOptions),
            csingleChoiceOptions: assignOptionIds(q.csingleChoiceOptions),
            cmultipleChoiceOptions: assignOptionIds(q.cmultipleChoiceOptions),
            trueFalseOptions: assignOptionIds(q.trueFalseOptions),
        };
    };

    const handleConfirmAddQuestions = async (questions: UploadQuestionPaperFormType['questions']) => {
        setIsAddingExternal(true);
        try {
            const questionsWithIds = questions.map(assignStableIds);

            // Append to form FIRST (synchronous), then build payload from form state.
            // This matches the manual-add flow (handleAddQuestionConfirm) and avoids a
            // race condition: addUpdateQuizSlide's onSuccess awaits a slides refetch which
            // can trigger the useEffect(replace) before append runs, causing duplicates.
            append(questionsWithIds);

            const allQuestions = form.getValues('questions');
            const payload = createQuizSlidePayload(allQuestions, latestItem(), buildSettingsPayload(quizSettings));
            await addUpdateQuizSlide(payload);
            syncToStore();
            setIsPreviewDialogOpen(false);
            setPendingQuestions([]);
            toast.success(
                t('studyLibraryQuizPreview:toast.questionsAddedSuccess', {
                    count: questions.length,
                })
            );
        } catch {
            toast.error(t('studyLibraryQuizPreview:toast.addQuestionsFailed'));
        } finally {
            setIsAddingExternal(false);
        }
    };

    const handleEdit = (index: number) => {
        const question = form.getValues(`questions.${index}`);

        // Initialize all required fields based on question type
        const initializedQuestion = initializeQuestionFields(question);

        // Prefill CMCQS/CMCQM options for edit dialog just like MCQ types
        if (initializedQuestion.questionType === 'CMCQS' && initializedQuestion.singleChoiceOptions) {
            initializedQuestion.csingleChoiceOptions = initializedQuestion.singleChoiceOptions;
        }
        if (initializedQuestion.questionType === 'CMCQM' && initializedQuestion.multipleChoiceOptions) {
            initializedQuestion.cmultipleChoiceOptions = initializedQuestion.multipleChoiceOptions;
        }

        editForm.reset({ ...form.getValues(), questions: [initializedQuestion] });
        setEditIndex(index);

        // Spreadsheet & Written Response: the slide JSON carries the redacted config only.
        // Load this question's solution half before it can be shown or edited.
        if (
            isCbeQuestionType(initializedQuestion.questionType) &&
            initializedQuestion.cbeSecretStatus !== 'owned'
        ) {
            void loadCbeSecret();
        }
    };

    /** Loads the solution, marking scheme and grading notes of the CBE question being edited. */
    const loadCbeSecret = async () => {
        const questionId = editForm.getValues('questions.0.id');
        if (!activeItem.id || !questionId) {
            editForm.setValue('questions.0.cbeSecretStatus', 'failed', { shouldDirty: false });
            return;
        }
        editForm.setValue('questions.0.cbeSecretStatus', 'loading', { shouldDirty: false });
        try {
            const secret = await fetchQuizQuestionCbeSecret(activeItem.id, questionId);
            // Another question may have been opened meanwhile.
            if (editForm.getValues('questions.0.id') !== questionId) return;
            const merged = mergeCbeSecret(
                ensureCbeConfig(editForm.getValues('questions.0.cbeConfig')),
                secret
            );
            editForm.setValue('questions.0.cbeConfig', merged, { shouldDirty: false });
            editForm.setValue('questions.0.cbeSecretStatus', 'owned', { shouldDirty: false });
        } catch (error) {
            console.error('[cbe] could not load the quiz question solution', error);
            if (editForm.getValues('questions.0.id') !== questionId) return;
            editForm.setValue('questions.0.cbeSecretStatus', 'failed', { shouldDirty: false });
        }
    };

    /** A CBE question needs at least one part and marks on every part before it is saved. */
    const cbeQuestionBlocked = (question: { questionType?: string; cbeConfig?: unknown }) => {
        if (!isCbeQuestionType(question.questionType)) return false;
        const { errors } = validateCbeConfig(ensureCbeConfig(question.cbeConfig));
        if (errors.length === 0) return false;
        toast.error(t('studyLibraryQuizPreview:toast.cbeInvalid'));
        return true;
    };

    const handleEditConfirm = async () => {
        const updated = editForm.getValues(`questions.0`);
        if (cbeQuestionBlocked(updated)) return;

        if (editIndex !== null) {
            try {
                // Update the question in the form
                update(editIndex, updated);

                // Get all current questions
                const currentQuestions = form.getValues('questions');

                // Create payload for API call
                const payload = createQuizSlidePayload(currentQuestions, latestItem(), buildSettingsPayload(quizSettings));

                // Call the API to update the quiz slide
                await addUpdateQuizSlide(payload);

                // Update the store
                syncToStore();
                setEditIndex(null);
                closeRef.current?.click();
                toast.success(t('studyLibraryQuizPreview:toast.questionUpdated'));
            } catch (error) {
                console.error('Error updating question:', error);
                toast.error(t('studyLibraryQuizPreview:toast.updateQuestionFailed'));
            }
        }
    };

    const handleAddQuestion = (questionType: string) => {
        setSelectedQuestionType(questionType);
        setIsQuestionTypeDialogOpen(false);
        setIsAddQuestionDialogOpen(true);

        const questionOptions = buildBlankQuizQuestion(questionType);

        // Reset the form for new question with proper options
        editForm.reset({
            questionPaperId: '1',
            isFavourite: false,
            title: '',
            createdOn: new Date(),
            yearClass: '',
            subject: '',
            questionsType: '',
            optionsType: '',
            answersType: '',
            explanationsType: '',
            fileUpload: undefined,
            questions: [questionOptions],
        });
    };

    const handleAddQuestionConfirm = async () => {
        const newQuestion = editForm.getValues(`questions.0`);
        if (cbeQuestionBlocked(newQuestion)) return;
        if (newQuestion.questionName.trim()) {
            try {
                // Assign stable IDs to both the question and its options so every
                // future save reuses the same IDs (prevents backend duplicates).
                const newQuestionWithId = assignStableIds(newQuestion);

                // Add the new question to the form
                append(newQuestionWithId);

                // Get all current questions including the new one
                const currentQuestions = form.getValues('questions');

                // Create payload for API call
                const payload = createQuizSlidePayload(currentQuestions, latestItem(), buildSettingsPayload(quizSettings));

                // Call the API to update the quiz slide
                await addUpdateQuizSlide(payload);

                // Update the store
                syncToStore();
                setIsAddQuestionDialogOpen(false);
                toast.success(t('studyLibraryQuizPreview:toast.questionAdded'));
            } catch (error) {
                console.error('Error adding question:', error);
                toast.error(t('studyLibraryQuizPreview:toast.addQuestionFailed'));
            }
        } else {
            toast.error(t('studyLibraryQuizPreview:toast.enterQuestionName'));
        }
    };

    const handleRemove = (index: number) => {
        setQuestionToDelete(index);
        setIsDeleteConfirmDialogOpen(true);
    };

    const confirmDelete = async () => {
        // Guard against a second click landing while the first request is still in flight
        if (isDeletingQuestion) return;

        if (questionToDelete !== null) {
            setIsDeletingQuestion(true);
            try {
                // Get all current questions
                const currentQuestions = form.getValues('questions');

                // Mark the question to be deleted with status "DELETED"
                const updatedQuestions = currentQuestions.map((question, index) => {
                    if (index === questionToDelete) {
                        return {
                            ...question,
                            status: 'DELETED',
                        };
                    }
                    return question;
                });

                // Update the form with the modified questions
                replace(updatedQuestions);

                // Create payload for API call with the updated questions
                const payload = createQuizSlidePayload(updatedQuestions, latestItem(), buildSettingsPayload(quizSettings));

                // Call the API to update the quiz slide
                await addUpdateQuizSlide(payload);

                // Update the store
                setTimeout(syncToStore, 0);
                toast.success(t('studyLibraryQuizPreview:toast.questionDeleted'));
                setQuestionToDelete(null);
            } catch (error) {
                console.error('Error deleting question:', error);
                toast.error(t('studyLibraryQuizPreview:toast.deleteQuestionFailed'));
            } finally {
                setIsDeletingQuestion(false);
            }
        }
        setIsDeleteConfirmDialogOpen(false);
    };

    const cancelDelete = () => {
        setQuestionToDelete(null);
        setIsDeleteConfirmDialogOpen(false);
    };

    // Soft-deleted questions stay in the form array, so a raw index is not the number the user
    // sees. Convert a form-array index to its 1-based position among the visible questions.
    const getDisplayNumber = (originalIndex: number) =>
        fields.slice(0, originalIndex).filter((f) => f.status !== 'DELETED').length + 1;

    // Check if route parameters are available
    if (!chapterId || !moduleId || !subjectId || !sessionId) {
        console.warn('[QuizPreview] Route parameters not available:', {
            chapterId,
            moduleId,
            subjectId,
            sessionId,
        });
        return (
            <div className="flex size-full flex-col overflow-hidden rounded border border-neutral-200 bg-white shadow-sm">
                <div className="flex items-center justify-between border-b bg-red-50 px-6 py-4">
                    <h2 className="text-lg font-semibold text-red-700">{t('studyLibraryQuizPreview:header')}</h2>
                </div>
                <div className="flex flex-1 flex-col items-center justify-center bg-white px-6 py-12">
                    <div className="text-center">
                        <div className="mb-4 flex size-16 items-center justify-center rounded-full bg-red-100">
                            <Warning size={24} className="text-red-500" />
                        </div>
                        <h3 className="mb-2 text-lg font-medium text-slate-600">
                            {t('studyLibraryQuizPreview:unableToLoadTitle')}
                        </h3>
                        <p className="text-sm text-slate-400">
                            {t('studyLibraryQuizPreview:unableToLoadSubtitle')}
                        </p>
                    </div>
                </div>
            </div>
        );
    }

    return (
        <FormProvider {...form}>
            <div className="flex size-full flex-col overflow-hidden rounded border border-neutral-200 bg-white shadow-sm">
                {/* Header */}
                <div className="flex items-center justify-between border-b bg-primary-50 px-6 py-4">
                    <h2 className="text-primary-700 text-lg font-semibold">{t('studyLibraryQuizPreview:header')}</h2>
                    <QuizAddQuestionsDropdown
                        onManual={() => setIsQuestionTypeDialogOpen(true)}
                        onDocument={() => setIsDocDialogOpen(true)}
                        onAI={() => setIsAIDialogOpen(true)}
                        onCSV={() => setIsCSVDialogOpen(true)}
                        onQuestionPaper={() => setIsQuestionPaperDialogOpen(true)}
                    />
                </div>

                {/* Settings Panel */}
                <QuizSettingsPanel
                    settings={quizSettings}
                    onChange={setQuizSettings}
                    onSave={handleSaveSettings}
                    isSaving={isSavingSettings}
                    showTranslationOption={quizTranslationEnabled}
                />

                {/* Question List */}
                <div className="flex-1 space-y-4 overflow-y-auto bg-white px-6 py-5">
                    {fields.filter((field) => field.status !== 'DELETED').length > 0 ? (
                        fields
                            .filter((field) => field.status !== 'DELETED')
                            .map((field, displayIndex) => {
                                // Find the original index in the fields array. Questions are soft
                                // deleted, so this index (which addresses the form array) is not
                                // the number shown to the user — displayIndex is.
                                const originalIndex = fields.findIndex((f) => f.id === field.id);
                                return (
                                    <QuestionDisplay
                                        key={field.id}
                                        question={field as TransformedQuestion}
                                        questionIndex={originalIndex}
                                        displayNumber={displayIndex + 1}
                                        onEdit={handleEdit}
                                        onDelete={handleRemove}
                                    />
                                );
                            })
                    ) : (
                        <div
                            className="flex cursor-pointer flex-col items-center justify-center rounded-lg py-12 text-center transition-colors duration-200 hover:bg-slate-50"
                            onClick={() => setIsQuestionTypeDialogOpen(true)}
                        >
                            <div className="mb-4 flex size-16 items-center justify-center rounded-full bg-slate-100 transition-colors duration-200 hover:bg-slate-200">
                                <Plus size={24} className="text-slate-400" />
                            </div>
                            <h3 className="mb-2 text-lg font-medium text-slate-600">
                                {t('studyLibraryQuizPreview:noQuestionsTitle')}
                            </h3>
                            <p className="text-sm text-slate-400">
                                {t('studyLibraryQuizPreview:noQuestionsSubtitle')}
                            </p>
                        </div>
                    )}
                </div>

                {/* Question Type Selection Dialog */}
                <QuestionTypeSelector
                    isOpen={isQuestionTypeDialogOpen}
                    onOpenChange={setIsQuestionTypeDialogOpen}
                    onSelectQuestionType={handleAddQuestion}
                />

                {/* Add Question Dialog */}
                <Dialog open={isAddQuestionDialogOpen} onOpenChange={setIsAddQuestionDialogOpen}>
                    <DialogContent className="no-scrollbar !m-0 flex h-full !w-full !max-w-full flex-col overflow-y-auto !rounded-none !p-0">
                        <h1 className="bg-primary-50 p-4 font-semibold text-primary-500">
                            {t('studyLibraryQuizPreview:addNewQuestionTitle')}
                        </h1>

                        <FormProvider {...editForm}>
                            <MainViewComponentFactory
                                type={selectedQuestionType as QuestionType}
                                props={{
                                    form: editForm,
                                    currentQuestionIndex: 0,
                                    setCurrentQuestionIndex: () => {},
                                    className:
                                        'dialog-height overflow-auto ml-6 flex w-full flex-col gap-6 pr-6 pt-4',
                                    showQuestionNumber: false,
                                    // Quiz options get the full rich-text editor on demand (expand-to-modal)
                                    enableOptionModalCompose: true,
                                }}
                            />
                        </FormProvider>

                        <div className="flex justify-end px-6 pb-4 pt-2">
                            <Button
                                type="button"
                                variant="outline"
                                className="me-2"
                                onClick={() => setIsAddQuestionDialogOpen(false)}
                            >
                                {t('studyLibraryQuizPreview:cancel')}
                            </Button>
                            <MyButton
                                type="button"
                                className=""
                                onAsyncClick={handleAddQuestionConfirm}
                                loadingText={t('studyLibraryQuizPreview:adding')}
                            >
                                {t('studyLibraryQuizPreview:addQuestion')}
                            </MyButton>
                        </div>
                    </DialogContent>
                </Dialog>

                {/* Edit Question Dialog */}
                <Dialog
                    open={editIndex !== null}
                    onOpenChange={(open) => !open && setEditIndex(null)}
                >
                    <DialogContent className="no-scrollbar !m-0 flex h-full !w-full !max-w-full flex-col overflow-y-auto !rounded-none !p-0">
                        <h1 className="bg-primary-50 p-4 font-semibold text-primary-500">
                            {t('studyLibraryQuizPreview:editQuestionTitle', {
                                number: editIndex !== null ? getDisplayNumber(editIndex) : '',
                            })}
                        </h1>

                        <FormProvider {...editForm}>
                            {/* A CBE question's solution half is loaded apart from the quiz
                                (see loadCbeSecret); the editor locks it until it is here. */}
                            <CbeSlideSecretContext.Provider
                                value={
                                    editIndex !== null &&
                                    isCbeQuestionType(editForm.getValues('questions.0.questionType'))
                                        ? { retry: () => void loadCbeSecret() }
                                        : null
                                }
                            >
                                <MainViewComponentFactory
                                    type={
                                        editForm.getValues('questions.0.questionType') as QuestionType
                                    }
                                    props={{
                                        form: editForm,
                                        currentQuestionIndex: 0,
                                        setCurrentQuestionIndex: () => {},
                                        className:
                                            'dialog-height overflow-auto ml-6 flex w-full flex-col gap-6 pr-6 pt-4',
                                        showQuestionNumber: false,
                                        // Quiz options get the full rich-text editor on demand (expand-to-modal)
                                        enableOptionModalCompose: true,
                                    }}
                                />
                            </CbeSlideSecretContext.Provider>
                        </FormProvider>

                        <div className="flex justify-end gap-3 px-6 pb-4 pt-2">
                            <DialogClose asChild>
                                <button ref={closeRef} className="hidden" />
                            </DialogClose>
                            <Button
                                type="button"
                                variant="outline"
                                onClick={() => setEditIndex(null)}
                            >
                                {t('studyLibraryQuizPreview:cancel')}
                            </Button>
                            <MyButton
                                type="button"
                                onAsyncClick={handleEditConfirm}
                                loadingText={t('studyLibraryQuizPreview:saving')}
                            >
                                {t('studyLibraryQuizPreview:saveChanges')}
                            </MyButton>
                        </div>
                    </DialogContent>
                </Dialog>

                {/* Delete Confirmation Dialog */}
                <DeleteConfirmDialog
                    isOpen={isDeleteConfirmDialogOpen}
                    onOpenChange={setIsDeleteConfirmDialogOpen}
                    onConfirm={confirmDelete}
                    onCancel={cancelDelete}
                    isDeleting={isDeletingQuestion}
                />

                {/* External question adding dialogs */}
                <QuizAddViaDocumentDialog
                    open={isDocDialogOpen}
                    onOpenChange={setIsDocDialogOpen}
                    onQuestionsReady={handleQuestionsReady}
                />
                <QuizAddViaAIDialog
                    open={isAIDialogOpen}
                    onOpenChange={setIsAIDialogOpen}
                    onQuestionsReady={handleQuestionsReady}
                />
                <QuizAddViaCSVDialog
                    open={isCSVDialogOpen}
                    onOpenChange={setIsCSVDialogOpen}
                    onQuestionsReady={handleQuestionsReady}
                />
                <QuizAddViaQuestionPaperDialog
                    open={isQuestionPaperDialogOpen}
                    onOpenChange={setIsQuestionPaperDialogOpen}
                    onQuestionsReady={handleQuestionsReady}
                />
                <QuizQuestionsPreviewDialog
                    open={isPreviewDialogOpen}
                    onOpenChange={setIsPreviewDialogOpen}
                    questions={pendingQuestions}
                    onConfirm={handleConfirmAddQuestions}
                    isLoading={isAddingExternal}
                />
            </div>
        </FormProvider>
    );
};

export default QuizPreview;
