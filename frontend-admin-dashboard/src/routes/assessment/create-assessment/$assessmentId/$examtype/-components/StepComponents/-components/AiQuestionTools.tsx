import type { UseFormReturn } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';
import { FileAudio, FileImage, FilePdf, FileText, PencilSimple } from '@phosphor-icons/react';
import { StartCard } from '@/components/design-system/start-card';
import { Dialog, DialogContent, DialogTitle } from '@/components/ui/dialog';
import { AICenterProvider } from '@/routes/ai-center/-contexts/useAICenterContext';
import GenerateAIAssessmentComponent from '@/routes/ai-center/ai-tools/vsmart-upload/-components/GenerateAssessment';
import { GenerateQuestionsFromAudio } from '@/routes/ai-center/ai-tools/vsmart-audio/-components/GenerateQuestionsFromAudio';
import { GenerateQuestionsFromText } from '@/routes/ai-center/ai-tools/vsmart-prompt/-components/GenerateQuestionsFromText';
import GenerateAiQuestionPaperComponent from '@/routes/ai-center/ai-tools/vsmart-extract/-components/GenerateQuestionPaper';
import GenerateAiQuestionFromImageComponent from '@/routes/ai-center/ai-tools/vsmart-image/-components/GenerateQuestionPaper';
import sectionDetailsSchema from '../../../-utils/section-details-schema';
import { useAIQuestionDialogStore } from '../../../-utils/zustand-global-states/ai-add-questions-dialog-zustand';

type SectionFormType = z.infer<typeof sectionDetailsSchema>;

interface AiQuestionToolsProps {
    form: UseFormReturn<SectionFormType>;
    /** The section of the test that gets the questions. */
    index: number;
    /** A paper with sections may become several sections of the test. Off for a quiz: it has one. */
    sectionSplit?: boolean;
}

/**
 * The AI's five ways to make questions, named as on the AI tools page. Each opens over the whole
 * screen. AIQuestionsPreview closes them all once the questions are in the test.
 */
export const AiQuestionTools = ({ form, index, sectionSplit = true }: AiQuestionToolsProps) => {
    const { t } = useTranslation('aiCenterAiToolsIndex');
    const dialogs = useAIQuestionDialogStore();
    const section = { form, currentSectionIndex: index };

    const tools = [
        {
            key: 'fromTopic',
            icon: PencilSimple,
            open: dialogs.isAIQuestionDialog3,
            setOpen: dialogs.setIsAIQuestionDialog3,
            tool: <GenerateQuestionsFromText {...section} />,
        },
        {
            key: 'fromDocument',
            icon: FilePdf,
            open: dialogs.isAIQuestionDialog1,
            setOpen: dialogs.setIsAIQuestionDialog1,
            tool: <GenerateAIAssessmentComponent {...section} />,
        },
        {
            key: 'fromAudio',
            icon: FileAudio,
            open: dialogs.isAIQuestionDialog2,
            setOpen: dialogs.setIsAIQuestionDialog2,
            tool: <GenerateQuestionsFromAudio {...section} />,
        },
        {
            key: 'fromPhoto',
            icon: FileImage,
            open: dialogs.isAIQuestionDialog5,
            setOpen: dialogs.setIsAIQuestionDialog5,
            tool: <GenerateAiQuestionFromImageComponent {...section} />,
        },
        {
            key: 'fromExistingPaper',
            icon: FileText,
            open: dialogs.isAIQuestionDialog4,
            setOpen: dialogs.setIsAIQuestionDialog4,
            tool: <GenerateAiQuestionPaperComponent {...section} sectionSplit={sectionSplit} />,
        },
    ];

    return (
        <ul className="grid gap-3 sm:grid-cols-2">
            {tools.map(({ key, icon, open, setOpen, tool }) => (
                <li key={key}>
                    <StartCard
                        icon={icon}
                        title={t(`subOptions.assessment.${key}.title`)}
                        description={t(`subOptions.assessment.${key}.subtitle`)}
                        onClick={() => setOpen(true)}
                    />
                    <Dialog open={open} onOpenChange={setOpen}>
                        <DialogContent className="no-scrollbar !m-0 flex h-full !w-full !max-w-full flex-col !gap-0 overflow-y-auto !rounded-none !p-0">
                            <DialogTitle className="sr-only">
                                {t(`subOptions.assessment.${key}.title`)}
                            </DialogTitle>
                            <AICenterProvider>{tool}</AICenterProvider>
                        </DialogContent>
                    </Dialog>
                </li>
            ))}
        </ul>
    );
};
