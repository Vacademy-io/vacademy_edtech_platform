import type { UseFormReturn } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';
import { AiMark } from '@/components/design-system/ai-mark';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { AiQuestionTools } from '@/routes/assessment/create-assessment/$assessmentId/$examtype/-components/StepComponents/-components/AiQuestionTools';
import { useAIQuestionDialogStore } from '@/routes/assessment/create-assessment/$assessmentId/$examtype/-utils/zustand-global-states/ai-add-questions-dialog-zustand';
import sectionDetailsSchema from '../../../-utils/section-details-schema';

type SectionFormType = z.infer<typeof sectionDetailsSchema>;

const Step2GenerateQuestionsFromAIHomework = ({
    form,
    index,
}: {
    form: UseFormReturn<SectionFormType>;
    index: number;
}) => {
    const { t } = useTranslation('homeworkCreationStep2GenerateQuestionsFromAI');
    const { isAIQuestionDialog6, setIsAIQuestionDialog6 } = useAIQuestionDialogStore();
    return (
        <>
            <MyButton
                type="button"
                scale="large"
                buttonType="secondary"
                onClick={() => setIsAIQuestionDialog6(true)}
            >
                <AiMark size={16} />
                {t('trigger.label')}
            </MyButton>
            <MyDialog
                heading={t('dialog.title')}
                open={isAIQuestionDialog6}
                onOpenChange={setIsAIQuestionDialog6}
                dialogWidth="max-w-2xl"
            >
                <AiQuestionTools form={form} index={index} />
            </MyDialog>
        </>
    );
};

export default Step2GenerateQuestionsFromAIHomework;
