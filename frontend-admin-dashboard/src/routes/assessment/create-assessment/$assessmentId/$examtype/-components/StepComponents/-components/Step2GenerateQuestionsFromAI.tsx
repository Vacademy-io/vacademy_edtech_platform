import type { UseFormReturn } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';
import { AiMark } from '@/components/design-system/ai-mark';
import { MyDialog } from '@/components/design-system/dialog';
import { StartCard } from '@/components/design-system/start-card';
import sectionDetailsSchema from '../../../-utils/section-details-schema';
import { useAIQuestionDialogStore } from '../../../-utils/zustand-global-states/ai-add-questions-dialog-zustand';
import { AiQuestionTools } from './AiQuestionTools';

type SectionFormType = z.infer<typeof sectionDetailsSchema>;

const Step2GenerateQuestionsFromAI = ({
    form,
    index,
}: {
    form: UseFormReturn<SectionFormType>;
    index: number;
}) => {
    const { isAIQuestionDialog6, setIsAIQuestionDialog6 } = useAIQuestionDialogStore();
    const { t } = useTranslation('assessmentStep2GenerateQuestionsFromAI');
    return (
        <>
            <StartCard
                icon={AiMark}
                title={t('trigger.title')}
                description={t('trigger.subtitle')}
                onClick={() => setIsAIQuestionDialog6(true)}
            />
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

export default Step2GenerateQuestionsFromAI;
