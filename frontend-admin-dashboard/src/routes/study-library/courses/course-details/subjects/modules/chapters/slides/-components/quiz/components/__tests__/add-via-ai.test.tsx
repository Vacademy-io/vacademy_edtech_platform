/**
 * "With AI" on a quiz slide: the same five tools as on a test. A tool puts its questions in the
 * window's own form and closes; the quiz must get them at once, without another click.
 */
import { describe, it, expect, vi, afterEach } from 'vitest';
import { render, screen, fireEvent, cleanup } from '@testing-library/react';
import type { UseFormReturn } from 'react-hook-form';

type ToolProps = { form: UseFormReturn; currentSectionIndex: number; sectionSplit?: boolean };
const seen: Record<string, ToolProps> = {};

const { useAIQuestionDialogStore } = await import(
    '@/routes/assessment/create-assessment/$assessmentId/$examtype/-utils/zustand-global-states/ai-add-questions-dialog-zustand'
);

/** Stands in for a tool: adds one question and closes itself, as AIQuestionsPreview does. */
const tool = (name: string) => {
    const Tool = (props: ToolProps) => {
        seen[name] = props;
        return (
            <button
                type="button"
                onClick={() => {
                    props.form.setValue('section.0.adaptive_marking_for_each_question', [
                        { questionName: '<p>2 + 2 = ?</p>', questionType: 'MCQS' },
                    ]);
                    useAIQuestionDialogStore.setState({
                        isAIQuestionDialog1: false,
                        isAIQuestionDialog2: false,
                        isAIQuestionDialog3: false,
                        isAIQuestionDialog4: false,
                        isAIQuestionDialog5: false,
                    });
                }}
            >
                {`use-${name}`}
            </button>
        );
    };
    return Tool;
};

vi.mock('@/routes/ai-center/-contexts/useAICenterContext', () => ({
    AICenterProvider: ({ children }: { children: React.ReactNode }) => <>{children}</>,
}));
vi.mock('@/routes/ai-center/ai-tools/vsmart-upload/-components/GenerateAssessment', () => ({
    default: tool('file'),
}));
vi.mock('@/routes/ai-center/ai-tools/vsmart-audio/-components/GenerateQuestionsFromAudio', () => ({
    GenerateQuestionsFromAudio: tool('recording'),
}));
vi.mock('@/routes/ai-center/ai-tools/vsmart-prompt/-components/GenerateQuestionsFromText', () => ({
    GenerateQuestionsFromText: tool('topic'),
}));
vi.mock('@/routes/ai-center/ai-tools/vsmart-extract/-components/GenerateQuestionPaper', () => ({
    default: tool('paper'),
}));
vi.mock('@/routes/ai-center/ai-tools/vsmart-image/-components/GenerateQuestionPaper', () => ({
    default: tool('photo'),
}));

const { default: QuizAddViaAIDialog } = await import('../QuizAddViaAIDialog');

const renderDialog = () => {
    const onQuestionsReady = vi.fn();
    const onOpenChange = vi.fn();
    render(
        <QuizAddViaAIDialog open onOpenChange={onOpenChange} onQuestionsReady={onQuestionsReady} />
    );
    return { onQuestionsReady, onOpenChange };
};
const openTool = (key: string) =>
    fireEvent.click(screen.getByText(new RegExp(`subOptions\\.assessment\\.${key}\\.title`)));

afterEach(() => {
    cleanup();
    useAIQuestionDialogStore.setState({ isAIQuestionDialog3: false, isAIQuestionDialog4: false });
});

describe('QuizAddViaAIDialog', () => {
    it('hands over the questions as soon as a tool has added them', () => {
        const { onQuestionsReady, onOpenChange } = renderDialog();
        openTool('fromTopic');
        expect(onQuestionsReady).not.toHaveBeenCalled();

        fireEvent.click(screen.getByText('use-topic'));

        expect(onQuestionsReady).toHaveBeenCalledTimes(1);
        const [questions] = onQuestionsReady.mock.calls[0]!;
        expect(questions).toHaveLength(1);
        expect(questions[0].questionName).toBe('<p>2 + 2 = ?</p>');
        expect(questions[0].singleChoiceOptions).toHaveLength(4);
        expect(onOpenChange).toHaveBeenCalledWith(false);
    });

    it('never splits a paper into sections: a quiz has only one', () => {
        renderDialog();
        openTool('fromExistingPaper');
        expect(seen.paper).toMatchObject({ currentSectionIndex: 0, sectionSplit: false });
    });

    it('closing without questions adds nothing', () => {
        const { onQuestionsReady, onOpenChange } = renderDialog();
        fireEvent.click(screen.getByRole('button', { name: 'Close dialog' }));
        expect(onQuestionsReady).not.toHaveBeenCalled();
        expect(onOpenChange).toHaveBeenCalledWith(false);
    });
});
