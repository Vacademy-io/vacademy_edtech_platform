import { useEffect } from 'react';
import { useTranslation } from 'react-i18next';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { MyDialog } from '@/components/design-system/dialog';
import { AiQuestionTools } from '@/routes/assessment/create-assessment/$assessmentId/$examtype/-components/StepComponents/-components/AiQuestionTools';
import sectionDetailsSchema from '@/routes/assessment/create-assessment/$assessmentId/$examtype/-utils/section-details-schema';
import { UploadQuestionPaperFormType } from '@/routes/assessment/question-papers/-components/QuestionPaperUpload';

type SectionFormType = z.infer<typeof sectionDetailsSchema>;

const BRIDGE_DEFAULTS: SectionFormType = {
    status: 'INCOMPLETE',
    testDuration: {
        entireTestDuration: { checked: true, testDuration: { hrs: '0', min: '0' } },
        sectionWiseDuration: false,
        questionWiseDuration: false,
    },
    section: [
        {
            sectionId: '',
            sectionName: 'Quiz',
            questionPaperTitle: '',
            uploaded_question_paper: null,
            subject: '',
            yearClass: '',
            question_duration: { hrs: '0', min: '0' },
            section_description: '',
            section_duration: { hrs: '0', min: '0' },
            marks_per_question: '1',
            total_marks: '0',
            negative_marking: { checked: false, value: '0' },
            partial_marking: false,
            cutoff_marks: { checked: false, value: '0' },
            problem_randomization: false,
            adaptive_marking_for_each_question: [],
        },
    ],
};

interface QuizAddViaAIDialogProps {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    onQuestionsReady: (questions: UploadQuestionPaperFormType['questions']) => void;
}

const QuizAddViaAIDialog = ({ open, onOpenChange, onQuestionsReady }: QuizAddViaAIDialogProps) => {
    const { t } = useTranslation('assessmentStep2GenerateQuestionsFromAI');

    const bridgeForm = useForm<SectionFormType>({
        resolver: zodResolver(sectionDetailsSchema),
        defaultValues: BRIDGE_DEFAULTS,
    });

    const handleClose = (nextOpen: boolean) => {
        if (!nextOpen) {
            // Extract questions from bridge form when dialog closes
            const rawQuestions = bridgeForm.getValues(
                'section.0.adaptive_marking_for_each_question'
            ) as any[];

            if (rawQuestions && rawQuestions.length > 0) {
                // Convert minimal bridge-form data to UploadQuestionPaperFormType questions
                const converted: UploadQuestionPaperFormType['questions'] = rawQuestions.map(
                    (q: any) => ({
                        // q.text?.content is a fallback for questions loaded via the question-paper round-trip
                        questionName: q.questionName || q.text?.content || '',
                        questionType: q.questionType || 'MCQS',
                        questionMark: q.questionMark || '1',
                        questionPenalty: q.questionPenalty || '0',
                        questionDuration: q.questionDuration || { hrs: '0', min: '0' },
                        explanation: q.explanation || '',
                        tags: q.tags ?? [],
                        canSkip: q.canSkip ?? false,
                        validAnswers: q.validAnswers ?? [0],
                        parentRichTextContent: q.parentRichTextContent || q.parentRichText || '',
                        subjectiveAnswerText: q.subjectiveAnswerText || '',
                        decimals: q.decimals ?? 0,
                        numericType: q.numericType || '',
                        // Use length check (not ||) because [] is truthy but should use the fallback
                        singleChoiceOptions: q.singleChoiceOptions?.length > 0 ? q.singleChoiceOptions : Array(4).fill({ id: '', name: '', isSelected: false }),
                        multipleChoiceOptions: q.multipleChoiceOptions?.length > 0 ? q.multipleChoiceOptions : Array(4).fill({ id: '', name: '', isSelected: false }),
                        csingleChoiceOptions: q.csingleChoiceOptions?.length > 0 ? q.csingleChoiceOptions : Array(4).fill({ id: '', name: '', isSelected: false }),
                        cmultipleChoiceOptions: q.cmultipleChoiceOptions?.length > 0 ? q.cmultipleChoiceOptions : Array(4).fill({ id: '', name: '', isSelected: false }),
                        trueFalseOptions: q.trueFalseOptions?.length > 0 ? q.trueFalseOptions : [
                            { id: '', name: 'True', isSelected: false },
                            { id: '', name: 'False', isSelected: false },
                        ],
                    })
                );

                onQuestionsReady(converted);

                // Reset bridge form for next use
                bridgeForm.reset(BRIDGE_DEFAULTS);
            }
        }
        onOpenChange(nextOpen);
    };

    // A tool closes itself once its questions are in the bridge form: hand them to the quiz then.
    const added = bridgeForm.watch('section.0.adaptive_marking_for_each_question');
    const hasNewQuestions = open && (added?.length ?? 0) > 0;
    useEffect(() => {
        if (hasNewQuestions) handleClose(false);
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [hasNewQuestions]);

    return (
        <MyDialog
            heading={t('dialog.title')}
            open={open}
            onOpenChange={handleClose}
            dialogWidth="max-w-2xl"
        >
            <AiQuestionTools form={bridgeForm} index={0} sectionSplit={false} />
        </MyDialog>
    );
};

export default QuizAddViaAIDialog;
