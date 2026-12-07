import { UploadQuestionPaperFormType } from '@/routes/assessment/question-papers/-components/QuestionPaperUpload';
import { QuestionType } from '@/constants/dummy-data';
import {
    cbeQuestionMark,
    makeDefaultCbeConfig,
} from '@/routes/assessment/question-papers/-utils/cbe-question';

type QuizQuestion = UploadQuestionPaperFormType['questions'][0];

/** The empty form state of a manually added quiz question of the given type. */
export const buildBlankQuizQuestion = (questionType: string): QuizQuestion => {
    // Initialize options based on question type
    const questionOptions: UploadQuestionPaperFormType['questions'][0] = {
        questionName: '',
        questionType: questionType,
        questionPenalty: '0',
        questionDuration: { min: '0', hrs: '0' },
        questionMark: '1',
        explanation: '',
        validAnswers: [0],
        canSkip: false,
        tags: [],
    };

    // Add type-specific options to prevent input fields from hiding
    switch (questionType) {
        case 'MCQS':
            questionOptions.singleChoiceOptions = Array(4).fill({
                id: '',
                name: '',
                isSelected: false,
            });
            break;
        case 'MCQM':
            questionOptions.multipleChoiceOptions = Array(4).fill({
                id: '',
                name: '',
                isSelected: false,
            });
            break;
        case 'CMCQS':
            questionOptions.csingleChoiceOptions = Array(4).fill({
                id: '',
                name: '',
                isSelected: false,
            });
            break;
        case 'CMCQM':
            questionOptions.cmultipleChoiceOptions = Array(4).fill({
                id: '',
                name: '',
                isSelected: false,
            });
            break;
        case 'TRUE_FALSE':
            questionOptions.trueFalseOptions = Array(2).fill({
                id: '',
                name: '',
                isSelected: false,
            });
            break;
        case 'NUMERIC':
        case 'CNUMERIC':
            questionOptions.decimals = 0;
            questionOptions.numericType = '';
            questionOptions.validAnswers = [0];
            break;
        case 'LONG_ANSWER':
        case 'ONE_WORD':
            questionOptions.subjectiveAnswerText = '';
            break;
        case QuestionType.CBE_RESPONSE: {
            // Spreadsheet & Written Response: one spreadsheet part (a), 10 marks. The
            // editor owns this (empty) solution half, so it is saved with the question.
            const cbeConfig = makeDefaultCbeConfig();
            questionOptions.cbeConfig = cbeConfig;
            questionOptions.cbeSecretStatus = 'owned';
            questionOptions.questionMark = cbeQuestionMark(cbeConfig);
            questionOptions.validAnswers = undefined;
            break;
        }
        default:
            // For any other question type, ensure basic options are available
            questionOptions.singleChoiceOptions = Array(4).fill({
                id: '',
                name: '',
                isSelected: false,
            });
    }

    return questionOptions;
};
