import { UploadQuestionPaperFormType } from '@/routes/assessment/question-papers/-components/QuestionPaperUpload';

export type StagedQuizQuestions = UploadQuestionPaperFormType['questions'];
type QuizQuestion = StagedQuizQuestions[number];

const hasContent = (options?: Array<{ name?: string }>) =>
    !!options?.some((option) => option?.name?.trim());

/**
 * Comprehension questions keep their options in `c*ChoiceOptions`, but some import
 * sources fill the plain arrays. The slide payload builder reads the options from one and
 * the correct answers from the other, so keep exactly one of them.
 */
export const normaliseStagedQuestion = (question: QuizQuestion): QuizQuestion => {
    if (question.questionType === 'CMCQS') {
        const options = hasContent(question.csingleChoiceOptions)
            ? question.csingleChoiceOptions
            : question.singleChoiceOptions;
        return { ...question, csingleChoiceOptions: options, singleChoiceOptions: undefined };
    }
    if (question.questionType === 'CMCQM') {
        const options = hasContent(question.cmultipleChoiceOptions)
            ? question.cmultipleChoiceOptions
            : question.multipleChoiceOptions;
        return { ...question, cmultipleChoiceOptions: options, multipleChoiceOptions: undefined };
    }
    return question;
};
