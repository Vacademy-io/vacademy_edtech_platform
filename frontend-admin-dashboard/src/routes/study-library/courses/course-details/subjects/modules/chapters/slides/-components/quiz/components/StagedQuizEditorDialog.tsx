import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { FormProvider, useFieldArray, useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { toast } from 'sonner';
import { Dialog, DialogContent } from '@/components/ui/dialog';
import { MyDialog } from '@/components/design-system/dialog';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { QuestionType } from '@/constants/dummy-data';
import { UploadQuestionPaperFormType } from '@/routes/assessment/question-papers/-components/QuestionPaperUpload';
import { uploadQuestionPaperFormSchema } from '@/routes/assessment/question-papers/-utils/upload-question-paper-form-schema';
import { MainViewComponentFactory } from '@/routes/assessment/question-papers/-components/QuestionPaperTemplatesTypes/MainViewComponentFactory';
import {
    ensureCbeConfig,
    isCbeQuestionType,
    validateCbeConfig,
} from '@/routes/assessment/question-papers/-utils/cbe-question';
import { TransformedQuestion } from '../types';
import { buildBlankQuizQuestion } from '../utils/blank-question';
import { normaliseStagedQuestion, StagedQuizQuestions } from '../utils/staged-quiz';
import type { ParseError } from '../utils/quiz-csv';
import QuestionDisplay from './QuestionDisplay';
import QuestionTypeSelector from './QuestionTypeSelector';
import QuizAddQuestionsDropdown from './QuizAddQuestionsDropdown';
import QuizAddViaAIDialog from './QuizAddViaAIDialog';
import QuizAddViaCSVDialog from './QuizAddViaCSVDialog';
import QuizAddViaDocumentDialog from './QuizAddViaDocumentDialog';
import QuizAddViaQuestionPaperDialog from './QuizAddViaQuestionPaperDialog';
import QuizQuestionsPreviewDialog from './QuizQuestionsPreviewDialog';

interface StagedQuizEditorDialogProps {
    initialTitle: string;
    initialQuestions: StagedQuizQuestions;
    /** Rows of the uploaded file that could not be imported. */
    skippedRows?: ParseError[];
    onSave: (title: string, questions: StagedQuizQuestions) => void;
    onClose: () => void;
}

const emptyPaper = (questions: StagedQuizQuestions): UploadQuestionPaperFormType => ({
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
    questions,
});

/**
 * Builds or reviews a quiz that is only staged in Quick Add. Nothing is sent to the server
 * here; the questions are handed back and the slide is created on publish.
 */
const StagedQuizEditorDialog = ({
    initialTitle,
    initialQuestions,
    skippedRows = [],
    onSave,
    onClose,
}: StagedQuizEditorDialogProps) => {
    const { t } = useTranslation('quickAdd');
    const { t: tQuiz } = useTranslation('studyLibraryQuizPreview');
    const { t: tCsv } = useTranslation('studyLibraryQuizAddViaCSVDialog');

    const [title, setTitle] = useState(initialTitle);
    const [isTypeSelectorOpen, setIsTypeSelectorOpen] = useState(false);
    // `index: null` means a new question is being written.
    const [editing, setEditing] = useState<{ index: number | null; type: string } | null>(null);
    const [source, setSource] = useState<'document' | 'ai' | 'csv' | 'bank' | null>(null);
    // Imported questions wait for a confirmation, as in the quiz slide editor: the CSV
    // dialog stays open on row errors, so adding straight away could add them twice.
    const [pending, setPending] = useState<StagedQuizQuestions>([]);

    const form = useForm<UploadQuestionPaperFormType>({
        defaultValues: emptyPaper(initialQuestions),
    });
    const { fields, append, update, remove } = useFieldArray({
        control: form.control,
        name: 'questions',
    });
    const editForm = useForm<UploadQuestionPaperFormType>({
        resolver: zodResolver(uploadQuestionPaperFormSchema()),
        mode: 'onChange',
    });

    const closeSource = (open: boolean) => !open && setSource(null);
    const confirmImported = (questions: StagedQuizQuestions) => {
        append(questions.map(normaliseStagedQuestion));
        setPending([]);
    };

    const startNewQuestion = (type: string) => {
        editForm.reset(emptyPaper([buildBlankQuizQuestion(type)]));
        setIsTypeSelectorOpen(false);
        setEditing({ index: null, type });
    };

    const startEdit = (index: number) => {
        const question = { ...form.getValues(`questions.${index}`) };
        if (question.questionType === 'CMCQS' && !question.csingleChoiceOptions) {
            question.csingleChoiceOptions = question.singleChoiceOptions;
        }
        if (question.questionType === 'CMCQM' && !question.cmultipleChoiceOptions) {
            question.cmultipleChoiceOptions = question.multipleChoiceOptions;
        }
        editForm.reset(emptyPaper([question]));
        setEditing({ index, type: question.questionType });
    };

    const confirmQuestion = () => {
        if (!editing) return;
        const question = editForm.getValues('questions.0');
        if (
            isCbeQuestionType(question.questionType) &&
            validateCbeConfig(ensureCbeConfig(question.cbeConfig)).errors.length > 0
        ) {
            toast.error(tQuiz('toast.cbeInvalid'));
            return;
        }
        if (!question.questionName?.trim()) {
            toast.error(tQuiz('toast.enterQuestionName'));
            return;
        }
        if (editing.index === null) append(normaliseStagedQuestion(question));
        else update(editing.index, normaliseStagedQuestion(question));
        setEditing(null);
    };

    const handleSave = () => {
        const questions = form.getValues('questions');
        if (!title.trim()) {
            toast.error(t('quiz.titleRequired'));
            return;
        }
        if (questions.length === 0) {
            toast.error(t('quiz.addOneQuestion'));
            return;
        }
        onSave(title.trim(), questions);
    };

    return (
        <MyDialog
            open
            onOpenChange={(open) => !open && onClose()}
            // A stray click outside must not throw away the questions typed so far.
            isTour
            heading={t('quiz.editorHeading')}
            dialogWidth="max-w-4xl"
            footer={
                <>
                    <MyButton type="button" buttonType="secondary" onClick={onClose}>
                        {tQuiz('cancel')}
                    </MyButton>
                    <MyButton type="button" onClick={handleSave}>
                        {t('quiz.saveQuiz')}
                    </MyButton>
                </>
            }
        >
            <div className="flex flex-col gap-4">
                <div className="flex flex-col items-stretch gap-3 sm:flex-row sm:items-end sm:justify-between">
                    <MyInput
                        inputType="text"
                        label={t('quiz.titleLabel')}
                        input={title}
                        onChangeFunction={(e) => setTitle(e.target.value)}
                    />
                    <QuizAddQuestionsDropdown
                        onManual={() => setIsTypeSelectorOpen(true)}
                        onDocument={() => setSource('document')}
                        onAI={() => setSource('ai')}
                        onCSV={() => setSource('csv')}
                        onQuestionPaper={() => setSource('bank')}
                    />
                </div>

                {skippedRows.length > 0 && (
                    <div className="max-h-32 overflow-y-auto rounded-md border border-warning-200 bg-warning-50 p-3 text-caption text-warning-700">
                        <p className="font-semibold">
                            {t('quiz.rowsSkipped', { count: skippedRows.length })}
                        </p>
                        {skippedRows.map((skipped, index) => (
                            <p key={index}>
                                {tCsv('rowError', { row: skipped.row, message: skipped.message })}
                            </p>
                        ))}
                    </div>
                )}

                {fields.length === 0 ? (
                    <p className="rounded-md border border-dashed border-neutral-300 p-6 text-center text-body text-neutral-500">
                        {t('quiz.noQuestions')}
                    </p>
                ) : (
                    <FormProvider {...form}>
                        {fields.map((field, index) => {
                            const question = field as unknown as TransformedQuestion & {
                                csingleChoiceOptions?: TransformedQuestion['singleChoiceOptions'];
                                cmultipleChoiceOptions?: TransformedQuestion['multipleChoiceOptions'];
                            };
                            return (
                                <QuestionDisplay
                                    key={field.id}
                                    question={{
                                        ...question,
                                        singleChoiceOptions:
                                            question.questionType === 'CMCQS'
                                                ? question.csingleChoiceOptions
                                                : question.singleChoiceOptions,
                                        multipleChoiceOptions:
                                            question.questionType === 'CMCQM'
                                                ? question.cmultipleChoiceOptions
                                                : question.multipleChoiceOptions,
                                    }}
                                    questionIndex={index}
                                    displayNumber={index + 1}
                                    onEdit={startEdit}
                                    onDelete={remove}
                                />
                            );
                        })}
                    </FormProvider>
                )}
            </div>

            <QuestionTypeSelector
                isOpen={isTypeSelectorOpen}
                onOpenChange={setIsTypeSelectorOpen}
                onSelectQuestionType={startNewQuestion}
            />

            <Dialog open={editing !== null} onOpenChange={(open) => !open && setEditing(null)}>
                <DialogContent className="no-scrollbar !m-0 flex h-full !w-full !max-w-full flex-col overflow-y-auto !rounded-none !p-0">
                    <h1 className="bg-primary-50 p-4 font-semibold text-primary-500">
                        {editing && editing.index !== null
                            ? tQuiz('editQuestionTitle', { number: editing.index + 1 })
                            : tQuiz('addNewQuestionTitle')}
                    </h1>
                    {editing && (
                        <FormProvider {...editForm}>
                            <MainViewComponentFactory
                                type={editing.type as QuestionType}
                                props={{
                                    form: editForm,
                                    currentQuestionIndex: 0,
                                    setCurrentQuestionIndex: () => {},
                                    className:
                                        'dialog-height overflow-auto ms-6 flex w-full flex-col gap-6 pe-6 pt-4',
                                    showQuestionNumber: false,
                                    enableOptionModalCompose: true,
                                }}
                            />
                        </FormProvider>
                    )}
                    <div className="flex justify-end gap-3 px-6 pb-4 pt-2">
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            onClick={() => setEditing(null)}
                        >
                            {tQuiz('cancel')}
                        </MyButton>
                        <MyButton type="button" onClick={confirmQuestion}>
                            {editing && editing.index !== null
                                ? tQuiz('saveChanges')
                                : tQuiz('addQuestion')}
                        </MyButton>
                    </div>
                </DialogContent>
            </Dialog>

            <QuizAddViaDocumentDialog
                open={source === 'document'}
                onOpenChange={closeSource}
                onQuestionsReady={setPending}
            />
            <QuizAddViaAIDialog
                open={source === 'ai'}
                onOpenChange={closeSource}
                onQuestionsReady={setPending}
            />
            <QuizAddViaCSVDialog
                open={source === 'csv'}
                onOpenChange={closeSource}
                onQuestionsReady={setPending}
            />
            <QuizAddViaQuestionPaperDialog
                open={source === 'bank'}
                onOpenChange={closeSource}
                onQuestionsReady={setPending}
            />
            <QuizQuestionsPreviewDialog
                open={pending.length > 0}
                onOpenChange={(open) => !open && setPending([])}
                questions={pending}
                onConfirm={confirmImported}
            />
        </MyDialog>
    );
};

export default StagedQuizEditorDialog;
